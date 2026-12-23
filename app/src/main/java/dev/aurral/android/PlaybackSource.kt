package dev.aurral.android

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.ConcurrentHashMap

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PlaybackSource(private val app: Aurral) : Player.Listener {
    private data class Origin(val local: Boolean, val hasCopy: Boolean, val preloaded:Boolean)
    private val origins = ConcurrentHashMap<String, Origin>()
    private var player: ExoPlayer? = null
    val networkChecks = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val stalled = Runnable {
        val audio = player ?: return@Runnable
        if (audio.playbackState == Player.STATE_BUFFERING && audio.playWhenReady && streaming) {
            networkChecks.tryEmit(Unit)
            useSavedCopy()
        }
    }
    @Volatile private var retry: Pair<String,Boolean>? = null

    fun attach(audio: ExoPlayer?) {
        main.removeCallbacks(stalled)
        player?.removeListener(this)
        origins.clear()
        retry = null
        app.lounge.attach(audio)
        app.ahead.attach(audio)
        player = audio
        audio?.addListener(this)
    }

    // Controllers cannot set Media3's shuffle order. Insert on the attached player
    // when shuffled, keeping the existing playback order and current item intact.
    fun enqueue(controller: Player, items: List<MediaItem>, next: Boolean) {
        val audio = player ?: controller as? ExoPlayer
        if (audio != null && audio.shuffleModeEnabled && audio.mediaItemCount > 0) {
            val order = audio.playbackIndices().toMutableList()
            val after = order.indexOf(audio.currentMediaItemIndex) + 1
            val position = if (next) after else (after until order.size)
                .firstOrNull { audio.getMediaItemAt(order[it]).automatic } ?: order.size
            val count = order.size
            order.addAll(position, items.indices.map { count + it })
            audio.addMediaItems(items)
            if (audio.mediaItemCount == order.size) {
                audio.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(
                    order.toIntArray(), kotlin.random.Random.nextLong()))
            }
            if (audio.playbackState == Player.STATE_IDLE) audio.prepare()
            return
        }
        val position = if (next) (controller.currentMediaItemIndex + 1).coerceIn(0,controller.mediaItemCount)
            else controller.manualQueueEnd()
        controller.addMediaItems(position,items)
        if (controller.playbackState == Player.STATE_IDLE) controller.prepare()
    }

    // Queue edits from the phone can use the service player to preserve the exact shuffle permutation.
    fun queuePlayer(controller:Player):Player = player ?: controller

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun reorder(audio:Player, order:List<Int>) {
        if (audio is ExoPlayer && audio.shuffleModeEnabled) {
            audio.setShuffleOrder(androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder(
                order.toIntArray(),kotlin.random.Random.nextLong()))
        } else audio.applyPlaybackOrder(order)
    }

    private fun current(): String? {
        val session = app.session ?: return null
        return player?.currentMediaItem?.song()?.stream(session.url)?.toString()
    }

    val streaming get() = player?.playWhenReady == true && current()?.let { origins[it]?.local == false } == true

    fun useLocal(uri: String): Boolean {
        if (app.api.blocked || app.api.assets?.offline == true) return true
        return retry?.takeIf { it.first == uri }?.second ?: app.streaming.getBoolean("localFirst",false)
    }

    fun record(uri: String, local: Boolean, hasCopy: Boolean, preloaded:Boolean=false) {
        origins[uri] = Origin(local,hasCopy,preloaded)
    }

    override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
        retry = null
        if (item == null) {
            origins.clear()
            return
        }
        // A restored playlist can start before its screen has rebuilt the download aliases.
        val session = app.session ?: return
        val song = item.song()
        if (song.job != null && song.id > 0) {
            app.playlistAliases.putIfAbsent(song.stream(session.url).toString(),song.id.toString())
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_MEDIA_ITEM_TRANSITION)) return
        main.removeCallbacks(stalled)
        if (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
            main.postDelayed(stalled, 4000)
        }
    }

    fun useSavedCopy() {
        val audio = player ?: return
        val uri = current() ?: return
        val origin = origins[uri] ?: return
        if (origin.local || retry?.second == true || audio.playbackState == Player.STATE_ENDED) return
        val saved = app.downloaded.value
        val song = audio.currentMediaItem?.song() ?: return
        if (!origin.hasCopy && song.key !in saved && (app.playlistAliases[uri] ?: uri) !in saved) return
        retry = uri to true
        // Discard the streaming period and its byte offsets before seeking in the saved encoding.
        val position = audio.currentPosition.coerceAtLeast(0)
        audio.stop()
        audio.seekTo(audio.currentMediaItemIndex,position)
        audio.prepare()
    }

    override fun onPlayerError(error: PlaybackException) {
        val audio = player ?: return
        val uri = current() ?: return
        val origin = origins[uri] ?: return
        if (!origin.local) networkChecks.tryEmit(Unit)
        if (retry != null || app.api.blocked) return
        if (!origin.local) {
            main.post {
                if (player === audio && current() == uri && audio.playerError === error) useSavedCopy()
            }
            return
        }
        if (app.api.assets?.offline == true || !origin.hasCopy) return
        retry = uri to false
        val index = audio.currentMediaItemIndex
        val position = audio.currentPosition.coerceAtLeast(0)
        val play = audio.playWhenReady
        // Reopen the alternate encoding by time, never at the old byte offset.
        android.os.Handler(audio.applicationLooper).post {
            if (player === audio && audio.currentMediaItemIndex == index && current() == uri &&
                audio.playerError === error && retry != null) {
                audio.seekTo(index,position)
                audio.prepare()
                audio.playWhenReady = play
            }
        }
    }

    fun refresh() {
        retry = null
        val audio = player ?: return
        if (audio.currentMediaItem == null) return
        if (app.api.blocked && origins[current() ?: return]?.local == true) return
        val position = audio.currentPosition
        audio.stop()
        audio.seekTo(position.coerceAtLeast(0))
        audio.prepare()
    }

    fun restoreQueue(owner: Session, queue: SavedQueue) {
        val audio = player ?: return
        if (app.session !== owner) return
        audio.pause()
        audio.setMediaItems(queue.songs.map { it.media(owner.url) },queue.index,queue.position)
        audio.repeatMode = queue.repeat
        audio.shuffleModeEnabled = queue.shuffle
    }

    fun details(): String {
        val audio = player ?: return ""
        val origin = origins[current() ?: return ""] ?: return ""
        val format = audio.audioFormat
        return listOfNotNull(
            if(origin.preloaded) tr("Pré-carregada","Preloaded") else if (origin.local) "Local" else "Online",
            format?.sampleMimeType?.substringAfter('/')?.replace("mp4a-latm","AAC")?.uppercase(),
            format?.bitrate?.takeIf { it > 0 }?.let { "${it/1000} kbps" },
            format?.sampleRate?.takeIf { it > 0 }?.let { "$it Hz" }
        ).joinToString(" · ")
    }
}
