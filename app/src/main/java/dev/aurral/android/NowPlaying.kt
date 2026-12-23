package dev.aurral.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.delay

private val MediaItem.albumId get() = mediaMetadata.extras?.getLong("albumId") ?: 0L

private data class Transport(
    val item: MediaItem?, val index: Int, val playing: Boolean, val failed: Boolean,
    val previous: Boolean, val next: Boolean, val repeat: Int, val shuffle: Boolean,
    val count: Int, val duration: Long, val seekable: Boolean, val buffering: Boolean
)

internal fun Player.trackDuration() = duration.takeIf { it > 0 }
    ?: currentMediaItem?.mediaMetadata?.extras?.getLong("durationMs")?.coerceAtLeast(0) ?: 0L

private fun Player.snapshot() = Transport(
    currentMediaItem, currentMediaItemIndex,
    playWhenReady && playbackState != Player.STATE_ENDED && playerError == null, playerError != null,
    hasPreviousMediaItem(), hasNextMediaItem(), repeatMode, shuffleModeEnabled, mediaItemCount,
    trackDuration(), isCurrentMediaItemSeekable, playbackState == Player.STATE_BUFFERING
)

@Composable
fun NowPlaying(player: Player, remote: () -> Unit = {}) {
    var snapshot by remember(player) { mutableStateOf(player.snapshot()) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var timeline by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                snapshot = player.snapshot()
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) timeline++
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val item = snapshot.item ?: return
    val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as Aurral
    val guest=app.lounge.guest
    val fallback = key(item.mediaId) {
        produceState(0L, item, snapshot.duration) {
            if (snapshot.duration <= 0) {
                delay(600)
                value = app.findDuration(item.song())
            }
        }.value
    }
    val state = if (snapshot.duration > 0) snapshot else snapshot.copy(duration = fallback)
    val title = item.mediaMetadata.title?.toString().orEmpty()
    val artist = if (state.failed) tr("Falha ao tocar. Tente de novo.", "Playback failed. Try again.") else item.mediaMetadata.artist?.toString().orEmpty()
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
        Column((if(guest.active) Modifier else Modifier.skipSwipe({ player.seekToPreviousMediaItem() }, { player.seekToNextMediaItem() })).playerSwipe(up={expanded=true})) {
            if (!expanded) Progress(player, state, false)
            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable(onClickLabel = tr("Expandir player", "Expand player")) { expanded = true }, verticalAlignment = Alignment.CenterVertically) {
                    PlayingArt(item.song().cover, Modifier.size(46.dp),item.song().artwork)
                    androidx.compose.animation.Crossfade(title to artist,Modifier.weight(1f).padding(start=10.dp),
                        label=tr("Faixa atual", "Current track")) { (name,byline) -> Column { MiniTitle(name,byline) } }
                    DownloadMark(item.song())
                }
                IconButton(remote) { Icon(painterResource(R.drawable.ic_devices), tr("Dispositivos", "Devices")) }
                if(guest.active) TextButton({ guest.stop() }) { Text(tr("Sair","Leave")) }
                else {
                if (streamSwitch("miniPrevious")) IconButton({ player.seekToPreviousMediaItem() },enabled=state.previous) {
                    Icon(painterResource(R.drawable.ic_previous),tr("Anterior","Previous"),Modifier.size(28.dp))
                }
                PlayButton(player, state, false)
                if (streamSwitch("miniNext")) Next(player, state)
                }
            }
        }
    }
    if (expanded) {
        val engine = app.radio
        val autoplay = engine?.enabled?.collectAsState()?.value ?: false
        val status = engine?.message?.collectAsState()?.value.orEmpty()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val position by produceState(player.currentPosition,player,item,lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) { value=player.currentPosition.coerceAtLeast(0L); delay(if (player.isPlaying) 240 else 600) }
            }
        }
        Deck(item.song(),state.playing,position,state.duration,state.seekable && !guest.active,state.shuffle,state.repeat,!guest.active,null,
            autoplay,{engine?.toggle(it)},{expanded=false},remote,{player.seekTo(it)}, { action ->
                when (action) {
                    "previous_item" -> player.seekToPreviousMediaItem()
                    "previous" -> player.seekToPrevious()
                    "next" -> player.seekToNextMediaItem()
                    "toggle_play_pause" -> if (state.playing) player.pause() else {
                        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                        if (player.playbackState == Player.STATE_IDLE) player.prepare()
                        player.play()
                    }
                    "toggle_shuffle" -> app.jumpy.tap(player)
                    "toggle_repeat" -> player.repeatMode = if (app.jumpy.active) Player.REPEAT_MODE_OFF else nextRepeat(state.repeat)
                }
            },{engine?.start()},status,buffering=state.buffering) { modifier -> if(guest.active) JamQueue(guest,modifier) else Queue(player,state,timeline,modifier) }
    }
}

internal fun nextRepeat(mode: Int) = when (mode) {
    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
    else -> Player.REPEAT_MODE_OFF
}

@Composable
private fun PlayButton(player: Player, state: Transport, large: Boolean) {
    val toggle: () -> Unit = {
        if (state.playing) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }
    val icon: @Composable () -> Unit = {
        val size = Modifier.size(if (large) 32.dp else 24.dp)
        PlaybackIcon(state.playing,size,buffering=state.buffering)
    }
    if (large) FilledIconButton(toggle, Modifier.size(64.dp), content = icon)
    else IconButton(toggle, content = icon)
}

@Composable
private fun Next(player: Player, state: Transport) {
    IconButton({ player.seekToNextMediaItem() }, enabled = state.next) {
        Icon(painterResource(R.drawable.ic_next), tr("Próxima", "Next"), Modifier.size(28.dp))
    }
}

@Composable
private fun Queue(controller: Player, state: Transport, revision: Int, modifier: Modifier) {
    val source = (androidx.compose.ui.platform.LocalContext.current.applicationContext as Aurral).playbackSource
    val player = source.queuePlayer(controller)
    val upcoming = remember(state,revision) {
        val order = player.playbackIndices()
        order.drop(order.indexOf(state.index)+1).map { it to player.getMediaItemAt(it) }
    }
    var undo by remember(player,player.currentMediaItem) { mutableStateOf<(() -> Unit)?>(null) }
    fun offerUndo(reverse: () -> Unit) {
        fun snapshot() = player.playbackIndices().map { it to player.getMediaItemAt(it) }
        val expected = snapshot()
        val current = player.currentMediaItemIndex
        undo = {
            if (player.currentMediaItemIndex==current && expected==snapshot()) reverse()
            undo=null
        }
    }
    fun remove(entries: List<Pair<Int,androidx.media3.common.MediaItem>>) {
        val sorted = entries.sortedBy { it.first }
        if(sorted.any { (i,item) -> i>=player.mediaItemCount || player.getMediaItemAt(i)!=item }) return
        val original = player.playbackIndices()
        val shuffled = player.shuffleModeEnabled
        sorted.asReversed().forEach { player.removeMediaItem(it.first) }
        offerUndo {
            sorted.forEach { (i,item) -> player.addMediaItem(i,item) }
            if(shuffled) source.reorder(player,original)
        }
    }
    fun move(from:Int,to:Int) {
        player.moveMediaItem(from,to)
        offerUndo { player.moveMediaItem(to,from) }
    }
    DragRows(upcoming, true, { from,to ->
        val order = player.playbackIndices().toMutableList()
        val start = order.indexOf(player.currentMediaItemIndex)+1
        if (order.drop(start) == upcoming.map { it.first }) {
            if (player.shuffleModeEnabled) {
                val original = order.toList()
                order.add(start+to,order.removeAt(start+from))
                source.reorder(player,order)
                offerUndo { source.reorder(player,original) }
            } else move(upcoming[from].first,upcoming[to].first)
        }
    }, modifier.fillMaxWidth(), header = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("A seguir", "Up next"),Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=20.sp)
                if(upcoming.isNotEmpty()) TextButton({
                    remove(upcoming)
                }) { Text(tr("Limpar próximas", "Clear upcoming")) }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                key(state.index,state.shuffle) { QueueTime(player,revision) }
                undo?.let { reverse -> TextButton(reverse) { Text(tr("Desfazer","Undo")) } }
            }
            if(upcoming.isEmpty()) Text(tr("Use Tocar a seguir ou Adicionar à fila no menu de uma faixa.", "Choose Play next or Add to queue from a track menu."),Modifier.padding(vertical=12.dp))
    }) { i ->
            val (index,entry) = upcoming[i]
            if(entry.automatic && upcoming.getOrNull(i-1)?.second?.automatic != true)
                Text(tr("Sugestões do Aurral", "Aurral suggestions"),Modifier.padding(vertical=12.dp),fontWeight=FontWeight.Bold)
            Row(Modifier.fillMaxWidth().queueSwipe(entry.song()).padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Cover(entry.song().cover,Modifier.size(46.dp),alternate=entry.song().artwork)
                Spacer(Modifier.width(8.dp))
                DownloadMark(entry.song())
                Column(Modifier.weight(1f).clickable {
                    player.seekToDefaultPosition(index)
                    if(player.playbackState==Player.STATE_IDLE) player.prepare()
                    player.play()
                }.padding(10.dp)) { ItemTitle(entry.song().title,entry.song().artist) }
                if(i>0 && !state.shuffle) IconButton({move(index,index-1)}) {
                    Icon(Icons.Default.KeyboardArrowUp,tr("Subir na fila", "Move up"))
                }
                IconButton({remove(listOf(upcoming[i]))}) { Icon(Icons.Default.Close,tr("Remover da fila", "Remove from queue")) }
            }
    }
}

internal fun timeLabel(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

@Composable
private fun Progress(player: Player, state: Transport, expanded: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var position by remember(state.item, state.index) { mutableLongStateOf(player.currentPosition.coerceAtLeast(0)) }
    var dragging by remember(state.item, state.index) { mutableStateOf(false) }
    LaunchedEffect(player, state.playing, lifecycle, state.index, state.item) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do {
                if (!dragging) position = player.currentPosition.coerceAtLeast(0L)
                delay(240)
            } while (state.playing)
        }
    }
    val fraction = if (state.duration > 0) (position.toFloat() / state.duration).coerceIn(0f, 1f) else 0f
    if (expanded) {
        PlaybackSlider(fraction, { dragging = true; position = (it * state.duration).toLong() },
            modifier = Modifier.semantics { contentDescription = tr("Posição da música", "Track position") },
            enabled = state.seekable && state.duration > 0, onValueChangeFinished = {
                player.seekTo(position)
                dragging = false
            })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SmallText(timeLabel(position))
            if (state.buffering) SmallText(tr("Carregando…", "Loading…"))
            SmallText(if (state.duration > 0) timeLabel(state.duration) else "—")
        }
    } else {
        val bar = Modifier.fillMaxWidth().height(2.dp)
        if (state.buffering) LinearProgressIndicator(bar)
        else LinearProgressIndicator(progress = { if (state.duration > 0) fraction else 0f }, modifier = bar)
    }
}
