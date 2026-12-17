package dev.aurral.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal fun Track.remoteRow(session: Session): JSONObject {
        val song = this
        val path = song.stream(session.url).encodedPath.removePrefix(session.url.encodedPath)
        val art = artworkUrl(session.url,song.cover)?.encodedPath?.removePrefix(session.url.encodedPath)
        val row = JSONObject().put("entryId",UUID.randomUUID().toString()).put("id",song.key.take(128))
            .put("title",song.title.take(300)).put("artist",song.artist.take(300)).put("album",song.album.take(300))
            .put("src","/$path").put("recordHistory",song.recordHistory)
            .put("artwork",art?.let { "/$it" } ?: JSONObject.NULL)
        if (song.durationMs > 0) row.put("durationMs",song.durationMs)
        song.favoriteKey?.let { row.put("favoriteId",it) }
        if (song.albumId > 0 && song.id > 0) row.put("libraryAlbumId",song.albumId).put("libraryTrackId",song.id)
        return row
}

internal fun Player.playbackIndices(): List<Int> {
    val timeline = currentTimeline
    if (!shuffleModeEnabled || timeline.windowCount != mediaItemCount) return (0 until mediaItemCount).toList()
    var next = timeline.getFirstWindowIndex(true)
    return List(mediaItemCount) {
        val index = next
        next = timeline.getNextWindowIndex(index,Player.REPEAT_MODE_OFF,true)
        index
    }
}

internal fun Player.exportQueue(session: Session): JSONObject {
    require(mediaItemCount in 1..1000)
    val tracks = JSONArray()
    val order = JSONArray()
    val sequence = playbackIndices()
    for (i in 0 until mediaItemCount) {
        val song = getMediaItemAt(i).song()
        tracks.put(song.remoteRow(session))
        order.put(sequence[i])
    }
    return JSONObject().put("queue",tracks).put("playbackOrder",order).put("currentIndex",sequence.indexOf(currentMediaItemIndex))
        .put("position",currentPosition.coerceAtLeast(0)/1000.0).put("isShuffleEnabled",shuffleModeEnabled)
        .put("repeatMode",listOf("off","one","all")[repeatMode]).put("source",JSONObject.NULL).put("autoplay",true)
}

internal fun JSONObject.remoteTrack(): Track {
        val row = this
        // Only reconstruct native stream identifiers. Never follow a URL from another device.
        val src = row.text("src").substringBefore('?').removePrefix("/api/").removePrefix("/")
        val job = if (src.startsWith("playlists/stream/")) android.net.Uri.decode(src.substringAfter("playlists/stream/")) else null
        val parts = src.split('/')
        val library = parts.size == 4 && parts.take(2) == listOf("library","stream")
        require(job != null || library)
        val id = if (library) parts[3].toLong() else row.optLong("libraryTrackId")
        val album = if (library) parts[2].toLong() else row.optLong("libraryAlbumId")
        require(job != null || (id > 0 && album > 0))
        return Track(id,album,row.text("title"),row.text("artist"),row.text("album"),job = job, credits = row.credits(), durationMs = row.audioDuration(album),
            artwork = row.text("artwork"), recordHistory = row.optBoolean("recordHistory",true))
}

internal fun Player.importQueue(session: Session, snapshot: JSONObject) {
    val tracks = snapshot.objects("queue").map { it.remoteTrack().media(session.url) }
    val order = snapshot.getJSONArray("playbackOrder")
    val sequence = List(order.length()) { order.getInt(it) }
    require(sequence.sorted() == tracks.indices.toList())
    val index = snapshot.getInt("currentIndex")
    require(index in tracks.indices)
    val position = (snapshot.getDouble("position")*1000).toLong().coerceAtLeast(0)
    pause()
    setMediaItems(sequence.map { tracks[it] },index,position)
    shuffleModeEnabled = false
    repeatMode = when (snapshot.text("repeatMode")) { "all" -> 2; "one" -> 1; else -> 0 }
    prepare()
    if (snapshot.optBoolean("autoplay",true)) play()
}

// A pending import can only commit on the matching pause acknowledgement.
internal class Handoff {
    private var incoming: JSONObject? = null
    fun stage(snapshot: JSONObject, session: Session) {
        val rows = snapshot.objects("queue")
        require(rows.size in 1..1000 && snapshot.getInt("currentIndex") in rows.indices)
        rows.forEach { it.remoteTrack().stream(session.url) }
        val order = snapshot.getJSONArray("playbackOrder")
        require(List(order.length()) { order.getInt(it) }.sorted() == rows.indices.toList())
        snapshot.getDouble("position")
        incoming = snapshot
    }
    fun cancel() { incoming = null }
    fun take(): JSONObject = requireNotNull(incoming).also { cancel() }
    fun commit(player: Player, session: Session) {
        player.importQueue(session,take())
    }
}

internal class RemoteRoute {
    var cover by androidx.compose.runtime.mutableStateOf("")
    var selected by androidx.compose.runtime.mutableStateOf(false)
    var openPicker: (() -> Unit)? = null
    var submit: ((JSONObject) -> Unit)? = null
    fun queue(session: Session, songs: List<Track>, index: Int, action: String, shuffle: Boolean = false) {
        val rows = JSONArray()
        songs.take(1001).forEachIndexed { i, track ->
            val row = track.remoteRow(session)
            if (action == "play_queue" && track.key == songs[index].key && i != index)
                row.put("id",row.text("entryId"))
            rows.put(row)
        }
        val cmd = JSONObject().put("type",action).put("tracks",rows)
        if (action == "play_queue") cmd.put("startTrackId",songs[index].key.take(128)).put("shuffle",shuffle)
        submit?.invoke(cmd)
    }
}
