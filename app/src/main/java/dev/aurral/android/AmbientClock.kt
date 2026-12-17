package dev.aurral.android

import android.text.format.DateFormat
import android.view.WindowManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay

@Composable
internal fun AmbientClock(song: Track, close: () -> Unit) {
    val view = LocalView.current
    val window = (view.parent as DialogWindowProvider).window
    DisposableEffect(window) {
        val brightness = window.attributes.screenBrightness
        val keep = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val wasOn = window.attributes.flags and keep != 0
        window.addFlags(keep)
        window.attributes = window.attributes.apply { screenBrightness = .08f }
        val bars = androidx.core.view.WindowCompat.getInsetsController(window, view)
        val system = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        bars.hide(system)
        onDispose {
            if (!wasOn) window.clearFlags(keep)
            window.attributes = window.attributes.apply { screenBrightness = brightness }
            bars.show(system)
        }
    }
    var minute by remember { mutableLongStateOf(System.currentTimeMillis()/60000) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60000 - System.currentTimeMillis()%60000)
            minute = System.currentTimeMillis()/60000
        }
    }
    val y by animateFloatAsState(((minute*7)%13 - 6)/10f,tween(1200),label="Clock position")
    Box(Modifier.fillMaxSize().background(Color.Black).clickable(
        onClickLabel=tr("Sair da tela sempre ativa","Exit always-on display"),onClick=close
    ).safeDrawingPadding().padding(26.dp), contentAlignment=androidx.compose.ui.BiasAlignment(0f,y)) {
        Column(horizontalAlignment=Alignment.CenterHorizontally) {
            Text(DateFormat.getTimeFormat(view.context).format(java.util.Date(minute*60000)),
                color=Color.LightGray,fontSize=48.sp,lineHeight=58.sp,maxLines=1)
            Spacer(Modifier.height(16.dp))
            Text(song.title,color=Color.LightGray,fontSize=19.sp,maxLines=2,textAlign=TextAlign.Center,overflow=TextOverflow.Ellipsis)
            Text(song.artist,color=Color.Gray,fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaybackSlider(value:Float,onValueChange:(Float)->Unit,modifier:Modifier=Modifier,
                            enabled:Boolean,onValueChangeFinished:()->Unit) {
    val interactions = remember { MutableInteractionSource() }
    val dragging by interactions.collectIsDraggedAsState()
    val diameter by animateDpAsState(if (dragging) 20.dp else 14.dp,tween(130),label="Thumb")
    val color = MaterialTheme.colorScheme.primary
    val colors = SliderDefaults.colors(activeTrackColor=color,inactiveTrackColor=LocalContentColor.current.copy(.23f))
    Slider(value.coerceIn(0f,1f),onValueChange,modifier.heightIn(min=48.dp),enabled=enabled,
        interactionSource=interactions,onValueChangeFinished=onValueChangeFinished,
        thumb={ Box(Modifier.size(diameter).background(color.copy(if(enabled) 1f else .4f),CircleShape)) },
        track={ state -> SliderDefaults.Track(sliderState=state,modifier=Modifier.height(5.dp),
            enabled=enabled,colors=colors,thumbTrackGapSize=0.dp,drawStopIndicator=null) })
}
