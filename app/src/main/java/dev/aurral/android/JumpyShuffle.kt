package dev.aurral.android

import androidx.compose.runtime.*
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

@androidx.annotation.OptIn(UnstableApi::class)
internal class JumpyShuffle(private val app: Aurral, private val draw: (Int) -> Int = { kotlin.random.Random.nextInt(it) }) : Player.Listener {
    private val preferences = app.getSharedPreferences("playback",0)
    private var player: ExoPlayer? = null
    private var taps = 0
    var allowed by mutableStateOf(preferences.getBoolean("allowJumpy",false))
        private set
    var active by mutableStateOf(false)
        private set

    fun allow(value: Boolean) {
        allowed = value
        preferences.edit().putBoolean("allowJumpy",value).apply()
        if (!value) reset()
    }

    fun reset() {
        taps = 0
        if (active) player?.pauseAtEndOfMediaItems = false
        active = false
    }

    fun tap(controller: Player) {
        val audio = player ?: controller
        if (active) {
            reset()
            return
        }
        if (allowed && audio.repeatMode != Player.REPEAT_MODE_OFF && audio.mediaItemCount > 0) {
            taps++
            if (taps == 5 && audio is ExoPlayer) {
                taps = 0
                audio.shuffleModeEnabled = false
                audio.repeatMode = Player.REPEAT_MODE_ALL
                if(app.sleep.minutes == -1) app.sleep.set(0)
                active = true
                audio.pauseAtEndOfMediaItems = true
                return
            }
        } else taps = 0
        audio.shuffleModeEnabled = !audio.shuffleModeEnabled
    }

    override fun onRepeatModeChanged(mode: Int) {
        if (mode == Player.REPEAT_MODE_OFF || (active && mode != Player.REPEAT_MODE_ALL)) reset()
    }

    override fun onShuffleModeEnabledChanged(enabled: Boolean) {
        if (enabled && active) reset()
    }

    private fun jump(): Boolean {
        val audio = player ?: return false
        if (!active || !allowed || audio.repeatMode == Player.REPEAT_MODE_OFF || audio.mediaItemCount == 0) return false
        audio.seekTo(draw(audio.mediaItemCount),0L)
        return true
    }

    override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) {
        if (!ready && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && jump()) {
            player?.play()
        }
    }

    fun attach(audio: ExoPlayer, mixNext: () -> Boolean = { false }): Player {
        player = audio
        audio.addListener(this)
        return object : ForwardingPlayer(audio) {
            override fun seekToNextMediaItem() {
                if (!jump() && !mixNext()) super.seekToNextMediaItem()
            }
            override fun seekToNext() {
                if (!jump() && !mixNext()) super.seekToNext()
            }
        }
    }

    fun detach() {
        reset()
        player?.removeListener(this)
        player = null
    }
}
