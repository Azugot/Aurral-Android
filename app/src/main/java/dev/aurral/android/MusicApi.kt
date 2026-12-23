package dev.aurral.android

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject

internal fun HttpUrl.withId(id: String): HttpUrl {
    require(id.isNotBlank() && id != "." && id != ".." && '/' !in id && '\\' !in id)
    return newBuilder().addPathSegment(id).build()
}

data class MusicList(val id: String, val name: String, val flow: Boolean, val size: Int?,
    val synced: Boolean, val history: Boolean, val owner: Long? = null,
    val members: Map<Long,String> = emptyMap(), val availability: Boolean = false, val revision: Long = 0,
    val ownerName: String = "", val provider: String = "", val browse: String = "", val art: String = "",
    val keepRemoved:Boolean=false, val syncHours:Int=24)

data class PlaylistEntry(val id: String, val title: String, val artist: String, val ready: Boolean, val album:String="", val queued: Boolean = false)
data class ListContents(val playable: List<Track>, val unavailable: Int, val entries: List<PlaylistEntry>)
data class JobRow(val title: String, val artist: String, val status: String, val label: String,
    val detail: String, val job: String, val canReview: Boolean, val canCancel: Boolean)
data class JobPage(val rows: List<JobRow>, val paused: Boolean, val total: Int, val hasNext: Boolean)
enum class Decision(val path: String, private val translate: () -> String) {
    APPROVE("approve", { tr("Aprovar", "Approve") }), DENY("deny", { tr("Rejeitar", "Reject") }), CANCEL("cancel", { tr("Cancelar download", "Cancel download") });
    val label get() = translate()
}
enum class Feed(private val translate: () -> String) {
    QUEUE({ tr("Fila", "Queue") }), REVIEW({ tr("Revisão", "Review") }), HISTORY({ "Downloads" }), PLAYS({ tr("Ouvidas", "Listening history") });
    val label get() = translate()
}
data class Listen(val title: String, val artist: String, val time: Long, val track: Track? = null)
data class Verse(val time: Long?, val value: String)
const val PAGE = 25

private suspend fun AurralApi.get(session: Session, path: String) =
    request(session.url.resolve("api/$path")!!, session.token, routeIp = session.routeIp)

suspend fun AurralApi.lists(session: Session): List<MusicList> {
    val data = get(session, "playlists/status")
    fun parse(key: String, flow: Boolean) = data.objects(key).mapNotNull {
        val id = it.text("id").ifBlank { return@mapNotNull null }
        MusicList(id, it.text("name").ifBlank { id }, flow, it.optInt("trackCount", -1).takeIf { n -> n >= 0 },
            it.optJSONObject("importSource")?.optBoolean("syncEnabled") == true, it.optBoolean("recordHistory", true),
            it.optLong("ownerUserId").takeIf { n -> n > 0 },
            it.objects("members").associate { member -> member.optLong("id") to member.text("username") },
            it.optBoolean("showTrackAvailability"), it.optLong("artworkRevision"),
            it.text("ownerUsername"), it.optJSONObject("importSource")?.text("provider").orEmpty(),
            keepRemoved=it.optJSONObject("importSource")?.optBoolean("keepRemovedTracks")==true,
            syncHours=it.optJSONObject("importSource")?.optInt("syncIntervalHours",24) ?: 24)
    }
    return parse("staticPlaylists", false) + parse("flows", true)
}

internal suspend fun AurralApi.playlistJobs(session: Session, list: MusicList): List<JSONObject> {
    val url = session.url.resolve("api/playlists/jobs/")!!.withId(list.id)
    return request(url, session.token, routeIp = session.routeIp, array = true).objects("items")
}

suspend fun AurralApi.contents(session: Session, list: MusicList): ListContents {
    if (list.browse.isNotBlank()) {
        val url = session.url.resolve("api/discover/playlists/")!!.withId(list.browse).withId(list.id.substringAfter(':'))
        val rows = request(url,session.token,routeIp=session.routeIp).objects("tracks")
        val playable = mutableListOf<Track>()
        val entries = rows.mapIndexed { index, row ->
            val owned = row.optJSONObject("owned")
            val id = owned?.optLong("libraryTrackId") ?: 0L
            val album = owned?.optLong("libraryAlbumId") ?: 0L
            val title = row.text("trackName").ifBlank { row.text("title") }
            val artist = row.text("artistName").ifBlank { row.text("artist") }
            val ready = id > 0 && album > 0
            if (ready) playable += Track(id,album,title,artist,row.text("albumName"),artwork=row.text("artworkUrl"), credits=row.credits(),durationMs=row.audioDuration(album))
            PlaylistEntry(index.toString(),title,artist,ready,row.text("albumName"))
        }
        return ListContents(playable,rows.size-playable.size,entries)
    }
    val jobs = playlistJobs(session, list)
    val playable = jobs.mapNotNull {
        val id = it.text("id")
        if (it.text("status") != "done" || id.isBlank()) return@mapNotNull null
        Track(it.optLong("libraryTrackId"), it.optLong("libraryAlbumId"),
            it.text("trackName").ifBlank { it.text("title") }, it.text("artistName").ifBlank { it.text("artist") },
            it.text("albumName").ifBlank { it.text("album") }, job = id, artwork = it.text("artworkUrl"),
            favoriteKey = it.text("favoriteId").takeIf { key -> key.startsWith("song:") && key.length > 5 },
            favorite = it.optBoolean("userFavorite"),
            recordHistory = list.history, credits = it.credits(), durationMs = it.audioDuration(it.optLong("libraryAlbumId")))
    }
    return ListContents(playable, jobs.size - playable.size, jobs.map {
        PlaylistEntry(it.text("id"), it.text("trackName").ifBlank { it.text("title") },
            it.text("artistName").ifBlank { it.text("artist") }, it.text("status") == "done" && it.text("id").isNotBlank(),it.text("albumName"),it.text("status") in activeRequests)
    })
}

suspend fun AurralApi.addTrack(session: Session, track: Track, list: MusicList?, name: String = "") {
    require(track.job == null && track.id > 0 && track.albumId > 0)
    val base = session.url.resolve("api/playlists/static-playlists")!!
    val song = JSONObject().put("trackName", track.title).put("artistName", track.artist)
        .put("albumName", track.album).put("libraryTrackId", track.id).put("libraryAlbumId", track.albumId)
    val body = JSONObject().put("tracks", JSONArray().put(song))
    val url = if (list == null) {
        require(name.isNotBlank())
        body.put("name", name.trim()).put("downloadMissing", false)
        base
    } else {
        require(!list.flow && !list.synced)
        base.withId(list.id).newBuilder().addPathSegment("tracks").build()
    }
    val response = request(url, session.token, body, session.routeIp)
    if (!response.optBoolean("success", true) || response.objects("rejected").isNotEmpty()) throw IOException()
}

private fun JSONObject.row(): JobRow {
    val status = text("status")
    val job = text("jobId").takeIf { it != "." && it != ".." && '/' !in it && '\\' !in it }.orEmpty()
    val label = when (status) {
        "pending", "queued" -> tr("Na fila", "Queued")
        "blocked" -> tr("Revisão necessária", "Needs review")
        "processing" -> if (text("statusLabel").contains("search", true)) tr("Buscando", "Searching") else tr("Em andamento", "In progress")
        "downloading" -> tr("Baixando", "Downloading")
        "completed", "done", "available" -> tr("Concluído", "Completed")
        "failed" -> tr("Falha", "Failed")
        "cancelled", "canceled" -> tr("Cancelado", "Canceled")
        else -> text("statusLabel").ifBlank { status }
    }
    val details = listOf(text("progressLabel"), text("qualityLabel"), text("sourceSummary"),
        text("error"), if (status == "blocked") text("sourceFilename") else "").filter { it.isNotBlank() }
    return JobRow(text("trackName").ifBlank { text("title") }, text("artistName").ifBlank { text("subtitle") },
        status, label, details.distinct().joinToString(" · "), job,
        status == "blocked" && job.isNotBlank() && optBoolean("canReview"),
        text("kind") == "track_download" && status in setOf("pending", "processing") && job.isNotBlank() && optBoolean("canControl"))
}

suspend fun AurralApi.activity(session: Session, feed: Feed, offset: Int, force: Boolean): JobPage {
    val view = if (feed == Feed.HISTORY) "history" else "queue"
    val filter = if (feed == Feed.REVIEW) "&status=review" else ""
    val data = get(session, "requests/page?view=$view&limit=$PAGE&offset=$offset&refresh=$force$filter")
    val parents = data.objects("items")
    val rows = parents.flatMap { p -> p.objects("children").ifEmpty { listOf(p) } }
        .map { it.row() }.filter { feed != Feed.REVIEW || it.status == "blocked" }
    val total = data.optInt("matching", parents.size)
    return JobPage(rows, data.optBoolean("paused"), total, offset + parents.size < total && parents.isNotEmpty())
}

suspend fun AurralApi.decide(session: Session, row: JobRow, decision: Decision) {
    require(if (decision == Decision.CANCEL) row.canCancel else row.canReview && row.status == "blocked")
    val url = session.url.resolve("api/playlists/jobs/")!!.withId(row.job).newBuilder()
        .addPathSegment(decision.path).build()
    val result = request(url, session.token, JSONObject(), session.routeIp)
    if (!result.optBoolean("success", true)) throw IOException()
}

// Subscribe only while the queue or review screen is visible. No repeated idle HTTP requests.
fun AurralApi.activityEvents(session: Session) = callbackFlow {
    val url = (routes?.active?.value ?: session.url).resolve("ws")!!.newBuilder().apply {
        session.token?.let { addQueryParameter("token", it) }
    }.build()
    val client = destination(session.url, session.routeIp).newBuilder()
        .pingInterval(30, TimeUnit.SECONDS).build()
    val socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send("""{"type":"subscribe","channels":["downloads","library"]}""")
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            val channel = runCatching { JSONObject(text).optString("channel") }.getOrNull()
            if (channel == "downloads" || channel == "library") trySend(Unit)
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close() }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { close() }
    })
    awaitClose { socket.cancel() }
}

suspend fun AurralApi.plays(session: Session, offset: Int) =
    get(session, "play-events?limit=$PAGE&offset=$offset").objects("events").map {
        val title = it.text("title")
        val artist = it.text("artist")
        val id = it.optLong("libraryTrackId",it.optLong("trackId"))
        val album = it.optLong("libraryAlbumId",it.optLong("albumId"))
        val job = it.text("trackId").takeIf { key -> key.startsWith("job:") && key.length>4 }?.drop(4)
        val track = if (job!=null || (id>0 && album>0)) Track(id,album,title,artist,it.text("album"),job=job) else null
        Listen(title, artist, it.optLong("playedAt"),track)
    }

suspend fun AurralApi.record(session: Session, song: Track, duration: Long, time: Long) {
    if (!song.recordHistory || song.artist.isBlank() || song.title.isBlank()) return
    request(session.url.resolve("api/play-events")!!, session.token, song.playEvent(duration,time), session.routeIp)
}

internal fun Track.playEvent(duration: Long, time: Long): JSONObject {
    val song = this
    val data = JSONObject().put("trackId", song.key).put("artist", song.artist)
        .put("title", song.title).put("album", song.album).put("durationMs", duration)
        .put("playedAt", time).put("source", "android")
    if (song.albumId > 0) data.put("albumId", song.albumId)
    return data
}

suspend fun AurralApi.lyrics(session: Session, song: Track, duration: Long): List<Verse> {
    val url = session.url.resolve("api/lyrics")!!.newBuilder()
        .addQueryParameter("artist", song.artist).addQueryParameter("title", song.title)
        .addQueryParameter("album", song.album).apply {
            if (duration > 0) addQueryParameter("durationMs", duration.toString())
            if (song.albumId > 0 && song.id > 0) {
                addQueryParameter("libraryTrackId", song.id.toString())
                addQueryParameter("libraryAlbumId", song.albumId.toString())
            }
        }.build()
    val result = request(url, session.token, routeIp = session.routeIp).optJSONObject("lyrics") ?: return emptyList()
    val synced = result.optBoolean("synced")
    return result.objects("lines").map { line ->
        Verse(if (synced && !line.isNull("start")) line.optLong("start").coerceAtLeast(0) else null, line.text("value"))
    }
}
