package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

private val connectedColor: Color @Composable get() = if (MaterialTheme.colorScheme.isDark) Color(0xFFB5EB90) else Color(0xFF1C6026)

@Composable
internal fun RemotePlaying(data: JSONObject, name: String, anchor: Long, enabled: Boolean,
    minimize: () -> Unit, devices: () -> Unit, send: (JSONObject) -> Unit) {
    val row = data.getJSONObject("currentTrack")
    val song = remember(row) { runCatching { row.remoteTrack() }.getOrElse {
        Track(row.optLong("libraryTrackId"),row.optLong("libraryAlbumId"),row.text("title"),row.text("artist"),row.text("album"),artwork = row.text("artwork"),credits = row.credits())
    } }
    val duration = data.optDouble("duration",0.0).toFloat().takeIf { it > 0 } ?: song.durationMs / 1000f
    val playing = data.optBoolean("isPlaying")
    val clock by produceState(0f,data) {
        val pos = data.optDouble("position",0.0).toFloat()
        do {
            value = if (playing && duration > 0) (pos + (android.os.SystemClock.elapsedRealtime()-anchor)/1000f).coerceIn(0f,duration) else pos
            delay(300)
        } while (playing && duration > 0)
    }
    fun command(type: String, value: Double? = null) {
        if (enabled) send(JSONObject(remoteCommand("remote","id",type,value)).getJSONObject("command"))
    }
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as Aurral
    val session = app.session ?: return
    Deck(song,playing,(clock*1000).toLong(),(duration*1000).toLong(),duration>0,data.optBoolean("isShuffleEnabled"),
        when(data.text("repeatMode")) { "one" -> 1; "all" -> 2; else -> 0 },enabled,name,data.optBoolean("autoplayEnabled"),
        {send(JSONObject().put("type","set_autoplay").put("enabled",it))},minimize,devices,
        {command("seek",it/1000.0)},{command(it)},{
            val payload=JSONObject().put("type","start_radio").put("seed",song.seed()).put("label",(tr("Rádio · ", "Radio · ")+song.title).take(200))
            if (song.id>0 && song.albumId>0 || song.job!=null) payload.put("first",song.remoteRow(session))
            send(payload)
        },buffering=data.optBoolean("isBuffering") || data.optBoolean("isStarting"),volume = {
            if(data.optBoolean("canSetVolume")) Row(verticalAlignment=Alignment.CenterVertically) {
                var volume by remember { mutableStateOf<Float?>(null) }
                val muted = data.optBoolean("muted")
                IconButton({command("toggle_mute")},enabled=enabled) {
                    Icon(painterResource(R.drawable.ic_volume),if(muted) tr("Ativar som", "Unmute") else tr("Silenciar", "Mute"),tint=if(muted) Color.Gray else LocalContentColor.current)
                }
                PlaybackSlider(volume ?: data.optDouble("volume",0.0).toFloat(),{volume=it},enabled=enabled,
                    onValueChangeFinished={ volume?.let { command("set_volume",it.toDouble()) }; volume=null })
            }
        }) { modifier -> RemoteQueue(data,enabled,modifier,send) }
}

@Composable
private fun RemoteQueue(data: JSONObject, enabled: Boolean, modifier: Modifier, send: (JSONObject) -> Unit) {
    val songs = data.objects("queue")
    val order = data.optJSONArray("playbackOrder")
    val start = (data.optInt("currentIndex",-1)+1).coerceAtLeast(0)
    val upcoming = (start until (order?.length() ?: songs.size)).mapNotNull { songs.getOrNull(order?.optInt(it) ?: it) }
    fun edit(type: String) = JSONObject().put("type",type).put("revision",data.optLong("revision"))
    val keys = upcoming.map { it.text("entryId") }
    DragRows(keys, enabled && keys.none { it.isBlank() }, { from,to ->
        val ids = keys.toMutableList()
        ids.add(to,ids.removeAt(from))
        send(edit("reorder_upcoming").put("entryIds",JSONArray(ids)))
    }, modifier.fillMaxWidth(), header = {
            if (upcoming.isEmpty()) Text(tr("Sem próximas faixas disponíveis.", "No more tracks available."),Modifier.padding(vertical = 24.dp))
            else TextButton({ send(edit("clear_upcoming")) },enabled = enabled) { Text(tr("Limpar próximas", "Clear upcoming")) }
    }) { i ->
            val row = upcoming[i]
            val track = remember(row) { runCatching { row.remoteTrack() }.getOrNull() }
            Row(Modifier.queueSwipe(track,enabled),verticalAlignment = Alignment.CenterVertically) {
                val album = track?.albumId?.takeIf { it>0 } ?: row.optLong("libraryAlbumId",row.optLong("albumId"))
                Cover(if(album>0) albumImage(album,160) else row.text("artwork"),Modifier.size(40.dp),alternate=row.text("artworkUrl").ifBlank { row.text("artwork") })
                Spacer(Modifier.width(8.dp))
                track?.let { DownloadMark(it) }
                Column(Modifier.weight(1f).clickable(enabled = enabled) {
                    send(edit("skip_to").put("playbackIndex",start+i+data.optInt("windowStart")))
                }.padding(8.dp)) { ItemTitle(row.text("title"),row.text("artist")) }
                if (i > 0) IconButton({
                    val ids = upcoming.map { it.text("entryId") }.toMutableList()
                    ids.add(i-1,ids.removeAt(i))
                    send(edit("reorder_upcoming").put("entryIds",JSONArray(ids)))
                },enabled = enabled) { Icon(Icons.Default.KeyboardArrowUp,tr("Subir na fila", "Move up")) }
                IconButton({ send(edit("remove_entry").put("entryId",row.text("entryId"))) },enabled = enabled) {
                    Icon(Icons.Default.Close,tr("Remover da fila remota", "Remove from remote queue"))
                }
            }
    }
}
