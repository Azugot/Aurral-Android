package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import kotlin.math.*

private val periods = listOf("30d", "6m", "all")

internal suspend fun AurralApi.profile(session: Session, period: String): JSONObject {
    require(period in periods)
    val url = session.url.resolve("api/people/")!!.withId(session.username).newBuilder()
        .addQueryParameter("range", period).build()
    return request(url, session.token, routeIp = session.routeIp).getJSONObject("topPlays")
}

@Composable
internal fun ProfilePage(session: Session, model: LibraryModel) {
    val api = (LocalContext.current.applicationContext as Aurral).api
    var index by rememberSaveable { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var pool by remember(session) { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(session) {
        try {
            pool = api.request(session.url.resolve("api/people/pool-stats")!!, session.token,
                routeIp = session.routeIp).optJSONObject("pool")
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Comparisons are optional on self-hosted servers. */ }
    }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(session.username, Modifier.weight(1f), style = headingStyle(25),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.fillMaxWidth(.70f)) {
                SectionTabs(listOf(tr("30 dias","Last 30 days"),tr("6 meses","6 months"),tr("Sempre","All time")), index) { index = it }
            }
        }
        key(index, retry) {
            var data by remember { mutableStateOf<JSONObject?>(null) }
            var error by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(session, index) {
                try { data = api.profile(session, periods[index]) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = message(e) }
            }
            val top = data
            if (error != null) Column(Modifier.padding(16.dp)) {
                Text(error.orEmpty())
                TextButton({ retry++ }) { Text(tr("Tentar de novo","Try again")) }
            } else if (top == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
                listOf("artists", "albums").forEach { type ->
                    val artists = type == "artists"
                    val rows = top.objects(type)
                    if (rows.isNotEmpty()) {
                        heading(if (artists) tr("Artistas mais ouvidos","Top artists") else tr("Álbuns mais ouvidos","Top albums"))
                        item {
                            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(rows) { row ->
                                    val title = row.text(if (artists) "name" else "title")
                                    Column(Modifier.width(130.dp).clickable {
                                        if (artists) model.select(Tab.SEARCH, title) else model.findAlbum(title)
                                    }) {
                                        Cover(row.text("artworkUrl"), Modifier.size(130.dp), round = artists,
                                            artistName = if (artists) title else "")
                                        Spacer(Modifier.height(6.dp))
                                        ItemTitle(title, if (artists) plays(row) else row.text("artist") + " · " + plays(row))
                                    }
                                }
                            }
                        }
                    }
                }
                val tracks = top.objects("tracks")
                if (tracks.isNotEmpty()) heading(tr("Faixas mais ouvidas","Top tracks"))
                itemsIndexed(tracks) { i, row ->
                    Row(Modifier.fillMaxWidth().clickable { model.select(Tab.SEARCH, row.text("title")) }
                        .padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text((i+1).toString(), Modifier.width(30.dp), style = MaterialTheme.typography.bodySmall)
                        Column(Modifier.weight(1f).padding(end = 8.dp)) { ItemTitle(row.text("title"), row.text("artist")) }
                        SmallText(plays(row))
                    }
                }
                if (tracks.isEmpty() && top.objects("artists").isEmpty() && top.objects("albums").isEmpty())
                    item { Text(tr("Nenhuma reprodução no período.", "No plays in this period."), Modifier.padding(16.dp)) }
                top.optJSONObject("stats")?.let { stats ->
                    heading(tr("Estatísticas", "Listening stats"))
                    item { ListeningStats(stats, pool) }
                }
            }
        }
    }
}

private fun plays(row: JSONObject): String {
    val n = row.optInt("plays")
    return if (n == 1) tr("1 reprodução","1 play") else tr("$n reproduções","$n plays")
}

private fun percentile(value: Int, points: List<JSONObject>): Int? {
    if (value <= 0 || points.isEmpty()) return null
    var previous = points.first()
    for (point in points) {
        if (point.optInt("listeners") >= value) {
            val a = ln(previous.optDouble("listeners", 1.0).coerceAtLeast(1.0))
            val b = ln(point.optDouble("listeners", 1.0).coerceAtLeast(1.0))
            val t = if (b > a) ((ln(value.toDouble()) - a) / (b-a)).coerceIn(0.0,1.0) else 0.0
            return (previous.optDouble("p",0.0)*(1-t) + point.optDouble("p",0.0)*t).roundToInt().coerceIn(1,99)
        }
        previous = point
    }
    return previous.optInt("p").coerceIn(1,99)
}

@Composable
private fun ListeningStats(stats: JSONObject, pool: JSONObject?) {
    val minutes = stats.optInt("minutes")
    val artists = pool?.optJSONObject("artists")
    val obscurity = stats.optJSONObject("obscurity")
    val median = obscurity?.optInt("medianListeners") ?: 0
    val pct = percentile(median, artists?.objects("percentiles").orEmpty())
    val values = buildList {
        add(stats.optInt("plays").toString() to tr("Reproduções","Plays"))
        add((if (minutes < 60) "${minutes}m" else "${(minutes/60f).roundToInt()}h") to tr("Tempo","Listened"))
        add(stats.optInt("artists").toString() to tr("Artistas","Artists"))
        if (pct != null) add("Top ${min(pct,100-pct)}%" to if (pct <= 50) tr("Obscuridade","Obscurity") else tr("Popularidade","Mainstream"))
        else if (stats.has("uniqueTracks")) add(stats.optInt("uniqueTracks").toString() to tr("Faixas únicas","Unique tracks"))
        if (stats.has("albumPlayRate")) add(percent(stats.optDouble("albumPlayRate",0.0)) to tr("Em álbuns","Album plays"))
        if (stats.has("discoveryRate")) add(percent(stats.optDouble("discoveryRate",0.0)) to tr("Novos artistas","New artists"))
    }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        values.chunked(3).forEach { line ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { (number, label) ->
                    Column(Modifier.weight(1f)) { Text(number, style = headingStyle(21)); SmallText(label) }
                }
            }
        }
        val genres = stats.objects("genres")
        val decades = stats.objects("decades")
        val hours = stats.optJSONArray("heatmap")?.takeIf { it.length() == 168 }
        val buckets = artists?.objects("buckets").orEmpty()
        val panels = buildList<@Composable () -> Unit> {
            if (genres.isNotEmpty()) add { Genres(genres, pool) }
            if (decades.isNotEmpty()) add {
                Text(tr("Décadas", "Era drift"), style = headingStyle(17))
                val peak = decades.maxBy { it.optDouble("share", 0.0) }
                SmallText(tr("Pico em ", "Peak in ") + peak.optInt("decade"))
                Distribution(decades.map { it.optDouble("share", 0.0).toFloat() })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SmallText(decades.first().text("decade"))
                    if (decades.size > 1) SmallText(decades.last().text("decade"))
                }
            }
            if (median > 0 && buckets.isNotEmpty()) add {
                Text(tr("Obscuridade", "Obscurity curve"), style = headingStyle(17))
                SmallText(tr("Mediana de ouvintes · $median", "Median listeners · $median"))
                val marker = buckets.indexOfFirst { median >= it.optLong("min") && (it.isNull("max") || median <= it.optLong("max")) }
                Distribution(buckets.map { it.optDouble("share", 0.0).toFloat() }, marker)
                listOf("deepest", "mainstream").forEach { key ->
                    obscurity?.optJSONObject(key)?.let { SmallText(it.text("name") + " · " + it.text("listeners")) }
                }
            }
            if (hours != null) add {
                Text(tr("Ritmo de escuta", "Listening rhythm"), style = headingStyle(17))
                val days = if (english) listOf("Mon","Tue","Wed","Thu","Fri","Sat","Sun") else listOf("Seg","Ter","Qua","Qui","Sex","Sáb","Dom")
                val counts = List(168) { hours.optInt(it) }
                val max = counts.max().coerceAtLeast(1)
                val peak = counts.indexOf(counts.max())
                SmallText(days[peak / 24] + " · " + (peak % 24) + "h")
                val color = MaterialTheme.colorScheme.primary
                days.forEachIndexed { i, day ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(day, Modifier.width(26.dp), fontSize = 10.sp, lineHeight = 13.sp)
                        Canvas(Modifier.weight(1f).height(10.dp)) {
                            val w = size.width / 24
                            repeat(24) { h ->
                                drawRect(color.copy(alpha = .07f + .93f * sqrt(counts[i*24+h].toFloat()/max)),
                                    Offset(h*w,0f), Size(w*.82f, size.height))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start = 26.dp)) {
                    listOf("0","6","12","18").forEach { Text(it, Modifier.weight(1f), fontSize = 10.sp) }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 340.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.2f) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
                panels.chunked(columns).forEach { line ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        line.forEach { panel -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) { panel() } }
                    }
                }
            }
        }
    }
}

private fun percent(value: Double) = "${(value * 100).roundToInt()}%"

@Composable
private fun Genres(genres: List<JSONObject>, pool: JSONObject?) {
    var expanded by remember { mutableStateOf(false) }
    val baseline = pool?.objects("genres").orEmpty().associate { it.text("key") to it.optDouble("share",0.0) }
    fun lift(g: JSONObject): Double? = baseline[g.text("key")]?.takeIf { it > 0 }?.let { g.optDouble("share",0.0) / it }
    val ranked = genres.sortedByDescending { lift(it) ?: if (baseline.isEmpty()) it.optDouble("share",0.0) else 0.0 }
    Text(if (baseline.isEmpty()) tr("Gêneros","Genres") else tr("Afinidade","Genre over-index"), style = headingStyle(17))
    (if (expanded) ranked else ranked.take(3)).forEachIndexed { i, g ->
        Column {
            SmallText("${i+1}. " + g.text("name"))
            val ratio = lift(g)
            val value = percent(g.optDouble("share",0.0))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (ratio == null) value else "%.1f× · %s".format(ratio, value), Modifier.weight(1f), fontSize = 11.sp)
                g.objects("artists").take(3).forEach { Cover(it.text("artworkUrl"),Modifier.size(17.dp),round = true) }
            }
        }
    }
    if (genres.size > 3) TextButton({ expanded = !expanded }) { Text(if (expanded) tr("Ver menos","Show less") else tr("Ver tudo","Show all")) }
}

@Composable
private fun Distribution(values: List<Float>, marker: Int? = null) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(72.dp)) {
        val w = size.width / values.size
        val max = values.max().coerceAtLeast(.001f)
        val area = Path().apply { moveTo(0f, size.height) }
        values.forEachIndexed { i, value ->
            val h = size.height * (value/max).coerceIn(0f,1f)
            if (marker == null) drawRect(color.copy(alpha = if (value == max) .9f else .3f),
                Offset(i*w,size.height-h), Size(w*.8f,h))
            else area.lineTo((i+.5f)*w,size.height-h)
        }
        if (marker != null) {
            area.lineTo(size.width,size.height)
            area.close()
            drawPath(area, color.copy(.23f))
            if (marker >= 0) {
                val x = (marker+.5f)*w
                drawLine(color,Offset(x,0f),Offset(x,size.height),2.dp.toPx())
            }
        }
    }
}
