package dev.aurral.android

import androidx.compose.runtime.*
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

// Owned by playback, so leaving the queue or locking the phone keeps the host connected.
internal class Lounge(private val app: Aurral) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var resumeId: String? = null
    private var player: Player? = null
    private var hosting: Job? = null
    private val ids = mutableMapOf<Any,String>()
    private val received = mutableSetOf<String>()
    var room by mutableStateOf<JSONObject?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
        private set

    val guest=JamListener(app,this)
    fun join(id:String) { player?.let { guest.join(id,it) } }

    fun attach(audio: Player?) {
        if (player !== audio) reset()
        player = audio
    }

    fun reset() {
        guest.stop()
        hosting?.cancel()
        hosting = null
        room = null
        resumeId = null
        ids.clear()
        received.clear()
        busy = false
        error = ""
    }

    internal suspend fun call(owner: Session, verb: String, path: String = "", body: JSONObject? = null): JSONObject {
        check(app.session === owner)
        val url = owner.url.resolve("api/lounge$path")!!
        return app.api.request(url,owner.token,body,owner.routeIp,verb=verb)
    }

    private fun snapshot(owner: Session, audio: Player, client: String): JSONObject {
        val timeline = audio.currentTimeline
        val window = Timeline.Window()
        fun row(index: Int): JSONObject {
            val uid = timeline.getWindow(index,window).uid
            val song = audio.getMediaItemAt(index).song()
            val entry = ids.getOrPut(uid) { UUID.randomUUID().toString() }
            return JSONObject().put("entryId",entry).put("title",song.title.take(300))
                .put("artist",song.artist.take(300)).put("album",song.album.take(300))
                .put("playlistJobId",song.job).apply {
                    if (song.id > 0 && song.albumId > 0) put("libraryTrackId",song.id).put("libraryAlbumId",song.albumId)
                    if (song.durationMs > 0) put("durationMs",song.durationMs)
                    artworkUrl(owner.url,song.cover)?.let { put("artworkUrl",it.encodedPath.take(1000)) }
                }
        }
        val current = audio.currentMediaItemIndex
        val upcoming = JSONArray()
        var next = if (timeline.isEmpty) -1 else timeline.getNextWindowIndex(current,Player.REPEAT_MODE_OFF,audio.shuffleModeEnabled)
        while (next >= 0 && upcoming.length() < 100) {
            upcoming.put(row(next))
            next = timeline.getNextWindowIndex(next,Player.REPEAT_MODE_OFF,audio.shuffleModeEnabled)
        }
        val playback = JSONObject().put("currentTrack",if (timeline.isEmpty) JSONObject.NULL else row(current))
            .put("positionMs",audio.currentPosition.coerceAtLeast(0)).put("isPlaying",audio.isPlaying)
        return JSONObject().put("hostClientId",client).put("playback",playback).put("queue",upcoming)
    }

    private fun applyRoom(owner: Session, audio: Player, value: JSONObject) {
        if (value.optLong("revision") < (room?.optLong("revision") ?: 0)) return
        room = value
        for (track in value.objects("queue")) {
            val entry = track.text("entryId")
            if (!entry.startsWith("lg_") || !received.add(entry)) continue
            val song = Track(track.optLong("libraryTrackId"),track.optLong("libraryAlbumId"),
                track.text("title"),track.text("artist"),track.text("album"),durationMs=track.optLong("durationMs"))
            if (song.id <= 0 || song.albumId <= 0) continue
            audio.addMediaItem(song.media(owner.url))
            ids[audio.currentTimeline.getWindow(audio.mediaItemCount-1,Timeline.Window()).uid] = entry
        }
    }

    fun start() {
        val owner = app.session ?: return
        val audio = player ?: return
        if (guest.active || guest.joining || busy || hosting?.isActive == true) return
        busy = true
        error = ""
        hosting = scope.launch {
            var retries = 0
            while (isActive && app.session === owner && !app.api.blocked) {
                try {
                    if (room == null) {
                        val current = call(owner,"GET").optJSONObject("current")
                        if (current != null && !current.has("hostClientId")) {
                            busy = false
                            error = tr("Saia do Lounge atual antes de iniciar outro.","Leave the current Lounge before starting another.")
                            return@launch
                        }
                        // Claim only an orphaned room. The server rejects a claim if the host is still connected.
                        resumeId = current?.getString("id")
                    }
                    host(owner,audio)
                    reset()
                    return@launch
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (room == null || e is HttpError && e.status in 400..499 || ++retries > 4) {
                        reset()
                        error = when ((e as? HttpError)?.status) {
                            404 -> tr("Lounge indisponível no servidor.","Lounge unavailable on this server.")
                            409 -> tr("Confira se outro dispositivo controla o Lounge.","Check if another device controls the Lounge.")
                            else -> message(e)
                        }
                        return@launch
                    }
                    error = tr("Reconectando ao Lounge…","Reconnecting to Lounge…")
                    delay(2500)
                }
            }
            reset()
        }
    }

    fun listen(owner:Session):Pair<Channel<JSONObject>,WebSocket> {
        val events = Channel<JSONObject>(64)
        val url = (app.api.routes?.active?.value ?: owner.url).resolve("ws")!!.newBuilder().apply {
            owner.token?.let { addQueryParameter("token",it) }
        }.build()
        val client = app.api.destination(owner.url,owner.routeIp).newBuilder().pingInterval(20,TimeUnit.SECONDS).build()
        val socket = client.newWebSocket(Request.Builder().url(url).build(),object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > 2_000_000) { events.close(IOException()); return }
                val event = runCatching { JSONObject(text) }.getOrNull() ?: return
                if (event.text("type") in setOf("connected","lounge_sync","lounge_state","lounge_ended") && !events.trySend(event).isSuccess)
                    events.close(IOException())
            }
            override fun onFailure(webSocket: WebSocket,t: Throwable,response: Response?) { events.close(IOException(t)) }
            override fun onClosing(webSocket: WebSocket,code: Int,reason: String) { events.close(IOException()) }
        })
        return events to socket
    }

    private suspend fun host(owner: Session, audio: Player) {
        val (events,socket) = listen(owner)
        var dirty = true
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_TIMELINE_CHANGED,Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_POSITION_DISCONTINUITY,Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) dirty = true
            }
        }
        audio.addListener(listener)
        try {
            val id = withTimeoutOrNull(8000) { events.receive().getString("clientId") } ?: throw IOException()
            socket.send("""{"type":"subscribe","channels":["lounge"]}""")
            val previous = room?.getString("id") ?: resumeId
            val initial = if (previous == null) call(owner,"POST",body=snapshot(owner,audio,id))
                else call(owner,"POST","/$previous/claim",JSONObject().put("hostClientId",id))
            val active = initial.getJSONObject("lounge")
            val key = active.getString("id")
            applyRoom(owner,audio,active)
            error = ""
            busy = false
            var sent = 0L
            while (currentCoroutineContext().isActive && !app.api.blocked) {
                val event = withTimeoutOrNull(350) { events.receive() }
                if (event?.text("type") == "lounge_ended" && event.text("loungeId") == key) return
                event?.optJSONObject("lounge")?.takeIf { it.text("id") == key }?.let {
                    if (it.text("hostClientId") != id) return
                    applyRoom(owner,audio,it)
                }
                val now = android.os.SystemClock.elapsedRealtime()
                if (dirty || now - sent > 10000) {
                    dirty = false
                    val updated = call(owner,"PUT","/$key/state",snapshot(owner,audio,id))
                    applyRoom(owner,audio,updated.getJSONObject("lounge"))
                    sent = now
                }
            }
        } finally {
            audio.removeListener(listener)
            socket.cancel()
            events.cancel()
        }
    }

    fun change(allow: Boolean?) {
        val owner = app.session ?: return
        val current = room ?: return
        val id = current.getString("id")
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (allow == null) {
                    call(owner,"DELETE","/$id")
                    if (room?.text("id") == id) reset()
                } else {
                    val response = call(owner,"PATCH","/$id/settings",JSONObject().put("guestQueueEnabled",allow))
                    if (room?.text("id") == id) player?.let { applyRoom(owner,it,response.getJSONObject("lounge")) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (room?.text("id") == id) error = message(e) }
            finally { if (room?.text("id") == id) busy = false }
        }
    }
}
