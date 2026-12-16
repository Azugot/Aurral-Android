package dev.aurral.android

import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.CachePolicy
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

private class ArtContext(val session: Session, val loader: ImageLoader)
private val LocalArt = staticCompositionLocalOf<ArtContext> { error("No session") }

@Composable
fun ArtworkProvider(session: Session, content: @Composable () -> Unit) {
    val app = LocalContext.current.applicationContext as Aurral
    val context = remember(session) {
        val loader = ImageLoader.Builder(app)
            .okHttpClient { app.api.artworkClient(session) }
            .diskCachePolicy(CachePolicy.DISABLED)
            .crossfade(120)
            .build()
        ArtContext(session, loader)
    }
    DisposableEffect(context) { onDispose { context.loader.shutdown() } }
    CompositionLocalProvider(LocalArt provides context, content = content)
}

fun albumImage(id: Long, pixels: Int = 128) = "api/library/albums/$id/cover?w=$pixels"

@Composable
fun Cover(path: String, modifier: Modifier, round: Boolean = false, alternate: String = "", artistName: String = "") {
    val art = LocalArt.current
    val sources = remember(art, path, alternate) {
        listOf(path, alternate, alternate.substringBefore('?')).mapNotNull {
            artworkUrl(art.session.url, it)?.toString()
        }.distinct()
    }
    var attempt by remember(art,sources,path,artistName) { mutableIntStateOf(0) }
    val app = LocalContext.current.applicationContext as Aurral
    var extras by remember(art,sources,artistName,path) { mutableStateOf(emptyList<String>()) }
    var finished by remember(art,sources,artistName,path) { mutableStateOf(false) }
    if (attempt >= sources.size && !finished) {
        LaunchedEffect(art,sources,artistName,path) {
            val session = art.session
            suspend fun resolve(value: String): String? {
                artworkUrl(session.url,value)?.let { return it.toString() }
                val src = value.toHttpUrlOrNull() ?: return null
                if (src.username.isNotEmpty() || src.password.isNotEmpty()) return null
                return try { app.api.assets?.proxy(src) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            val candidates = mutableListOf<String>()
            resolve(path)?.let { if (it !in sources) candidates.add(it) }
            extras = candidates.distinct()
            if (artistName.isNotBlank()) {
                for (local in listOf(true,false)) {
                    val result = try { app.api.searchResults(session,artistName,local) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { continue }
                    result.artists.firstOrNull { it.title.equals(artistName,true) }?.let {
                        candidates.add(session.url.resolve(it.image(320))!!.toString())
                    }
                    result.names.firstOrNull { it.name.equals(artistName,true) }?.let {
                        for (value in listOf(it.image,it.alternate,it.alternate.substringBefore('?')))
                            resolve(value)?.let(candidates::add)
                    }
                    extras = candidates.distinct().filterNot { it in sources }
                }
            }
            extras = candidates.distinct().filterNot { it in sources }
            finished = true
        }
    }
    val url = sources.getOrNull(attempt) ?: extras.getOrNull(attempt-sources.size)
    Box(modifier.clip(if (round) CircleShape else RoundedCornerShape(6.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        if (artistName.isNotBlank() && finished && url == null) {
            androidx.compose.material3.Text(artistName.split(" ").take(2).mapNotNull { it.firstOrNull() }
                .joinToString("").uppercase(),style=MaterialTheme.typography.headlineMedium,color=MaterialTheme.colorScheme.primary)
        } else androidx.compose.material3.Icon(painterResource(R.drawable.ic_discover), null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.outline)
        if (url != null) AsyncImage(
            model = url, onError = { if ((sources+extras).getOrNull(attempt) == url) attempt++ }, imageLoader = art.loader, contentDescription = null,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
internal fun coverColors(path: String): Pair<androidx.compose.ui.graphics.Color,androidx.compose.ui.graphics.Color> {
    val art = LocalArt.current
    val context = LocalContext.current
    val fallback = androidx.compose.ui.graphics.Color(0xFF86435E) to androidx.compose.ui.graphics.Color(0xFF493D66)
    return key(art,path) {
        produceState(fallback,path) {
            val url = artworkUrl(art.session.url,path) ?: return@produceState
            val request = coil.request.ImageRequest.Builder(context).data(url.toString()).size(32)
                .allowHardware(false).build()
            val bitmap = (art.loader.execute(request).drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return@produceState
            val candidates = mutableListOf<Pair<Float,FloatArray>>()
            for (y in 0 until bitmap.height step 2) for (x in 0 until bitmap.width step 2) {
                val hsv = FloatArray(3)
                android.graphics.Color.colorToHSV(bitmap.getPixel(x,y),hsv)
                candidates.add(hsv[1]*hsv[2] to hsv)
            }
            val top = candidates.maxByOrNull { it.first }?.second ?: return@produceState
            val other = candidates.maxByOrNull {
                val delta = kotlin.math.abs(it.second[0]-top[0])
                it.first * minOf(delta,360f-delta)
            }?.second ?: top
            fun tone(hsv: FloatArray, brightness: Float) = androidx.compose.ui.graphics.Color(
                android.graphics.Color.HSVToColor(floatArrayOf(hsv[0],hsv[1].coerceIn(.18f,.85f),brightness)))
            value = tone(top,.86f) to tone(other,.62f)
        }.value
    }
}

@Composable
internal fun PlaylistImage(list: MusicList, modifier: Modifier, fallback: @Composable () -> Unit) {
    val art = LocalArt.current
    if (list.browse.isNotEmpty()) { Cover(list.art,modifier); return }
    val path = "api/playlists/artwork/" + list.id + "?w=512&v=" + list.revision
    val source = artworkUrl(art.session.url, path)
    var loaded by remember(source) { mutableStateOf(false) }
    Box(modifier.clip(RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
        if (!loaded) fallback()
        if (source != null) AsyncImage(source.toString(), null, art.loader, Modifier.matchParentSize(),
            contentScale = ContentScale.Crop, onSuccess = { loaded = true }, onError = { loaded = false })
    }
}

// A small separable Gaussian keeps the cost independent of screen resolution, even on API 26.
private fun gaussian(source: android.graphics.Bitmap): android.graphics.Bitmap {
    val n = 64
    val input = IntArray(n*n)
    android.graphics.Bitmap.createScaledBitmap(source,n,n,true).getPixels(input,0,n,0,0,n,n)
    val kernel = (-15..15).map { kotlin.math.exp(-it*it / 50.0) }
    val sum = kernel.sum()
    fun pass(pixels: IntArray) = IntArray(n*n) { index ->
        val x = index % n
        val y = index / n
        var r = 0.0
        var g = 0.0
        var b = 0.0
        kernel.forEachIndexed { i, k ->
            val c = pixels[y*n + (x+i-15).coerceIn(0,n-1)]
            r += ((c shr 16) and 255)*k
            g += ((c shr 8) and 255)*k
            b += (c and 255)*k
        }
        android.graphics.Color.rgb((r/sum).toInt(),(g/sum).toInt(),(b/sum).toInt())
    }.let { blurred -> IntArray(n*n) { blurred[(it%n)*n+it/n] } }
    return android.graphics.Bitmap.createBitmap(pass(pass(input)),n,n,android.graphics.Bitmap.Config.ARGB_8888)
}

@Composable
internal fun BlurredCover(path: String) {
    val art = LocalArt.current
    val context = LocalContext.current
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null,art,path) {
        value = null
        val url = artworkUrl(art.session.url,path) ?: return@produceState
        val result = art.loader.execute(coil.request.ImageRequest.Builder(context)
            .data(url.toString()).size(96).allowHardware(false).build())
        val raw = (result.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { gaussian(raw).asImageBitmap() }
    }
    bitmap?.let {
        Image(it,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface.copy(alpha=.65f)))
    }
}
