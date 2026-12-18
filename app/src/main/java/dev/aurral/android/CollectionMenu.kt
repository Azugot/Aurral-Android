package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

internal val LocalQueue = staticCompositionLocalOf<(List<Track>,Boolean)->Unit> { { _,_ -> } }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CollectionArt(modifier: Modifier, album: CardItem? = null, list: MusicList? = null,
    open: () -> Unit, art: @Composable (Modifier)->Unit) {
    val options = LocalTrackOptions.current
    val model = options?.model
    val context = LocalContext.current
    val app = context.applicationContext as Aurral
    val queue = LocalQueue.current
    var menu by remember(album,list) { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    val title = album?.title ?: list?.name.orEmpty()
    val canMenu = album?.artist != true && model != null
    Box(modifier.combinedClickable(onClick=open,onLongClick=if (canMenu) ({ menu=true }) else null)) {
        art(Modifier.fillMaxSize())
        if (canMenu) IconButton({menu=true},Modifier.align(Alignment.TopEnd).size(42.dp)) {
            Icon(Icons.Default.MoreVert,tr("Opções de ","Options for ")+title,
                Modifier.background(Color.Black.copy(.52f),CircleShape).padding(5.dp).size(18.dp),tint=Color.White)
        }
    }
    if (!menu || model == null) return
    val session = app.session ?: return
    val key = digest(if (list!=null) "list:"+list.id else "album:"+album!!.id)
    val saved by model.saved.collectAsState()
    var page by remember { mutableStateOf<Screen?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(title) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(key) {
        try {
            page = if (list!=null) {
                val result = app.api.contents(session,list)
                Screen(session=session,mix=list,tracks=result.playable,entries=result.entries,unavailable=result.unavailable)
            } else {
                val tracks = mutableListOf<Track>()
                val entries = mutableListOf<PlaylistEntry>()
                var n=1
                while (true) {
                    val part = app.api.library(session,"",n,parent=album)
                    tracks.addAll(part.tracks)
                    entries.addAll(part.entries)
                    if (!part.hasMore || part.number!=n) break
                    n++
                }
                Screen(session=session,parent=album,tracks=tracks,entries=entries)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error=message(e) }
    }
    fun close() { menu=false; rename=false }
    Actions(::close) {
        Text(title,Modifier.padding(horizontal=20.dp,vertical=10.dp),style=headingStyle(20))
        error?.let { Text(it,Modifier.padding(16.dp),color=MaterialTheme.colorScheme.error) }
        if (rename && list!=null) {
            OutlinedTextField(name,{name=it},Modifier.padding(horizontal=16.dp),singleLine=true)
            Button({ busy=true; scope.launch {
                try {
                    app.api.request(session.url.resolve("api/playlists/static-playlists")!!.withId(list.id),session.token,
                        JSONObject().put("name",name.trim()),session.routeIp,verb="PUT")
                    model.playlistChanged()
                    close()
                } catch(e: CancellationException) { throw e }
                catch(e: Exception) { error=message(e) }
                finally { busy=false }
            } },Modifier.padding(16.dp),enabled=!busy && name.isNotBlank()) { Text(tr("Salvar","Save")) }
        } else {
            val data=page
            if(data==null && error==null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(data!=null && data.tracks.isNotEmpty()) {
                QueueActions { queue(data.tracks,it); close() }
                options?.radio?.let { radio -> Action(R.drawable.ic_radio,tr("Iniciar rádio","Start radio")) { radio(data.tracks.first()); close() } }
                ActionDivider()
                if(list==null && saved[key]!=true) Action(R.drawable.ic_download,tr("Baixar","Download")) { model.downloadAll(data); close() }
            }
            if (list != null) PlaylistDownloadActions(list,session,::close)
            if(list==null && key in saved) Action(R.drawable.ic_bin,tr("Remover download","Remove download"),danger=true) { model.deleteGroup(key); close() }
            if(list!=null && !list.flow && list.browse.isEmpty() && (list.ownerName.isBlank() || list.ownerName==session.username))
                Action(R.drawable.ic_pencil,tr("Renomear","Rename")) { rename=true }
            Action(R.drawable.ic_info_line,tr("Abrir","Open")) { close(); open() }
            Action(R.drawable.ic_send,tr("Compartilhar","Share")) { context.shareText(title+" "+album?.subtitle.orEmpty()); close() }
        }
    }
}
