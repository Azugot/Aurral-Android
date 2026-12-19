package dev.aurral.android

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal fun List<Verse>.lineAt(ms: Long) = indexOfLast { it.time != null && it.time <= ms }

@Composable
internal fun verses(song: Track, duration: Long, retry: Int): List<Verse>? {
    val app = LocalContext.current.applicationContext as Aurral
    val session = app.session ?: return emptyList()
    return key(session,song.key,retry) {
        produceState<List<Verse>?>(null, duration > 0) {
            if (!value.isNullOrEmpty()) return@produceState
            value = try { app.api.assets?.lyrics(song,duration) ?: app.api.lyrics(session,song,duration) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { emptyList() }
        }.value
    }
}

@Composable
internal fun LiveLyrics(content: List<Verse>?, current: Int, focus: Boolean, seekable: Boolean,
    retry: () -> Unit, seek: (Long) -> Unit) {
    val lines = content.orEmpty()
    val scroll = rememberLazyListState()
    val dragging by scroll.interactionSource.collectIsDraggedAsState()
    var browsing by remember(content, focus) { mutableStateOf(false) }
    // Keep the grace period independent of verse changes and wait out fling inertia.
    LaunchedEffect(dragging, content, focus) {
        if (dragging) browsing = true
        else if (browsing) {
            snapshotFlow { scroll.isScrollInProgress }.first { !it }
            delay(2500)
            browsing = false
        }
    }
    LaunchedEffect(current, dragging, browsing, focus, content) {
        if (!focus && !dragging && !browsing && current in lines.indices) {
            scroll.animateScrollToItem(current,-scroll.layoutInfo.viewportSize.height/3)
        }
    }
    Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) {
        when {
            content == null -> CircularProgressIndicator()
            lines.isEmpty() -> TextButton(retry) { Text(tr("Letra indisponível · Tentar novamente", "Lyrics unavailable · Try again")) }
            focus && lines.any { it.time != null } -> AnimatedContent(current.coerceAtLeast(0), transitionSpec = {
                val dir = if (targetState >= initialState) 1 else -1
                (slideInVertically(tween(300)) { dir*it/3 } + fadeIn(tween(240))) togetherWith
                    (slideOutVertically(tween(240)) { -dir*it/3 } + fadeOut(tween(145)))
            },contentAlignment=Alignment.Center,label=tr("Verso", "Line")) { i ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(lines.getOrNull(i)?.value.orEmpty(), style = MaterialTheme.typography.headlineLarge.copy(fontSize=38.sp,lineHeight=40.sp),
                    fontWeight = FontWeight.Bold,textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                lines.getOrNull(i+1)?.let { next ->
                    Text(next.value, Modifier.clickable(enabled = seekable) { next.time?.let { seek(it) } }.padding(top = 18.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f),
                        style = MaterialTheme.typography.titleLarge,textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            }
            else -> LazyColumn(state = scroll, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 22.dp, bottom = 170.dp)) {
                itemsIndexed(lines) { index, verse ->
                    val selected = index == current
                    val target = verse.time
                    val action = if (target != null && seekable) Modifier.clickable(
                        onClickLabel = "Ir para ${timeLabel(target)}") { seek(target) } else Modifier
                    Text(verse.value, Modifier.fillMaxWidth().then(action).padding(vertical = 10.dp),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f))
                }
            }
        }
    }
}
