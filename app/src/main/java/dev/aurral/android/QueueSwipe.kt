package dev.aurral.android

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlin.math.abs

internal data class QueueSwipes(val append: Boolean, val next: Boolean)
internal val LocalQueueSwipes = compositionLocalOf { QueueSwipes(false,false) }

// Directions are physical, independent of the interface language.
@Composable
internal fun Modifier.queueSwipe(track: Track?, enabled: Boolean = true): Modifier {
    val directions = LocalQueueSwipes.current
    if (!enabled || track == null) return this
    // Consume horizontal drags even when both shortcuts are off, so they cannot become taps.
    if (!directions.append && !directions.next) return pointerInput(Unit) {
        detectHorizontalDragGestures { _, _ -> }
    }
    val queue by rememberUpdatedState(LocalQueue.current)
    val song by rememberUpdatedState(track)
    val haptic = LocalHapticFeedback.current
    val append = painterResource(R.drawable.ic_queue_end)
    val next = painterResource(R.drawable.ic_next_in_line)
    val colors = MaterialTheme.colorScheme
    var distance by remember(track.key,directions) { mutableFloatStateOf(0f) }
    var dragging by remember(track.key,directions) { mutableStateOf(false) }
    val offset by animateFloatAsState(distance, if (dragging) snap() else spring(stiffness=500f),label="Queue swipe")

    return pointerInput(track.key,directions) {
        val threshold = minOf(64.dp.toPx(),size.width*.32f).coerceAtLeast(1f)
        var total = 0f
        fun clear() {
            total = 0f
            distance = 0f
            dragging = false
        }
        detectHorizontalDragGestures(
            onDragStart = { clear(); dragging = true },
            onDragCancel = ::clear,
            onDragEnd = {
                val released = distance
                clear()
                if (abs(released) >= threshold) queue(listOf(song.copy(automatic=false)),released < 0f)
            }
        ) { _, delta ->
            total += delta
            val limit = threshold*1.35f
            val before = abs(distance) >= threshold
            distance = total.coerceIn(if (directions.next) -limit else 0f,if (directions.append) limit else 0f)
            if (!before && abs(distance) >= threshold) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }.drawWithContent {
        val x = offset
        if (abs(x) < 1f) {
            drawContent()
        } else clipRect {
            val right = x > 0
            val width = abs(x)
            val left = if (right) 0f else size.width-width
            val fraction = (width/minOf(64.dp.toPx(),size.width*.32f).coerceAtLeast(1f)).coerceAtMost(1f)
            val bg = if (right) colors.primary else colors.tertiary
            val fg = if (right) colors.onPrimary else colors.onTertiary
            drawRect(bg.copy(alpha=.35f+.65f*fraction),Offset(left,0f),Size(width,size.height))
            val side = minOf(24.dp.toPx(),width*.8f,size.height)
            translate(left+(width-side)/2,(size.height-side)/2) {
                with(if (right) append else next) { draw(Size(side,side),colorFilter=ColorFilter.tint(fg)) }
            }
            translate(x,0f) { this@drawWithContent.drawContent() }
        }
    }
}
