package dev.aurral.android

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

internal val LocalDownloads = compositionLocalOf { emptySet<String>() }

@Composable
internal fun DownloadMark(song: Track) {
    val keys = LocalDownloads.current
    if (song.key in keys || (song.id > 0 && song.id.toString() in keys)) {
        Icon(painterResource(R.drawable.ic_download),tr("Disponível neste aparelho", "Available on this device"),
            Modifier.padding(end=5.dp).size(18.dp),tint=MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun PlaybackIcon(playing: Boolean, modifier: Modifier, remote: Boolean = false, buffering: Boolean = false) {
    if (buffering) {
        androidx.compose.material3.CircularProgressIndicator(modifier, color=androidx.compose.material3.LocalContentColor.current, strokeWidth=2.dp)
        return
    }
    AnimatedContent(playing,transitionSpec = {
        (fadeIn(tween(145)) + scaleIn(tween(185),.55f)) togetherWith
            (fadeOut(tween(105)) + scaleOut(tween(120),.65f))
    },label=tr("Reprodução", "Playback")) { active ->
        if (active) Icon(painterResource(R.drawable.ic_pause),if (remote) tr("Pausar remoto", "Pause remotely") else tr("Pausar", "Pause"),modifier)
        else Icon(Icons.Default.PlayArrow,if (remote) tr("Tocar remoto", "Play remotely") else tr("Reproduzir", "Play"),modifier)
    }
}

@Composable
internal fun PlayingArt(path: String, modifier: Modifier, alternate: String = "") {
    Crossfade(path to alternate,modifier,tween(340),label=tr("Capa atual", "Current cover")) { (src,backup) ->
        Cover(src,Modifier.fillMaxSize(),alternate=backup)
    }
}

@Composable
internal fun Modifier.skipSwipe(previous: () -> Unit, next: () -> Unit): Modifier {
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    var distance by remember { mutableFloatStateOf(0f) }
    return draggable(rememberDraggableState { distance += it }, Orientation.Horizontal,
        onDragStarted = { distance = 0f }, onDragStopped = {
            if (distance > threshold) previous()
            if (distance < -threshold) next()
        })
}

@Composable
internal fun Modifier.playerSwipe(up: () -> Unit = {}, down: () -> Unit = {}): Modifier {
    val threshold = with(LocalDensity.current) { 42.dp.toPx() }
    var distance by remember { mutableFloatStateOf(0f) }
    return draggable(rememberDraggableState { distance += it },Orientation.Vertical,
        onDragStarted={ distance=0f },onDragStopped={
            if (distance > threshold) down()
            if (distance < -threshold) up()
        })
}

@Composable
internal fun SlidingPanel(content: @Composable (Modifier, (() -> Unit) -> Unit) -> Unit) {
    val offset = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { offset.animateTo(0f,tween(300, easing=LinearOutSlowInEasing)) }
    content(Modifier.graphicsLayer { translationY = size.height * offset.value }) { done ->
        if (!closing) {
            closing = true
            scope.launch {
                offset.animateTo(1f,tween(210,easing=FastOutLinearInEasing))
                done()
                closing = false
                offset.snapTo(0f)
            }
        }
    }
}
