package dev.aurral.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
internal fun ListSummary(screen: Screen, enabled: Boolean, online: Boolean, play: (Boolean) -> Unit,
    refresh: () -> Unit, search: () -> Unit, menu: () -> Unit, edit: () -> Unit, download: @Composable () -> Unit) {
    val list = screen.mix ?: return
    val count = screen.tracks.size
    val total = maxOf(count + screen.unavailable, list.size ?: 0)
    val source = list.provider.removePrefix("plugin:").replaceFirstChar { it.uppercase() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 24.dp)) {
        Box(Modifier.fillMaxWidth()) {
            PlaylistImage(list, Modifier.align(Alignment.Center).widthIn(max = 330.dp).fillMaxWidth(.78f).aspectRatio(1f)) {
                if (count > 0) DownloadArt(screen.tracks, Modifier.fillMaxSize())
                else Icon(painterResource(R.drawable.ic_queue), null, Modifier.size(56.dp))
            }
            if (online) IconButton(refresh, Modifier.align(Alignment.TopEnd)) {
                Icon(Icons.Default.Refresh, tr("Atualizar", "Refresh"), Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(list.name, style = headingStyle(29))
        Spacer(Modifier.height(6.dp))
        Text(buildList {
            add(list.ownerName.ifBlank { screen.session?.username.orEmpty() })
            val amount = if (total > count) "$count/$total" else "$count"
            add(if (total == 1) tr("1 faixa", "1 track") else tr("$amount faixas", "$amount tracks"))
            if (list.synced) add(if (source.isBlank()) tr("Sincronizada","Synced") else tr("Sincronizada com $source","Synced from $source"))
            if (list.flow) add("Flow")
            if (!list.history) add(tr("Histórico desativado","History off"))
        }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button({ play(false) }, enabled = enabled && count > 0,
                contentPadding = PaddingValues(horizontal = 15.dp), modifier = Modifier.height(44.dp)) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(19.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (list.flow && count == 1) tr("Tocar 1 faixa","Play 1 track") else tr("Tocar","Play"))
            }
            IconButton({ play(true) }, enabled = enabled && count > 0) {
                Icon(painterResource(R.drawable.ic_shuffle), tr("Tocar em ordem aleatória","Shuffle play"), Modifier.size(19.dp))
            }
            IconButton(menu) { Icon(Icons.Default.MoreVert, tr("Opções da playlist","Playlist options"), Modifier.size(20.dp)) }
        }
        if (count == 0) Text(tr("Nenhuma faixa disponível para tocar.", "No playable tracks."), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { if (count > 0) download() }
            IconButton(search, enabled = count > 0) {
                Icon(painterResource(R.drawable.ic_glass), tr("Pesquisar na playlist","Search playlist"), Modifier.size(19.dp))
            }
            if (online && !list.flow && list.browse.isEmpty()) IconButton(edit) {
                Icon(painterResource(R.drawable.ic_pencil), tr("Editar playlist","Edit playlist"), Modifier.size(18.dp))
            }
        }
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
                    LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                        if (options?.isEmpty() == true) item {
                            Text(tr("Nenhuma playlist editável.", "No editable playlists."))
                        }
                        items(options.orEmpty(), key = { it.id }) {
                            TextButton({ submit(it) }, Modifier.fillMaxWidth(), enabled = !sending) { Text(it.name) }
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                TextButton({ if (creating) creating = false else dismiss() }, enabled = !sending) { Text(tr("Voltar", "Back")) }
            }
        }
    }
}
