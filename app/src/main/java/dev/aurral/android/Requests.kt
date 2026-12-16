package dev.aurral.android

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import org.json.JSONObject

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
    val missing=remember(page.entries) {page.missingTracks()}
    if(missing.isEmpty()) return
    var confirm by remember { mutableStateOf(false) }
    val pending by model.pending.collectAsState()
    val label=tr("Solicitar faixas ausentes","Request missing tracks")
    OutlinedButton({confirm=true},Modifier.padding(horizontal=16.dp),enabled="collection-request" !in pending) {
        Text("$label · ${missing.size}")
    }
    if(confirm) AlertDialog({confirm=false},title={Text(page.mix?.name ?: page.parent?.title.orEmpty())},
        text={Text(tr("Solicitar ${missing.size} faixas ausentes ao Aurral?","Request ${missing.size} missing tracks from Aurral?"))},
        confirmButton={TextButton({confirm=false;model.requestMissing(page)}) {Text(tr("Solicitar","Request"))}},
        dismissButton={TextButton({confirm=false}) {Text(tr("Cancelar","Cancel"))}})
}
