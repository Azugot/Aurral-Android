package dev.aurral.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun PlaylistRow(list: MusicList, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(painterResource(if (list.flow) R.drawable.ic_discover else R.drawable.ic_queue),
            null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            ItemTitle(list.name, buildList {
                add(if (list.flow) "Flow" else "Playlist")
                if (list.synced) add(tr("Sincronizada", "Synced"))
                list.size?.let { add(if (it == 1) tr("1 faixa", "1 track") else tr("$it faixas", "$it tracks")) }
            }.joinToString(" · "))
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
    }
}

@Composable
internal fun ListSummary(screen: Screen, enabled: Boolean, play: () -> Unit) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val count = screen.tracks.size
        screen.mix?.let { list ->
            PlaylistImage(list, Modifier.align(Alignment.CenterHorizontally).widthIn(max=208.dp).fillMaxWidth(.52f).aspectRatio(1f)) {
                if (count > 0) DownloadArt(screen.tracks, Modifier.fillMaxSize())
                else Icon(painterResource(R.drawable.ic_queue), null, Modifier.size(56.dp))
            }
        }
        Text(screen.mix?.name.orEmpty(),style=MaterialTheme.typography.headlineSmall)
        if (count > 0) Button(play, enabled = enabled) {
            Text(if (count == 1) tr("Tocar 1 faixa", "Play 1 track") else tr("Tocar $count faixas", "Play $count tracks"))
        } else Text(tr("Nenhuma faixa disponível para tocar.", "No playable tracks."))
        if (screen.unavailable > 0) Text(tr("Fora da fila por enquanto · ${screen.unavailable} indisponíveis", "Skipped for now · ${screen.unavailable} unavailable"))
        if (screen.mix?.history == false) SmallText(tr("Histórico desativado para esta lista", "History disabled for this playlist"))
    }
}

@Composable
internal fun PlaylistPicker(session: Session, track: Track, dismiss: () -> Unit, done: () -> Unit) {
    val app = LocalContext.current.applicationContext as Aurral
    val scope = rememberCoroutineScope()
    var options by remember { mutableStateOf<List<MusicList>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    LaunchedEffect(session) {
        try { options = app.api.lists(session).filter { !it.flow && !it.synced } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = message(e) }
    }
    fun submit(list: MusicList?) {
        if (sending) return
        sending = true
        error = null
        scope.launch {
            try { app.api.addTrack(session, track, list, name); done() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e); sending = false }
        }
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = { if (!sending) dismiss() },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().widthIn(max = 540.dp).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (creating) tr("Nova playlist", "New playlist") else tr("Adicionar à playlist", "Add to playlist"), style = MaterialTheme.typography.titleLarge)
                SmallText(track.title + " · " + track.artist)
                if (sending || (options == null && error == null)) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (creating) {
                    OutlinedTextField(name, { name = it }, placeholder = { Text(tr("Nome da playlist", "Playlist name")) }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), enabled = !sending)
                    Button({ submit(null) }, Modifier.fillMaxWidth(), enabled = !sending && name.isNotBlank()) {
                        Text(tr("Criar e adicionar", "Create and add"))
                    }
                } else {
                    OutlinedButton({ creating = true }, Modifier.fillMaxWidth(), enabled = !sending) {
                        Text(tr("Nova playlist", "New playlist"))
                    }
                    if (!options.isNullOrEmpty()) {
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                            items(options.orEmpty()) {
                                TextButton({ submit(it) }, Modifier.fillMaxWidth(), enabled = !sending) { Text(it.name) }
                            }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                TextButton({ if (creating) creating = false else dismiss() }, enabled = !sending) { Text(tr("Voltar", "Back")) }
            }
        }
    }
}
