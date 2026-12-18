package dev.aurral.android

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal val activeRequests = setOf("pending","queued","blocked","processing","downloading")
internal fun requestKey(title: String, artist: String) = "request:" + musicKey(title) + "|" + musicKey(artist)
internal val PlaylistEntry.requestKey get() = requestKey(title,artist)

private fun String.normalized() = lowercase().filter { it.isLetterOrDigit() }.ifBlank { trim() }

internal suspend fun AurralApi.completeAlbum(session:Session, page:Screen):Screen {
    val album=page.parent ?: return page
    if(album.groupId.isBlank()) return page
    val url=session.url.resolve("api/library/tracks")!!.newBuilder()
        .addQueryParameter("releaseGroupMbid",album.groupId).addQueryParameter("artistName",album.subtitle)
        .addQueryParameter("albumTitle",album.title).build()
    val catalog=request(url,session.token,routeIp=session.routeIp,array=true).objects("items")
    val existing=page.entries.map { it.title.normalized() }.toSet()
    val extra=catalog.mapIndexedNotNull { index,it ->
        val title=it.text("title").ifBlank { it.text("trackName") }
        if(title.isBlank() || title.normalized() in existing) return@mapIndexedNotNull null
        PlaylistEntry("catalog:$index",title,it.text("artistName").ifBlank { album.subtitle },false,album.title)
    }.distinctBy { it.title.normalized() }
    return page.copy(entries=page.entries+extra)
}

internal suspend fun AurralApi.requestOne(session:Session,row:PlaylistEntry,album:String,id:Long?):JSONObject {
    val body=JSONObject().put("artistName",row.artist).put("trackName",row.title)
        .put("albumName",row.album.ifBlank { album }).put("libraryTrackId",id?.takeIf { it>0 })
    return request(session.url.resolve("api/library/downloads/track")!!,session.token,body,session.routeIp)
}

internal fun Screen.missingTracks():List<PlaylistEntry> {
    fun key(row:PlaylistEntry)=row.artist.normalized() to row.title.normalized()
    val owned=entries.filter { it.ready }.map(::key).toSet()
    return entries.filter { !it.ready && it.title.isNotBlank() && it.artist.isNotBlank() && key(it) !in owned }.distinctBy(::key)
}

@Composable
internal fun RequestCollection(page:Screen,model:LibraryModel) {
    val waiting by model.waiting.collectAsState()
    val missing=remember(page.entries,waiting) { page.missingTracks().filterNot { it.queued || it.requestKey in waiting } }
    if(missing.isEmpty()) return
    var confirm by remember { mutableStateOf(false) }
    val pending by model.pending.collectAsState()
    val label=tr("Solicitar faixas ausentes","Request missing tracks")
    OutlinedButton({confirm=true},Modifier.padding(horizontal=16.dp),enabled="collection-request" !in pending && pending.none { it.startsWith("request:") }) {
        Text("$label · ${missing.size}")
    }
    if(confirm) AlertDialog({confirm=false},title={Text(page.mix?.name ?: page.parent?.title.orEmpty())},
        text={Text(tr("Solicitar ${missing.size} faixas ausentes ao Aurral?","Request ${missing.size} missing tracks from Aurral?"))},
        confirmButton={TextButton({confirm=false;model.requestMissing(page)}) {Text(tr("Solicitar","Request"))}},
        dismissButton={TextButton({confirm=false}) {Text(tr("Cancelar","Cancel"))}})
}

@Composable
internal fun CatalogReleaseTracks(session:Session,release:Release,model:LibraryModel,close:()->Unit) {
    val app=androidx.compose.ui.platform.LocalContext.current.applicationContext as Aurral
    var rows by remember(release) { mutableStateOf<List<PlaylistEntry>?>(null) }
    var error by remember(release) { mutableStateOf("") }
    val waiting by model.waiting.collectAsState()
    val pending by model.pending.collectAsState()
    LaunchedEffect(release) {
        try {
            val url=session.url.resolve("api/library/tracks")!!.newBuilder()
                .addQueryParameter("releaseGroupMbid",release.mbid)
                .addQueryParameter("artistName",release.artist).addQueryParameter("albumTitle",release.title).build()
            rows=app.api.request(url,session.token,routeIp=session.routeIp,array=true).objects("items").mapIndexedNotNull { i,row ->
                val title=row.text("title").ifBlank { row.text("trackName") }
                if(title.isBlank()) null else PlaylistEntry("catalog:$i",title,row.text("artistName").ifBlank { release.artist },false,release.title)
            }
        } catch(e:kotlinx.coroutines.CancellationException) { throw e }
        catch(e:Exception) { error=message(e) }
    }
    androidx.compose.ui.window.Dialog(close) {
        Surface(shape=androidx.compose.foundation.shape.RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(max=600.dp).padding(16.dp)) {
                Text(release.title,style=MaterialTheme.typography.titleLarge)
                Text(release.artist,style=MaterialTheme.typography.bodyMedium)
                if(rows==null && error.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
                if(rows?.isEmpty()==true) Text(tr("Nenhuma faixa encontrada.","No tracks found."))
                androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f,fill=false)) {
                    items(rows?.size ?: 0) { i ->
                        val row=rows!![i]
                        val queued=row.requestKey in waiting
                        ListItem(headlineContent={Text(row.title)},supportingContent={Text(row.artist)},trailingContent={
                            IconButton({ model.requestSong(row,release.title,null) },enabled=!queued && row.requestKey !in pending) {
                                Icon(androidx.compose.ui.res.painterResource(if(queued) R.drawable.ic_clock else R.drawable.ic_download),
                                    if(queued) tr("Solicitada","Requested") else tr("Solicitar música","Request song"))
                            }
                        })
                    }
                }
                TextButton(close) { Text(tr("Fechar","Close")) }
            }
        }
    }
}
