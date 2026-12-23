package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.conflate

@Composable
internal fun ActivityPanel(session: Session, player: Player?, reload: Int, model: LibraryModel, notices: SnackbarHostState) {
    val app = LocalContext.current.applicationContext as Aurral
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var feed by rememberSaveable { mutableStateOf(Feed.QUEUE) }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<JobRow?>(null) }
    val live = feed == Feed.QUEUE || feed == Feed.REVIEW
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Feed.entries.forEach { tab ->
                FilterChip(feed == tab, { feed = tab; offset = 0 }, { Text(tab.label) })
            }
        }
        key(feed, offset) {
            var page by remember { mutableStateOf<JobPage?>(null) }
            var plays by remember { mutableStateOf<List<Listen>>(emptyList()) }
            var error by remember { mutableStateOf<String?>(null) }
            var loading by remember { mutableStateOf(true) }
            var disconnected by remember { mutableStateOf(false) }
            val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
            LaunchedEffect(session, lifecycle, reload, refresh) {
                val tab = feed
                val start = offset
                suspend fun update(force: Boolean) {
                    try {
                        if (tab == Feed.PLAYS) plays = app.api.plays(session, start)
                        else page = app.api.activity(session, tab, start, force)
                        error = null
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = message(e) }
                    finally { loading = false }
                }
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    loading = true
                    disconnected = false
                    update(true)
                    if (live) {
                        app.api.activityEvents(session).conflate().collect {
                            delay(900)
                            update(false)
                        }
                        disconnected = true
                    }
                }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (live && page?.paused == true) item { Text(tr("Downloads pausados no servidor", "Server downloads paused")) }
                if (error != null) item {
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton({ refresh++ }) { Text(tr("Tentar de novo", "Try again")) }
                } else if (disconnected) item {
                    Text(tr("Sem atualizações ao vivo. Toque em Atualizar para reconectar.", "Live updates unavailable. Tap Refresh to reconnect."),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (!loading && error == null && plays.isEmpty() && page?.rows.isNullOrEmpty()) {
                    item { Text(when (feed) {
                        Feed.REVIEW -> tr("Nenhuma música aguardando revisão.", "No songs awaiting review.")
                        Feed.QUEUE -> tr("Nenhum download na fila.", "No queued downloads.")
                        Feed.HISTORY -> tr("Nenhum download registrado.", "No download history.")
                        Feed.PLAYS -> tr("Nenhuma reprodução registrada.", "No listening history.")
                    }) }
                }
                items(plays) { listen ->
                    Column(Modifier.fillMaxWidth().queueSwipe(listen.track).clickable(onClickLabel = tr("Buscar faixa", "Find track")) {
                        model.select(Tab.SEARCH, listen.title)
                    }.padding(vertical = 6.dp)) {
                        ItemTitle(listen.title, listen.artist)
                        if (listen.time > 0) SmallText(format.format(Date(listen.time)))
                    }
                }
                items(page?.rows.orEmpty()) { row ->
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(row.label, style = MaterialTheme.typography.labelMedium,
                                color = if (row.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            ItemTitle(row.title, row.artist)
                            if (row.detail.isNotBlank()) Text(row.detail, style = MaterialTheme.typography.bodySmall)
                            if (row.canReview || row.canCancel) OutlinedButton({ selected = row }) {
                                Text(if (row.canReview) tr("Revisar", "Review") else tr("Cancelar download", "Cancel download"))
                            }
                        }
                    }
                }
                val more = page?.hasNext == true || plays.size == PAGE
                if (offset > 0 || more) item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton({ offset -= PAGE }, enabled = offset > 0) { Text(tr("Anterior", "Previous")) }
                        TextButton({ offset += PAGE }, enabled = more) { Text(tr("Próxima", "Next")) }
                    }
                }
            }
        }
    }
    selected?.let { row ->
        ReviewDialog(session, row, player, { selected = null }) { info ->
            selected = null
            refresh++
            scope.launch { notices.showSnackbar(info) }
        }
    }
}

@Composable
private fun ReviewDialog(session: Session, row: JobRow, player: Player?, dismiss: () -> Unit, done: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as Aurral
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Player?>(null) }
    var active by remember { mutableStateOf(false) }
    DisposableEffect(preview, lifecycle) {
        val audio = preview
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                active = player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playerError == null
                if (player.playerError != null) error = tr("Não foi possível tocar a prévia.", "Could not play the preview.")
            }
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) audio?.pause()
        }
        lifecycle.addObserver(observer)
        audio?.addListener(listener)
        onDispose {
            lifecycle.removeObserver(observer)
            audio?.removeListener(listener)
            audio?.release()
        }
    }
    fun toggle() {
        if (active) { preview?.pause(); return }
        error = null
        player?.pause()
        val audio = preview ?: app.audioPlayer().also {
            preview = it
            it.setMediaItem(MediaItem.fromUri(session.url.resolve("api/playlists/staging-stream/")!!.withId(row.job).toString()))
        }
        if (audio.playbackState == Player.STATE_ENDED) audio.seekToDefaultPosition()
        if (audio.playbackState == Player.STATE_IDLE) audio.prepare()
        audio.play()
        active = true
    }
    fun send(action: Decision) {
        if (sending) return
        sending = true
        preview?.stop()
        scope.launch {
            try {
                app.api.decide(session, row, action)
                done(when (action) {
                    Decision.APPROVE -> tr("Arquivo aprovado.", "File approved.")
                    Decision.DENY -> tr("Arquivo rejeitado. O servidor buscará outra versão.", "File rejected. The server will look for another version.")
                    Decision.CANCEL -> tr("Cancelamento solicitado.", "Cancellation requested.")
                })
            } catch (e: CancellationException) { throw e }
            catch (e: HttpError) {
                if (e.status == 404 || e.status == 409) done(tr("A fila mudou. Confira a atualização.", "The queue changed. Check the updated list."))
                else { error = message(e); sending = false }
            } catch (e: Exception) { error = message(e); sending = false }
        }
    }
    AlertDialog(onDismissRequest = { if (!sending) dismiss() },
        title = { Text(if (row.canReview) tr("Revisar arquivo", "Review file") else tr("Cancelar download?", "Cancel download?")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(row.title, fontWeight = FontWeight.Bold)
                Text(row.artist)
                if (row.detail.isNotBlank()) Text(row.detail, style = MaterialTheme.typography.bodySmall)
                if (row.canReview) {
                    OutlinedButton({ toggle() }, enabled = !sending && player != null) { Text(if (active) tr("Pausar prévia", "Pause preview") else tr("Ouvir prévia", "Play preview")) }
                    Text(tr("Aprovar mantém este arquivo. Rejeitar descarta o arquivo e pede outra busca.", "Approve keeps this file. Reject discards it and starts a new search."))
                }
                if (sending) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = {
            if (row.canReview) {
                TextButton({ send(Decision.DENY) }, enabled = !sending) { Text(tr("Rejeitar", "Reject")) }
                Button({ send(Decision.APPROVE) }, enabled = !sending) { Text(tr("Aprovar", "Approve")) }
            } else Button({ send(Decision.CANCEL) }, enabled = !sending) { Text(tr("Cancelar download", "Cancel download")) }
        }, dismissButton = { TextButton(dismiss, enabled = !sending) { Text(tr("Voltar", "Back")) } })
}
