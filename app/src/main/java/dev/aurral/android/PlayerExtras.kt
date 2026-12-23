package dev.aurral.android

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

internal fun spacedShuffle(input: List<Track>, order: List<Int>, artists: Int, songs: Int): List<Int> {
    if (artists == 0 && songs == 0) return order
    val pool = order.toMutableList()
    val result = mutableListOf<Int>()
    val names = input.map { musicKey(it.artist) }
    val ids = input.map { if(it.id>0) it.id.toString() else it.key }
    while (pool.isNotEmpty()) {
        val recentArtists = result.takeLast(artists).map { names[it] }.toSet()
        val recentSongs = result.takeLast(songs).map { ids[it] }.toSet()
        val pick = pool.indexOfFirst { ids[it] !in recentSongs && (names[it].isBlank() || names[it] !in recentArtists) }
        val index = if(pick>=0) pick else pool.indexOfFirst { ids[it] !in recentSongs }.coerceAtLeast(0)
        result.add(pool.removeAt(index))
    }
    return result
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class SleepTimer : Player.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    var minutes by mutableIntStateOf(0)
        private set
    private val stop = Runnable { player?.pause(); set(0) }
    fun attach(audio: ExoPlayer?) {
        set(0)
        player?.removeListener(this)
        player = audio
        audio?.addListener(this)
    }
    fun set(value: Int) {
        handler.removeCallbacks(stop)
        if (minutes == -1) player?.pauseAtEndOfMediaItems = false
        minutes = value
        if (value == -1) player?.pauseAtEndOfMediaItems = true
        if (value > 0) handler.postDelayed(stop,value*60_000L)
    }
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (minutes == -1 && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) set(0)
    }
    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED && minutes != 0) stop.run()
    }
}

@Composable
internal fun SleepPicker(app:Aurral) {
    var open by remember { mutableStateOf(false) }
    val timer = app.sleep
    fun label(n:Int) = when(n) {
        -1 -> tr("Fim da faixa","End of track")
        0 -> tr("Desligado","Off")
        else -> "$n min"
    }
    Box {
        TextButton({open=true},enabled=!app.jumpy.active) {
            Text(tr("Temporizador","Sleep timer")+" · "+label(timer.minutes))
        }
        DropdownMenu(open,{open=false}) {
            listOf(0,-1,5,10,15,30,45,60,90,120).forEach { n ->
                DropdownMenuItem({Text(label(n))},{timer.set(n); open=false})
            }
        }
    }
}

@Composable
internal fun NumberSetting(app:Aurral,key:String,title:String,range:IntRange,initial:Int=0,unit:String="",step:Int=1) {
    val prefs = app.streaming
    var value by remember(key) { mutableIntStateOf(prefs.getInt(key,initial).coerceIn(range)) }
    Text("$title · $value$unit")
    Slider(value.toFloat(),{value=(kotlin.math.round(it/step).toInt()*step).coerceIn(range)},
        valueRange=range.first.toFloat()..range.last.toFloat(),steps=(range.last-range.first)/step-1,
        onValueChangeFinished={prefs.edit().putInt(key,value).apply()})
}

@Composable
internal fun QueueTime(player:Player, revision:Int) {
    val info by produceState("",player,revision) {
        val indexes = player.playbackIndices()
        val left = indexes.drop(indexes.indexOf(player.currentMediaItemIndex).coerceAtLeast(0))
        val future = left.drop(1).map { player.getMediaItemAt(it).song().durationMs }
        val total = future.sumOf { it.coerceAtLeast(0L) }
        val unknown = future.any { it<=0 }
        while(true) {
            val duration = player.trackDuration()
            val ms = (total+duration.coerceAtLeast(0L)-player.currentPosition).coerceAtLeast(0)
            val end = java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(java.util.Date(System.currentTimeMillis()+ms))
            value = when {
                ms<=0 -> ""
                unknown || duration<=0 -> "≥ "+timeLabel(ms)
                player.repeatMode!=Player.REPEAT_MODE_OFF -> timeLabel(ms)+" · ↻"
                !player.isPlaying -> timeLabel(ms)
                else -> timeLabel(ms)+" · "+tr("Termina às ","Ends at ")+end
            }
            kotlinx.coroutines.delay(1000)
        }
    }
    if(info.isNotEmpty()) Text(info,Modifier.padding(bottom=6.dp),style=MaterialTheme.typography.bodySmall)
}
