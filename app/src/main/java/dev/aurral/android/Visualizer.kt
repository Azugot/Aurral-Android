package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.*
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlin.math.*

@Composable
internal fun Immersive() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it,view) }
        val old = view.keepScreenOn
        view.keepScreenOn = true
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()); view.keepScreenOn = old }
    }
}

@Composable
internal fun Lava(path: String, mode: Int, playing: Boolean, local: Boolean) {
    if (mode == 2) return
    val colors = coverColors(path)
    val app = LocalContext.current.applicationContext as Aurral
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val time = remember { mutableFloatStateOf(0f) }
    val pulse = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(lifecycle,mode,local,playing) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            app.listenForBeat = local && playing && mode == 1
            var last = 0L
            try {
                while (isActive) {
                    delay(33)
                    val now = android.os.SystemClock.elapsedRealtimeNanos()
                    if (last == 0L) last = now
                    val dt = ((now-last)*1e-9f).coerceAtMost(.09f)
                    if (dt < .029f) continue
                    last = now
                    val target = if (app.listenForBeat) app.beat.coerceIn(0f,1f) else 0f
                    pulse.floatValue += (target-pulse.floatValue)*(1f-exp(-dt*if(target>pulse.floatValue) 32f else 5f))
                    time.floatValue += dt
                }
            } finally { app.listenForBeat = false }
        }
    }
    val tint = animateColorAsState(colors.first,tween(850),label="Lava")
    val shade = animateColorAsState(colors.second,tween(850),label=tr("Fundo", "Background"))
    val field = remember { LiquidField() }
    Canvas(Modifier.fillMaxSize().background(Color.Black)) {
        val image = field.render(time.floatValue,pulse.floatValue,tint.value,shade.value,size.width/size.height)
        drawImage(image,dstSize=IntSize(size.width.toInt(),size.height.toInt()),filterQuality=FilterQuality.Low)
        drawRect(Brush.verticalGradient(0f to Color.Transparent,.49f to Color.Black.copy(.38f),
            .78f to Color.Black.copy(.13f),1f to Color.Black.copy(.72f)))
    }
}

// Sample a smooth union at low resolution. Bilinear scaling softens the contour.
internal class LiquidField {
    private val n = 128
    private val pixels = IntArray(n*n)
    private val bitmap = android.graphics.Bitmap.createBitmap(n,n,android.graphics.Bitmap.Config.ARGB_8888)
    private val image = bitmap.asImageBitmap()
    private val palette = IntArray(256)
    private val x = FloatArray(5)
    private val y = FloatArray(5)
    private val radius = FloatArray(5)

    fun render(t:Float, beat:Float, tint:Color, shade:Color, aspect:Float): ImageBitmap {
        val base = lerp(Color.Black,shade,.24f)
        val halo = lerp(base,tint,.32f)
        val rim = lerp(tint,Color.White,.09f)
        val hot = lerp(tint,Color.White,.56f+.23f*beat)
        for (i in palette.indices) {
            val c = when {
                i < 90 -> lerp(base,halo,(i/90f).let { it*it })
                i < 110 -> lerp(halo,rim,(i-90)/20f)
                else -> lerp(rim,hot,(i-110)/145f)
            }
            palette[i] = c.toArgb()
        }
        val ratio = aspect.coerceIn(.45f,2.4f)
        val width = min(1.45f,ratio*.82f+.16f)
        for (i in x.indices) {
            val phase = i*1.18f
            x[i] = .5f*ratio + width*((i-2)*.16f+.047f*sin(.39f*t+phase)) + .07f*sin(.31f*t)
            y[i] = .82f + .075f*sin(.48f*t-.61f*i) - .102f*cos(phase+.59f*t) - .027f*beat
            radius[i] = .142f + .055f*width + .038f*cos(.67f*t+phase) + .044f*beat
        }
        for (row in 0 until n) for (col in 0 until n) {
            val u = col*ratio/n
            val v = row.toFloat()/n
            var d = -5f
            for (i in x.indices) {
                val dx = u-x[i]
                val dy = v-y[i]
                val f = radius[i]-sqrt(dx*dx+dy*dy)
                val merge = max(0f,.115f-abs(d-f))
                d = max(d,f)+merge*merge/.46f
            }
            pixels[row*n+col] = palette[(100+d*(if(d<0) 275 else 720)).toInt().coerceIn(0,255)]
        }
        bitmap.setPixels(pixels,0,n,0,0,n,n)
        return image
    }
}
