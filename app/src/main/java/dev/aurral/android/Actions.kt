package dev.aurral.android

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun Context.shareText(value: String) {
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, value), null))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Actions(dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceContainer, contentColor = colors.onSurface,
        scrimColor = colors.surface.copy(alpha = .63f), dragHandle = null,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 9.dp), content = content)
    }
}

@Composable
internal fun Action(icon: Int, label: String, nested: Boolean = false, danger: Boolean = false, click: () -> Unit) {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().clickable(onClick = click).heightIn(min = 48.dp)
        .padding(horizontal = 21.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon == 0) Icon(Icons.Default.Add, null, Modifier.size(18.dp), tint = color)
        else Icon(painterResource(icon), null, Modifier.size(18.dp), tint = color)
        Text(label, Modifier.weight(1f), color = color, fontSize = 16.sp, lineHeight = 21.sp)
        if (nested) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp))
    }
}

@Composable
internal fun ActionDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 5.dp), color = MaterialTheme.colorScheme.outline.copy(.2f))
}

@Composable
internal fun QueueActions(enqueue: (Boolean) -> Unit) {
    Action(R.drawable.ic_next_in_line, tr("Tocar a seguir", "Play next")) { enqueue(true) }
    Action(R.drawable.ic_queue_end, tr("Adicionar à fila", "Add to queue")) { enqueue(false) }
}

internal data class TrackOptions(val model: LibraryModel, val radio: ((Track) -> Unit)?)
internal val LocalTrackOptions = staticCompositionLocalOf<TrackOptions?> { null }

@Composable
internal fun TrackActions(track: Track, saved: Boolean, saving: Boolean, dismiss: () -> Unit,
    enqueue: (Boolean) -> Unit, add: () -> Unit, offline: () -> Unit, showMixing: Boolean = false) {
    val context = LocalContext.current
    val options = LocalTrackOptions.current
    val keys=LocalDownloads.current
    val downloaded=saved || track.key in keys || track.id>0 && track.id.toString() in keys
    var quality by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    Actions(dismiss) {
        if(quality && options!=null) {
            val initial by options.model.quality.collectAsState()
            var rate by remember { mutableIntStateOf(initial) }
            val disconnected by options.model.disconnected.collectAsState()
            Text(track.title,Modifier.padding(20.dp),style=headingStyle(21))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                downloadRates.forEach { n -> FilterChip(rate==n,{rate=n},{Text("$n kbps")}) }
            }
            if (rate > 192) Text(tr("Para aumentar a qualidade, converta a partir do original do servidor.",
                "For higher quality, re-encode from the server original."),Modifier.padding(horizontal=20.dp),style=MaterialTheme.typography.bodySmall)
            Action(R.drawable.ic_tune,tr("Compactar arquivo local","Compress local file")) { dismiss();options.model.changeQuality(track,rate,true) }
            if(!disconnected) {
                Action(R.drawable.ic_download,tr("Baixar original e converter","Re-encode from server original")) { dismiss();options.model.changeQuality(track,rate,false) }
                Action(R.drawable.ic_download,tr("Restaurar original","Restore server original")) { dismiss();options.model.changeQuality(track,null,false) }
            }
            Action(R.drawable.ic_back_line,tr("Voltar","Back")) {quality=false}
        } else if (info) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Cover(track.cover, Modifier.size(112.dp))
                Text(track.title, style = headingStyle(24))
                Text(listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "))
                DownloadMark(track)
                AudioDetails(track)
                TextButton({ info = false }) { Text(tr("Voltar", "Back")) }
            }
        } else {
            if (showMixing) { MixingSwitch(context.applicationContext as Aurral); SleepPicker(context.applicationContext as Aurral) }
            QueueActions { dismiss(); enqueue(it) }
            if (downloaded && options != null) {
                val app = context.applicationContext as Aurral
                app.session?.let { owner ->
                    val local = app.listening.display(owner,track)
                    val changes by options.model.favoriteChanges.collectAsState()
                    val liked = changes[local.favoriteKey] ?: local.favorite
                    Action(0,if (liked) tr("Remover das favoritas","Remove from favorites") else tr("Curtir","Like")) {
                        dismiss()
                        options.model.favorite(local.copy(favorite=liked))
                    }
                }
            }
            options?.radio?.let { start ->
                Action(R.drawable.ic_radio, tr("Iniciar rádio", "Start radio")) { dismiss(); start(track) }
            }
            ActionDivider()
            if (track.id > 0 && track.albumId > 0)
                Action(0, tr("Adicionar à playlist", "Add to playlist"), nested = true) { dismiss(); add() }
            if (options != null && track.artist.isNotBlank())
                Action(R.drawable.ic_person_line, tr("Ir para artista", "Go to artist")) {
                    dismiss(); options.model.select(Tab.SEARCH, track.artist)
                }
            if (options != null && track.albumId > 0)
                Action(R.drawable.ic_notes, tr("Ir para álbum", "Go to album")) {
                    dismiss(); options.model.open(CardItem(track.albumId, track.album.ifBlank { track.title }, track.artist))
                }
            Action(R.drawable.ic_send, tr("Compartilhar", "Share")) {
                dismiss(); context.shareText(listOf(track.title, track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "))
            }
            Action(R.drawable.ic_info_line, tr("Ver informações", "View info"), nested = true) { info = true }
            ActionDivider()
            if(downloaded && options!=null) Action(R.drawable.ic_tune,tr("Qualidade do download","Download quality"),true) {quality=true}
            Action(R.drawable.ic_download, when {
                saved -> tr("Remover do aparelho", "Remove from device")
                saving -> tr("Cancelar download local", "Cancel local download")
                else -> tr("Salvar offline", "Save offline")
            }, danger = saved) { dismiss(); offline() }
        }
    }
}

internal enum class EditSection { TRACKS, ADD, DETAILS, SYNC, MANAGE, DELETE }

@Composable
internal fun PlaylistActions(list: MusicList, session: Session, online: Boolean, hasTracks: Boolean, dismiss: () -> Unit,
    enqueue: (Boolean) -> Unit, edit: (EditSection) -> Unit) {
    val context = LocalContext.current
    val owner = list.ownerName.isBlank() || list.ownerName == session.username
    Actions(dismiss) {
        if (hasTracks) {
            QueueActions { dismiss(); enqueue(it) }
            ActionDivider()
        }
        Action(R.drawable.ic_send, tr("Compartilhar playlist", "Share playlist")) {
            dismiss()
            if (list.browse.isNotEmpty()) return@Action context.shareText(list.name)
            val path = if (list.flow) "flows/" else "library/playlists/"
            context.shareText(list.name + "\n" + session.url.resolve(path)!!.withId(list.id))
        }
        PlaylistDownloadActions(list,session,dismiss)
        if (online && list.flow) Action(R.drawable.ic_tune,tr("Editar flow","Edit flow"),true) { dismiss();edit(EditSection.MANAGE) }
        if (online && !list.flow && list.browse.isEmpty()) {
            fun open(section: EditSection) { dismiss(); edit(section) }
            if (!list.synced) Action(0,tr("Adicionar músicas","Add songs"),true) { open(EditSection.ADD) }
            if (owner) Action(R.drawable.ic_pencil, tr("Editar detalhes", "Edit details")) { open(EditSection.DETAILS) }
            ActionDivider()
            if (list.synced && owner) Action(R.drawable.ic_clock, tr("Sincronização automática", "Auto-sync"), true) { open(EditSection.SYNC) }
            Action(R.drawable.ic_tune, tr("Gerenciar", "Manage"), true) { open(EditSection.MANAGE) }
            if (owner) Action(R.drawable.ic_bin, tr("Excluir playlist…", "Delete playlist…"), danger = true) { open(EditSection.DELETE) }
        }
    }
}

@Composable
internal fun AppNavigation(tab: Tab, profile: Boolean, select: (Tab) -> Unit, more: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    HorizontalDivider(color = colors.outlineVariant.copy(.25f))
    Row(Modifier.fillMaxWidth().background(colors.surface)) {
        Tab.entries.forEach { item ->
            val last = item == Tab.SEARCH
            val active = if (profile) last else tab == item
            val tint by androidx.compose.animation.animateColorAsState(
                if (active) colors.primary else colors.onSurfaceVariant, label = "Navigation")
            Column(Modifier.weight(1f).clickable { if (last) more() else select(item) }
                .heightIn(min = 54.dp).padding(vertical = 5.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally) {
                val icon = when (item) {
                    Tab.SEARCH -> R.drawable.ic_more
                    Tab.LIBRARY -> R.drawable.ic_library
                    Tab.DISCOVER -> R.drawable.ic_discover
                    Tab.ACTIVITY -> R.drawable.ic_pulse
                }
                Icon(painterResource(icon), null, Modifier.size(22.dp), tint = tint)
                Text(if (last) tr("Mais","More") else item.title, color = tint,
                    style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun PlaylistDownloadActions(list: MusicList, session: Session, dismiss: () -> Unit) {
    val context = LocalContext.current
    val sync = (context.applicationContext as Aurral).playlistSync
    ActionDivider()
    LocalTrackOptions.current?.model?.let { PlaylistDownloadControl(list,session,it,dismiss) }
    Action(R.drawable.ic_clock,tr("Sincronizar agora","Sync now")) {
        dismiss()
        sync.request(session,list)
    }
    ActionDivider()
}

@Composable
internal fun PlaylistDownloadControl(list:MusicList, session:Session, model:LibraryModel, close:(()->Unit)?=null) {
    val sync=(LocalContext.current.applicationContext as Aurral).playlistSync
    val selected by sync.selected.collectAsState()
    val saved by model.saved.collectAsState()
    val progress by sync.progress.collectAsState()
    val batch by model.progress.collectAsState()
    val pending by model.pending.collectAsState()
    val key=digest("list:"+list.id)
    val active=key in selected
    val local=key in saved
    var confirm by remember(key) { mutableStateOf(false) }
    val label=if(active) tr("Manter baixada · desativar","Keep downloaded · turn off")
        else if(local) tr("Gerenciar download","Manage download") else tr("Baixar e manter atualizada","Download and keep updated")
    fun finish() { confirm=false; close?.invoke() }
    fun activate() { sync.keep(session,list); finish() }
    val click={ if(active || local) confirm=true else activate() }
    if(close!=null) Action(R.drawable.ic_download,label,click=click)
    else IconButton(click) {
        Icon(painterResource(R.drawable.ic_download),label,
            tint=if(active) androidx.compose.ui.graphics.Color(0xFF36BD78) else LocalContentColor.current)
    }
    if(confirm) AlertDialog(onDismissRequest={ confirm=false },
        title={ Text(tr("Downloads da playlist","Playlist downloads")) },
        text={ Column {
            Text(list.name,style=MaterialTheme.typography.titleMedium)
            Text(tr("Ao remover, as faixas salvas individualmente ou em outras coleções serão mantidas.",
                "Removing keeps tracks saved individually or in other collections."))
            if(!active) Button(::activate,Modifier.fillMaxWidth()) { Text(tr("Manter baixada","Keep downloaded")) }
            if(active) OutlinedButton({ sync.forget(session,key); finish() },Modifier.fillMaxWidth()) {
                Text(tr("Não remover baixadas","Keep downloaded tracks"))
            }
            if(progress.isNotBlank()) Text(progress,style=MaterialTheme.typography.bodySmall)
        } },
        confirmButton={ TextButton({
            if(!sync.busy) {
                sync.forget(session,key)
                if(local) model.deleteGroup(key)
                finish()
            }
        },enabled=progress.isEmpty() && !sync.busy && batch.isEmpty() && pending.none { it.startsWith("save:") }) {
            Text(tr("Remover","Remove"),color=MaterialTheme.colorScheme.error)
        } },
        dismissButton={ TextButton({ confirm=false }) { Text(tr("Cancelar","Cancel")) } })
}
