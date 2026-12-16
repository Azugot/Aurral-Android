package dev.aurral.android

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

@Composable
internal fun DragRows(identity: List<*>, enabled: Boolean, onMove: (Int, Int) -> Unit,
                      modifier: Modifier = Modifier, header: (@Composable () -> Unit)? = null,
                      row: @Composable (Int) -> Unit) {
    val state = rememberLazyListState()
    val first = if (header == null) 0 else 1
    val move by rememberUpdatedState(onMove)
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    val order = remember(identity,enabled) { identity.indices.toList().toMutableStateList() }
    var source by remember(identity,enabled) { mutableIntStateOf(-1) }
    var pointer by remember { mutableFloatStateOf(0f) }
    var grab by remember { mutableFloatStateOf(0f) }
    fun itemAt(y: Float) = state.layoutInfo.visibleItemsInfo.firstOrNull {
        it.index-first in order.indices && y >= it.offset && y < it.offset + it.size
    }
    fun update() {
        val target = itemAt(pointer.coerceIn(0f,(state.layoutInfo.viewportEndOffset-1).coerceAtLeast(0).toFloat())) ?: return
        val from = order.indexOf(source)
        val to = target.index-first
        if (from >= 0 && from != to) order.add(to,order.removeAt(from))
    }
    fun finish(save: Boolean) {
        val index = source
        val target = order.indexOf(index)
        source = -1
        if (target >= 0 && target != index) {
            order.add(index,order.removeAt(target))
            if (save) move(index,target)
        }
    }
    LaunchedEffect(source,identity,enabled) {
        while (source >= 0) {
            val bottom = state.layoutInfo.viewportEndOffset
            val speed = when {
                pointer < edge -> pointer-edge
                pointer > bottom-edge -> pointer-bottom+edge
                else -> 0f
            }
            if (speed != 0f && state.scrollBy(speed.coerceIn(-edge,edge)*.25f) != 0f) update()
            delay(16)
        }
    }
    val drag = if (!enabled || identity.size < 2) Modifier else Modifier.pointerInput(identity,enabled) {
        detectDragGesturesAfterLongPress(
            onDragStart = { pos -> itemAt(pos.y)?.let {
                source = it.index-first
                pointer = pos.y
                grab = pos.y-it.offset
            } },
            onDragCancel = { finish(false) },
            onDragEnd = { finish(true) }
        ) { change, _ ->
            if (source >= 0) {
                change.consume()
                pointer = change.position.y
                update()
            }
        }
    }
    LazyColumn(modifier.then(drag),state=state) {
        if (header != null) item { Column { header() } }
        items(identity.size,key={ order[it] }) { position ->
            val index = order[position]
            val effect = if (source == index) Modifier.zIndex(1f).graphicsLayer {
                translationY = pointer-grab-(state.layoutInfo.visibleItemsInfo.firstOrNull { it.index==position+first }?.offset ?: 0)
                shadowElevation = 8.dp.toPx()
                scaleX = .98f
            }.background(MaterialTheme.colorScheme.surfaceContainerHigh) else Modifier.animateItem()
            Box(Modifier.fillMaxWidth().then(effect)) { Column { row(index) } }
        }
    }
}
