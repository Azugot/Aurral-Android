package dev.aurral.android

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import kotlin.math.*

internal enum class Fade { SMOOTH, LINEAR, RISE, DIP, CUT, OVERLAP }
internal enum class Tail { NONE, ECHO, AFTERGLOW }
internal enum class Tone { FLAT, BASS, HIGH_PASS, LOW_PASS, THREE_BAND }

internal data class Transition(val seconds: Int = 0, val fade: Fade = Fade.SMOOTH,
    val tone: Tone = Tone.FLAT, val start: Int = 0, val end: Int = 100, val speed: Float = 1f, val offset: Int = 0, val tail: Tail = Tail.NONE, val bands: List<Int> = listOf(25,50,75)) {
    fun gain(progress: Float, incoming: Boolean): Float {
        val x = ((progress * 100 - start) / (end - start)).coerceIn(0f, 1f)
        val t = if (incoming) x else 1f - x
        return when (fade) {
            Fade.SMOOTH -> sin(t * PI / 2).toFloat()
            Fade.LINEAR -> t
            Fade.RISE -> if (incoming) x * x else 1 - x * x
            Fade.DIP -> (2 * t - 1).coerceAtLeast(0f)
            Fade.CUT -> if ((x >= .5f) == incoming) 1f else 0f
            Fade.OVERLAP -> min(1f, 2 * t)
        }
    }

    fun encode() = listOf(seconds, fade.name, tone.name, start, end, speed, offset, tail.name, *bands.toTypedArray()).joinToString(",")
    companion object {
        fun read(value: String?) = runCatching {
            val fields = requireNotNull(value).split(',')
            val start = fields[3].toInt().coerceIn(0, 95)
            Transition(fields[0].toInt().coerceIn(0, 30), Fade.valueOf(fields[1]),
                Tone.valueOf(fields[2]), start, fields[4].toInt().coerceIn(start + 5, 100),
                fields.getOrNull(5)?.toFloatOrNull()?.takeIf { it in .95f..1.05f } ?: 1f,
                fields.getOrNull(6)?.toIntOrNull()?.coerceIn(-500,500) ?: 0,
                fields.getOrNull(7)?.let(Tail::valueOf) ?: Tail.NONE,
                List(3) { fields.getOrNull(it+8)?.toIntOrNull()?.coerceIn(10,90) ?: (it+1)*25 })
        }.getOrDefault(Transition())
    }
}

internal val Context.mixPrefs get() = getSharedPreferences("transitions", 0)
internal class MixingPreference(private val app: Aurral) {
    private val state = androidx.compose.runtime.mutableStateOf(app.mixPrefs.getBoolean("enabled",false))
    val enabled get() = state.value
    val local get() = app.lounge.room == null && !app.lounge.guest.active &&
        !app.lounge.busy && !app.lounge.guest.joining
    val active get() = enabled && local

    fun enable(value: Boolean) {
        state.value = value
        app.mixPrefs.edit().putBoolean("enabled",value).apply()
    }
}

internal fun mixKey(session: Session, list: MusicList, a: Track, b: Track) =
    digest(listOf(session.ownerKey, list.id, a.key, b.key).joinToString("\u0000"))

internal fun MediaItem.withTransition(key: String?, previous: String?): MediaItem {
    val metadata = mediaMetadata.buildUpon().setExtras(android.os.Bundle(mediaMetadata.extras ?: android.os.Bundle()).apply {
        putString("mixKey", key)
        putString("previousMixKey", previous)
    }).build()
    return buildUpon().setMediaMetadata(metadata).build()
}

internal fun overlapMs(seconds: Int, outgoing: Long, incoming: Long): Long {
    if (outgoing <= 0 || incoming <= 0) return 0
    return minOf(seconds * 1000L, outgoing / 2, incoming / 2)
}

// Only the primary deck owns audio focus, the session, playback history and queue.
@androidx.annotation.OptIn(UnstableApi::class)
internal class Mixer(private val app: Aurral, private val main: ExoPlayer, private val processor: MixProcessor, private val preview: Transition? = null) : Player.Listener {
    private val second = MixProcessor()
    private var base = 1f
    private val prefs = app.mixPrefs
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var upcoming: MediaItem? = null
    private var source: MediaItem? = null
    private var deck: ExoPlayer? = null
    private var started = false
    private var manualDeadline = 0L
    private var manualStart = 0L
    private var handoff = 0L
    private var span = 0L
    private var attempted = false
    private var appliedVolume = 1f

    private fun applyGain(gain: Float) {
        if (main.volume != appliedVolume) base = main.volume
        appliedVolume = base * gain
        main.volume = appliedVolume
    }
    private var mix = Transition()
    private var analysis: Job? = null
    private var monitor: Job? = null
    private val changes = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (preview == null && (key == null || key == source?.mediaMetadata?.extras?.getString("mixKey") ||
            key in setOf("enabled", "global", "auto", "albums", "silence", "normalize", "beats", "manual"))) reset()
    }

    init {
        main.addListener(this)
        scope.launch {
            androidx.compose.runtime.snapshotFlow { app.mixing.active }.collect { active ->
                reset()
                if (active && main.isPlaying) startMonitoring()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(changes)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying) {
            if (handoff == 0L) reset()
            return
        }
        startMonitoring()
    }

    private fun startMonitoring() {
        if (!app.mixing.active || monitor?.isActive == true) return
        monitor = scope.launch {
            while (app.mixing.active && (main.isPlaying || handoff != 0L)) {
                update()
                delay(if (started || deck != null) 20L else 250L)
            }
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) reset()
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (handoff != 0L && reason == Player.DISCONTINUITY_REASON_SEEK && newPosition.mediaItem == upcoming) return
        val incoming = deck
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && started && incoming?.isPlaying == true &&
            newPosition.mediaItem == upcoming && main.playWhenReady) {
            handoff = SystemClock.elapsedRealtime()
            applyGain(0f)
            incoming.volume = base
            main.seekTo(incoming.currentPosition + 60)
        } else reset()
    }

    fun manualNext(): Boolean {
        if (app.sleep.minutes == -1 || !app.mixing.active || !prefs.getBoolean("manual",false) || !main.isPlaying || main.nextMediaItemIndex < 0 ||
            app.jumpy.active || app.lounge.guest.active || app.lounge.room != null ||
            main.repeatMode == Player.REPEAT_MODE_ONE || main.playbackParameters.speed != 1f ||
            main.duration <= 0 || started || manualDeadline != 0L) return false
        manualDeadline = SystemClock.elapsedRealtime() + 1500
        update()
        if (deck == null) {
            manualDeadline = 0
            return false
        }
        return true
    }

    private fun update() {
        if (preview==null && app.sleep.minutes == -1) { if(deck!=null) reset(); return }
        if (!app.mixing.active) return
        if (manualDeadline != 0L && !started && (SystemClock.elapsedRealtime() >= manualDeadline || deck?.playerError != null)) {
            reset()
            main.seekToNextMediaItem()
            return
        }
        if (handoff != 0L) {
            val elapsed = SystemClock.elapsedRealtime() - handoff
            if (elapsed > 1500 || main.playerError != null || deck?.isPlaying != true ||
                main.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) reset()
            else if (main.isPlaying && elapsed >= 60) reset()
            return
        }
        val remaining = main.duration - main.currentPosition
        val index = main.nextMediaItemIndex
        if (index !in 0 until main.mediaItemCount || index == main.currentMediaItemIndex ||
            main.repeatMode == Player.REPEAT_MODE_ONE || app.jumpy.active || app.lounge.guest.active || app.lounge.room != null ||
            main.duration <= 0 || (remaining > 34000 && manualDeadline == 0L) || main.playbackParameters.speed != 1f) {
            if (deck != null) reset()
            return
        }
        val next = main.getMediaItemAt(index)
        val current = main.currentMediaItem ?: return
        if (source != current || upcoming != next) {
            val requested = manualDeadline
            reset()
            manualDeadline = requested
            source = current
            upcoming = next
            val key = current.mediaMetadata.extras?.getString("mixKey")
            val custom = key?.takeIf { it == next.mediaMetadata.extras?.getString("previousMixKey") }
                ?.let { prefs.getString(it, null) }
            val sameAlbum = current.song().albumId > 0 && current.song().albumId == next.song().albumId
            mix = when {
                preview != null -> preview
                custom != null -> Transition.read(custom)
                sameAlbum && prefs.getBoolean("albums", true) -> Transition()
                prefs.getBoolean("auto",false) -> {
                    val session = app.session ?: return
                    analysis = scope.launch {
                        val a = app.analysis(session,current.song())
                        val b = app.analysis(session,next.song())
                        if (!attempted && session === app.session) {
                            val auto = automaticMix(a,b)
                            mix = if (prefs.getBoolean("beats",false)) beatAligned(a,b,auto) else auto
                        }
                    }
                    Transition(4)
                }
                else -> Transition.read(prefs.getString("global", Transition(4).encode()))
            }
        }
        if (mix.seconds == 0 || (manualDeadline == 0L && remaining > mix.seconds * 1000L + 3000)) return
        if (!attempted) {
            attempted = true
            val session = app.session ?: return
            val url = next.song().stream(session.url).toString()
            if (app.streamNetwork() == StreamNetwork.MOBILE && !app.streaming.getBoolean("aheadMobile",false) &&
                app.indexedAudio(url) == null && app.ahead.lookup(session,url) == null) return
            deck = ExoPlayer.Builder(app,BeatRenderers(app,app,second,false)).setMediaSourceFactory(app.songSources())
                .build().apply {
                    volume = 0f
                    setMediaItem(next)
                    prepare()
                }
        }
        val other = deck ?: return
        if (other.playerError != null || (started && other.playbackState != Player.STATE_READY)) {
            reset()
            attempted = true
            source = current
            upcoming = next
            return
        }
        if (!started) {
            if (other.playbackState != Player.STATE_READY || remaining < 400) return
            val window = overlapMs(mix.seconds,main.duration,other.duration)
            if (manualDeadline == 0L && remaining > window + mix.offset) return
            if (window <= 0) return
            manualStart = main.currentPosition
            span = if (manualDeadline == 0L) remaining else minOf(remaining, window, 1200L)
            base = main.volume
            appliedVolume = base
            second.normalize = processor.normalize
            second.tone = mix.tone
            second.incoming = true
            second.bands = mix.bands
            processor.bands = mix.bands
            processor.tone = mix.tone
            processor.tail = mix.tail
            started = true
            if (mix.speed != 1f) other.setPlaybackSpeed(mix.speed)
            other.play()
        }
        if (!other.isPlaying) return
        val progress = ((main.currentPosition - manualStart).toFloat() / span).coerceIn(0f,1f)
        if (manualDeadline != 0L && progress >= 1f) {
            manualDeadline = 0L
            handoff = SystemClock.elapsedRealtime()
            applyGain(0f)
            other.volume = base
            main.seekTo(index,other.currentPosition + 60)
            return
        }
        if (mix.speed != 1f && progress > .75f) {
            val speed = 1f + (mix.speed - 1f) * (1f - progress) * 4f
            if (abs(other.playbackParameters.speed - speed) >= .002f) other.setPlaybackSpeed(speed)
        }
        processor.amount = if (mix.tone == Tone.BASS) ((progress - .45f)*10).coerceIn(0f,1f) else progress
        second.amount = 1f - processor.amount
        applyGain(mix.gain(progress,false))
        other.volume = base * mix.gain(progress,true)
    }

    private fun reset() {
        analysis?.cancel()
        main.skipSilenceEnabled = app.mixing.active && prefs.getBoolean("silence",false)
        if (started) main.volume = base
        processor.tail = Tail.NONE
        processor.amount = 0f
        second.amount = 0f
        processor.normalize = app.mixing.active && prefs.getBoolean("normalize",false)
        deck?.release()
        deck = null
        upcoming = null
        source = null
        started = false
        attempted = false
        handoff = 0L
        manualDeadline = 0L
    }

    fun close() {
        main.removeListener(this)
        prefs.unregisterOnSharedPreferenceChangeListener(changes)
        scope.cancel()
        reset()
    }
}
