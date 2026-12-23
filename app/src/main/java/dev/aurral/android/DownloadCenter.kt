package dev.aurral.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

internal enum class Stage(val pt: String, val en: String) {
    Pending("Pendente","Pending"), Fetch("Baixando","Downloading"), Waiting("Fila de compressão","Waiting for compression"),
    Convert("Comprimindo","Compressing"), Saving("Salvando","Saving"), Existing("Já no aparelho","Already saved"),
    Done("Salva","Saved"), Failed("Falhou","Failed"), Cancelled("Cancelada","Cancelled");
    val active get() = ordinal <= Saving.ordinal
}

internal class DownloadCenter {
    val paused = MutableStateFlow(false)
    val rows = mutableStateMapOf<String,Pair<Track,Stage>>()
    val existing = mutableIntStateOf(0)

    var fromSync = false
    fun clear() {
        fromSync = false
        rows.clear()
        existing.intValue = 0
        paused.value = false
    }
    fun set(track: Track, stage: Stage) { rows[track.key] = track to stage }
    fun failed() = rows.values.filter { it.second == Stage.Failed }.map { it.first }
    fun finish(track: Track? = null) {
        rows.values.toList().forEach { (song,state) ->
            if (state.active && (track == null || song.key == track.key)) set(song,Stage.Cancelled)
        }
        if (rows.values.none { it.second.active }) paused.value = false
    }
    private suspend fun checkpoint() {
        if (paused.value) paused.first { !it }
    }

    suspend fun save(pipeline: DownloadPipeline, files: Offline, app: Aurral, session: Session, song: Track, kbps: Int?, guard: suspend () -> Unit = {}) {
        suspend fun report(stage: Stage) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
            set(song,stage)
        }
        pipeline.transfer { beginConversion ->
            checkpoint()
            guard()
            report(Stage.Fetch)
            files.download(app.api, session, song, kbps, checkpoint={ checkpoint(); guard() }) {
                if (kbps != null) {
                    report(Stage.Waiting)
                    beginConversion()
                    checkpoint()
                    report(Stage.Convert)
                } else report(Stage.Saving)
            }
        }
    }
}

@Composable
internal fun ConversionSettings(compact: Boolean) {
    val prefs = LocalContext.current.getSharedPreferences("storage",0)
    var enabled by remember { mutableStateOf(prefs.getBoolean("parallel",true)) }
    var count by remember { mutableIntStateOf(prefs.getInt("waiting",3).coerceIn(1,16)) }
    var parallel by remember { mutableStateOf(prefs.getBoolean("parallelDownloads",true)) }
    var limit by remember { mutableIntStateOf(prefs.getInt("downloadLimit",3).coerceIn(1,MAX_DOWNLOADS)) }
    ListItem(headlineContent={ Text(tr("Downloads simultâneos","Parallel downloads")) },
        supportingContent={ Text(tr("Vale para o próximo lote, inclusive na sincronização de playlists.",
            "Applies to the next batch, including playlist sync.")) },
        trailingContent={ Switch(parallel,{ parallel=it; prefs.edit().putBoolean("parallelDownloads",it).apply() }) })
    if (parallel) {
        Text(tr("Máximo de downloads simultâneos","Maximum simultaneous downloads")+" · $limit")
        Slider(limit.toFloat(),{ limit=kotlin.math.round(it).toInt().coerceIn(1,MAX_DOWNLOADS) },
            valueRange=1f..MAX_DOWNLOADS.toFloat(),steps=MAX_DOWNLOADS-2,
            onValueChangeFinished={ prefs.edit().putInt("downloadLimit",limit).apply() })
        if (compact) Text(tr("A fila de compressão também limita quantas faixas podem baixar ao mesmo tempo.",
            "The compression queue also limits simultaneous downloads."),style=MaterialTheme.typography.bodySmall)
    }
    var encoders by remember { mutableIntStateOf(prefs.encoderCount()) }
    Text(tr("Compressões simultâneas","Simultaneous conversions")+" · $encoders")
    Slider(encoders.toFloat(),{ encoders=kotlin.math.round(it).toInt().coerceIn(1,MAX_ENCODERS) },
        valueRange=1f..MAX_ENCODERS.toFloat(),steps=MAX_ENCODERS-2,
        onValueChangeFinished={ prefs.edit().putInt("encoderLimit",encoders).apply() })
    Text(tr("Vale para o próximo lote. Reduza para 1 se o aparelho aquecer ou falhar ao converter.",
        "Applies to the next batch. Reduce to 1 if the phone gets hot or conversions fail."),
        style=MaterialTheme.typography.bodySmall)
    if (!compact) return
    ListItem(headlineContent={ Text(tr("Baixar durante a compressão","Download while compressing")) },
        supportingContent={ Text(tr("Desativar processa novos downloads um por vez.",
            "Turn off to process new downloads one at a time.")) },
        trailingContent={ Switch(enabled,{ enabled=it; prefs.edit().putBoolean("parallel",it).apply() }) })
    if (enabled) {
        Text(tr("Limite de faixas em espera","Waiting tracks limit")+" · $count")
        Slider(count.toFloat(),{ count=kotlin.math.round(it).toInt().coerceIn(1,16) },
            valueRange=1f..16f,steps=14,onValueChangeFinished={ prefs.edit().putInt("waiting",count).apply() })
    }
}

@Composable
internal fun DownloadPanel(model: LibraryModel, close: () -> Unit) {
    val center = model.center
    val paused by center.paused.collectAsState()
    val offline by model.disconnected.collectAsState()
    val rows = center.rows.values.sortedBy { when (it.second) {
        Stage.Convert, Stage.Fetch, Stage.Saving -> 0
        Stage.Failed -> 1
        Stage.Waiting -> 2
        Stage.Pending -> 3
        else -> 4
    } }
    val active = rows.any { it.second.active }
    val saved = rows.count { it.second == Stage.Done }
    val existing = center.existing.intValue + rows.count { it.second == Stage.Existing }
    val failed = rows.count { it.second == Stage.Failed }
    Dialog(close,DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(16.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(tr("Central de downloads","Download manager"),Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    TextButton(close) { Text(tr("Fechar","Close")) }
                }
                if (rows.isEmpty() && existing==0) Text(tr("Nenhum download iniciado.","No downloads started."))
                else {
                    Text(tr("$existing já salvas · $saved novas · $failed falhas","$existing already saved · $saved new · $failed failed"))
                    if (active) TextButton({ center.paused.value = !paused }) {
                        Text(if (paused) tr("Retomar","Resume") else tr("Pausar","Pause"))
                    }
                    if (failed>0) TextButton(model::retryFailed,enabled=!active && !offline) {
                        Text(tr("Repetir falhas","Retry failed"))
                    }
                }
                LazyColumn {
                    items(rows,key={ it.first.key }) { (song,stage) ->
                        ListItem(modifier=Modifier.queueSwipe(song,!offline || stage==Stage.Done || stage==Stage.Existing),headlineContent={ Text(song.title,maxLines=1,overflow=TextOverflow.Ellipsis) },
                            supportingContent={ Text(song.artist,maxLines=1,overflow=TextOverflow.Ellipsis) },
                            trailingContent={ Text(if (paused && stage.active && stage!=Stage.Convert) tr("Pausada","Paused") else tr(stage.pt,stage.en)) })
                    }
                }
            }
        }
    }
}

internal class MatchReview(val title: String, val choices: List<String>) {
    val result = kotlinx.coroutines.CompletableDeferred<Int>()
}

@Composable
internal fun ReviewDialog(review: MatchReview) {
    AlertDialog({ review.result.complete(-1) },
        title={ Text(tr("Escolha a correspondência","Choose a match")) },
        text={ Column {
            Text(review.title,style=MaterialTheme.typography.titleMedium)
            LazyColumn {
                items(review.choices.size) { i ->
                    TextButton({ review.result.complete(i) }) { Text(review.choices[i]) }
                }
            }
        } },
        confirmButton={ TextButton({ review.result.complete(-1) }) { Text(tr("Ignorar","Skip")) } })
}
