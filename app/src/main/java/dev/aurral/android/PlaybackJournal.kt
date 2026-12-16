package dev.aurral.android

import android.os.SystemClock
import androidx.core.content.edit
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONArray
import org.json.JSONObject

internal data class SavedQueue(
    val songs: List<Track>, val index: Int, val position: Long, val repeat: Int, val shuffle: Boolean,
    val heard: Long, val counted: Boolean
) {
    // Store identifiers and display text only. Rebuild stream URLs from the active session.
    private fun cursor() = JSONObject().put("index", index).put("position", position).put("repeat", repeat)
        .put("shuffle", shuffle).put("heard", heard).put("counted", counted)

    fun progress(revision: String) = cursor().put("revision", revision).toString()

    fun encode(session: Session, revision: String = ""): String {
        val items = JSONArray()
        songs.forEach {
            items.put(JSONObject().put("id", it.id).put("albumId", it.albumId).put("job", it.job)
                .put("artists", JSONArray(it.credits)).put("artist", it.artist).put("title", it.title).put("album", it.album).put("history", it.recordHistory).put("automatic",it.automatic))
        }
        return cursor().put("owner", ownerId(session)).put("revision", revision).put("songs", items).toString()
    }

    companion object {
        private fun ownerId(session: Session): String {
            val bytes = (session.url.toString() + "\u0000" + session.username).toByteArray()
            return java.util.Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
        }

        fun decode(raw: String, session: Session, cursor: String? = null): SavedQueue? = runCatching {
            val data = JSONObject(raw)
            if (data.getString("owner") != ownerId(session)) return null
            val songs = data.objects("songs").map {
                Track(it.getLong("id"), it.getLong("albumId"), it.getString("title"), it.getString("artist"),
                    it.getString("album"), job = it.text("job").ifBlank { null }, recordHistory = it.getBoolean("history"), automatic=it.optBoolean("automatic"), credits=it.credits())
                    .also { song -> song.stream(session.url) }
            }
            val progress = cursor?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?.takeIf { it.text("revision").isNotEmpty() && it.text("revision") == data.text("revision") } ?: data
            val index = progress.getInt("index")
            require(index in songs.indices)
            SavedQueue(songs, index, progress.getLong("position").coerceAtLeast(0),
                progress.getInt("repeat").coerceIn(0, 2), progress.getBoolean("shuffle"),
                progress.getLong("heard").coerceAtLeast(0), progress.getBoolean("counted"))
        }.getOrNull()
    }
}

internal fun qualifies(duration: Long, heard: Long) =
    duration > 30_000L && heard >= minOf(duration / 2, 240_000L)

internal class PlaybackJournal(private val app: Aurral, private val player: Player) : Player.Listener {
    private val prefs = app.getSharedPreferences("access", 0)
    private val progress = app.getSharedPreferences("playback-position", 0)
    private val parent = SupervisorJob()
    private val scope = CoroutineScope(parent + Dispatchers.Main.immediate)
    private var restore: Job? = null
    private val writes = Channel<Pair<Session, SavedQueue?>>(Channel.CONFLATED)
    private var songs = emptyList<Track>()
    private var heard = 0L
    private var counted = false
    private var since: Long? = null
    private var ticker: Job? = null
    private var ready = false

    init {
        player.addListener(this)
        val initial = app.session
        scope.launch(Dispatchers.IO) {
            // Persist the full list only on edits. Frequent progress writes stay small for long playlists.
            var last: List<Track>? = null
            var revision = ""
            for ((owner, snapshot) in writes) {
                val changed = snapshot == null || snapshot.songs !== last
                if (changed) revision = java.util.UUID.randomUUID().toString()
                val raw = if (changed) snapshot?.encode(owner, revision) else null
                val cursor = snapshot?.progress(revision)
                synchronized(app) {
                    if (app.session === owner) {
                        if (changed) prefs.edit { putString("queue", raw) }
                        progress.edit { putString("cursor", cursor) }
                        last = snapshot?.songs
                    }
                }
            }
        }
        if (initial != null) restore = scope.launch {
            val saved = withContext(Dispatchers.IO) {
                prefs.getString("queue", null)?.let { SavedQueue.decode(it, initial, progress.getString("cursor", null)) }
            }
            if (saved != null && app.session === initial && !ready && player.mediaItemCount == 0) {
                player.pause()
                player.setMediaItems(saved.songs.map { it.media(initial.url) }, saved.index, saved.position)
                player.repeatMode = saved.repeat
                player.shuffleModeEnabled = saved.shuffle
                heard = saved.heard
                counted = saved.counted
                save()
            }
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        heard = 0
        counted = false
        since = if (player.isPlaying) SystemClock.elapsedRealtime() else null
    }

    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
            ready = true
            songs = List(player.mediaItemCount) { player.getMediaItemAt(it).song() }
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!ready) return
        if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED)) save()
        if (player.isPlaying && ticker == null) {
            ticker = scope.launch {
                while (isActive) {
                    delay(10_000)
                    save()
                }
            }
        } else if (!player.isPlaying) {
            ticker?.cancel()
            ticker = null
        }
    }

    private fun save() {
        val session = app.session ?: return
        if (!ready) return
        val now = SystemClock.elapsedRealtime()
        since?.let { heard += (now - it).coerceAtLeast(0) }
        since = if (player.isPlaying) now else null
        val index = player.currentMediaItemIndex
        val song = songs.getOrNull(index)
        val duration = player.duration
        if (song != null && song.recordHistory && !counted && qualifies(duration, heard)) {
            counted = true
            scope.launch {
                try { app.api.record(session, song, duration, System.currentTimeMillis()) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { /* Avoid duplicate submissions after ambiguous network failures. */ }
            }
        }
        writes.trySend(session to if (song == null) null else SavedQueue(songs, index,
            player.currentPosition.coerceAtLeast(0), player.repeatMode, player.shuffleModeEnabled, heard, counted))
    }

    fun close() {
        player.removeListener(this)
        save()
        writes.close()
        ticker?.cancel()
        restore?.cancel()
        parent.complete()
    }
}
