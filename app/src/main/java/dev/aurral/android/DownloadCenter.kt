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
import java.util.concurrent.atomic.AtomicLong
import android.os.SystemClock
import android.os.PowerManager
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun retryTransfer(error:java.io.IOException) = when(error) {
    is HttpError -> error.status in listOf(408,429,500,502,503,504)
    is java.net.SocketException, is java.net.SocketTimeoutException,
    is java.net.UnknownHostException, is java.io.EOFException, is java.net.ProtocolException -> true
    else -> false
}

internal fun Aurral.limitCompression() = android.os.Build.VERSION.SDK_INT>=29 &&
    streaming.getBoolean("thermal",true) &&
    getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE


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

    val received = AtomicLong()
    val before = AtomicLong()
    val after = AtomicLong()
    val started = AtomicLong()
    private val thermal = Mutex()
    suspend fun <T> encode(app:Aurral, block:suspend ()->T):T =
        if(app.limitCompression()) thermal.withLock { block() } else block()

    var fromSync = false
    fun clear() {
        received.set(0)
        before.set(0)
        after.set(0)
        started.set(0)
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
        val retries = app.streaming.getInt("retries",2).coerceIn(0,5)
        var attempt = 0
        while(true) {
            var fetching = true
            var locked = false
            try {
                pipeline.transfer { beginConversion ->
                    checkpoint()
                    guard()
                    started.compareAndSet(0,SystemClock.elapsedRealtime())
                    report(Stage.Fetch)
                    files.download(app.api,session,song,kbps,checkpoint={ checkpoint(); guard() },
                        received={ received.addAndGet(it.toLong()) },
                        compressed={ input,output -> before.addAndGet(input); after.addAndGet(output) }) {
                        fetching = false
                        if (kbps != null) {
                            report(Stage.Waiting)
                            beginConversion()
                            checkpoint()
                            if(app.limitCompression()) {
                                thermal.lock()
                                locked=true
                                checkpoint()
                            }
                            report(Stage.Convert)
                        } else report(Stage.Saving)
                    }
                }
                return
            } catch(error:java.io.IOException) {
                if(!fetching || attempt>=retries || !retryTransfer(error)) throw error
                report(Stage.Pending)
                kotlinx.coroutines.delay(1000L shl attempt++)
            } finally {
                if(locked) thermal.unlock()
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
    NumberSetting(LocalContext.current.applicationContext as Aurral,"retries",tr("Tentativas extras","Automatic retries"),0..5,2)
    streamSwitch("thermal",true,tr("Reduzir compressões simultâneas ao aquecer","Limit parallel compression when warm"))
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
                    DownloadStats(center,active,paused,rows.map { it.second })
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

@Composable
private fun DownloadStats(center:DownloadCenter,active:Boolean,paused:Boolean,stages:List<Stage>) {
    val context = LocalContext.current
    fun size(n:Long) = android.text.format.Formatter.formatShortFileSize(context,n)
    var speed by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(active,paused) {
        speed=0
        while(active && !paused) {
            val base=center.received.get()
            val start=SystemClock.elapsedRealtime()
            kotlinx.coroutines.delay(1000)
            now=SystemClock.elapsedRealtime()
            speed=(center.received.get()-base).coerceAtLeast(0)*1000/(now-start).coerceAtLeast(1)
        }
    }
    if(active) {
        val fetch = stages.count { it==Stage.Fetch }
        val convert = stages.count { it==Stage.Convert }
        val waiting = stages.count { it==Stage.Waiting }
        val saved = stages.count { it==Stage.Done }
        val elapsed = now-center.started.get()
        val eta = if(saved>0 && elapsed>0 && !paused && center.started.get()>0)
            " · ~"+timeLabel(elapsed*stages.count { it.active }/saved) else ""
        Text(tr("$fetch baixando · $convert comprimindo · $waiting aguardando",
            "$fetch downloading · $convert compressing · $waiting waiting"),style=MaterialTheme.typography.bodySmall)
        if(!paused) Text(size(speed)+"/s"+eta,style=MaterialTheme.typography.bodySmall)
    }
    val original=center.before.get()
    if(original>0) {
        val result=center.after.get()
        Text(size(original)+" → "+size(result)+" · −"+(100*(original-result)/original)+"%",style=MaterialTheme.typography.bodySmall)
    }
}
