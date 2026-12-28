package dev.aurral.android

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal fun Track.seed() = JSONObject().apply {
    if (id > 0) put("trackIds",JSONArray().put(id.toString()))
    else if (albumId > 0) put("albumIds",JSONArray().put(albumId.toString()))
    if (artist.isNotBlank()) put("artists",JSONArray().put(JSONObject().put("name",artist)))
}

internal suspend fun AurralApi.radio(session: Session, seed: JSONObject, excluded: List<String>): List<Track> {
    val body = JSONObject(seed.toString()).put("exclude",JSONArray(excluded.distinct().takeLast(2000))).put("limit",20)
    val rows = request(session.url.resolve("api/library/radio")!!,session.token,body,session.routeIp).objects("tracks")
    val seen = excluded.toMutableSet()
    return rows.mapNotNull {
        val id = it.optLong("libraryTrackId",it.optLong("id"))
        val album = it.optLong("libraryAlbumId")
        if (id < 1 || album < 1 || !seen.add(id.toString())) null
        else Track(id,album,it.text("title"),it.text("artist"),it.text("album"),credits=it.credits(),durationMs=it.audioDuration(album))
    }
}

internal val MediaItem.automatic get() = mediaMetadata.extras?.getBoolean("automatic") == true

internal fun Player.manualQueueEnd() = (currentMediaItemIndex + 1 until mediaItemCount)
    .firstOrNull { getMediaItemAt(it).automatic } ?: mediaItemCount

// A prepared stream may update duration while recommendations are in flight.
internal fun Player.sameRadioQueue(before: Timeline): Boolean {
    if (before.windowCount != mediaItemCount) return false
    if (before === currentTimeline) return true
    val window = Timeline.Window()
    return (0 until mediaItemCount).all { before.getWindow(it,window).mediaItem == getMediaItemAt(it) }
}

// Owned by PlaybackService so an album can continue after the screen locks.
internal class RadioEngine(private val app: Aurral,private val player: Player): Player.Listener {
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val prefs = app.getSharedPreferences("playback",0)
    val enabled = MutableStateFlow(prefs.getBoolean("autoplay",false))
    val message = MutableStateFlow("")
    private var fetch: Job? = null
    private var attempted: MediaItem? = null
    init { player.addListener(this) }

    fun toggle(on: Boolean) {
        enabled.value = on
        prefs.edit().putBoolean("autoplay",on).apply()
        attempted = null
        if (on) fill() else {
            val order = player.playbackIndices()
            order.drop(order.indexOf(player.currentMediaItemIndex)+1).sortedDescending().forEach {
                if (player.getMediaItemAt(it).automatic) player.removeMediaItem(it)
            }
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        attempted = null
    }
    override fun onEvents(player: Player, events: Player.Events) {
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) fill()
    }
    private fun fill() {
        val song = player.currentMediaItem ?: return
        if (app.lounge.guest.active || !enabled.value || player.hasNextMediaItem() || player.repeatMode != Player.REPEAT_MODE_OFF ||
            fetch?.isActive == true || attempted == song) return
        attempted = song
        start(true)
    }

    fun start(auto: Boolean = false, seed: JSONObject? = null, done: ((Boolean)->Unit)? = null) {
        val session = app.session
        val current = player.currentMediaItem
        if (session == null || current == null || fetch?.isActive == true) { done?.invoke(false); return }
        val index = player.currentMediaItemIndex
        val count = player.mediaItemCount
        val timeline = player.currentTimeline
        val playing = current.song()
        val history = if (auto) player.playbackIndices().map { player.getMediaItemAt(it).song() } else listOf(playing)
        val seedKey = if (auto) current.mediaMetadata.extras?.getString(RADIO_SEED) else null
        val anchor = history.firstOrNull { it.key == seedKey } ?: playing
        val preparing = tr("Preparando rádio…", "Starting radio…")
        message.value = if (auto) "" else preparing
        fetch = scope.launch {
            var success = false
            try {
                val batch = app.recommend(session,anchor,playing,history,seed)
                if (app.session !== session || current != player.currentMediaItem || index != player.currentMediaItemIndex ||
                    count != player.mediaItemCount || app.lounge.guest.active ||
                    (auto && (!enabled.value || player.hasNextMediaItem() || player.repeatMode != Player.REPEAT_MODE_OFF))) return@launch
                if (!player.sameRadioQueue(timeline)) return@launch
                if (batch.tracks.isEmpty()) { message.value = tr("Sem novas recomendações.", "No new recommendations."); return@launch }
                val items = batch.tracks.map { batch.item(session,it,auto) }
                if (!auto) {
                    player.shuffleModeEnabled = false
                    player.repeatMode = Player.REPEAT_MODE_OFF
                    if (count > index+1) player.removeMediaItems(index+1,count)
                }
                val ended = player.playbackState == Player.STATE_ENDED
                player.addMediaItems(items)
                if (ended && (!auto || player.playWhenReady)) player.seekToDefaultPosition(index+1)
                if (!auto) {
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                    player.play()
                }
                message.value = ""
                success = true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message.value = tr("Rádio indisponível. Confira a conexão.", "Radio unavailable. Check your connection.") }
            finally {
                if (message.value == preparing) { message.value = "" }
                done?.invoke(success)
            }
        }
        fetch?.invokeOnCompletion { scope.launch { if (player.playWhenReady && attempted != player.currentMediaItem) fill() } }
    }
    fun cancelPending() { fetch?.cancel() }
    fun close() { player.removeListener(this); scope.cancel() }
}
