package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun LibraryOverview(screen: Screen, model: LibraryModel, enabled: Boolean, remote: Boolean, play: (List<Track>, Boolean) -> Unit) {
    val home = screen.overview
    val app = LocalContext.current.applicationContext as Aurral
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun start(shuffle: Boolean) {
        val session = screen.session ?: return
        if (preparing) return
        preparing = true
        error = null
        scope.launch {
            try {
                // Bound the initial queue to keep remote commands and local media sessions responsive.
                val pageLimit = if (remote) 1 else 10
                val pageCount = ((home?.count ?: 0) + 99) / 100
                val sample = shuffle && pageCount > pageLimit
                val pages = if (sample) (1..pageCount).shuffled().take(pageLimit) else (1..pageLimit).toList()
                val tracks = mutableListOf<Track>()
                for (number in pages) {
                    val page = app.api.library(session, "", number, pageSize = 100)
                    if (page.number != number) break
                    tracks.addAll(page.tracks)
                    if (!sample && !page.hasMore) break
                }
                if (tracks.isNotEmpty()) play(tracks, shuffle)
                else error = tr("Nenhuma faixa disponível.", "No playable tracks.")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = message(e) }
            finally { preparing = false }
        }
    }
    LazyColumn(contentPadding = PaddingValues(vertical = 16.dp)) {
        item {
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledIconButton({ start(false) }, enabled = enabled && !preparing && home != null) {
                    Icon(Icons.Default.PlayArrow, tr("Tocar biblioteca", "Play library"))
                }
                IconButton({ start(true) }, enabled = enabled && !preparing && home != null) {
                    Icon(painterResource(R.drawable.ic_shuffle), tr("Tocar em ordem aleatória","Shuffle play"), Modifier.size(20.dp))
                }
                Text(tr("Biblioteca", "Library"), style = headingStyle(25), maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false), overflow = TextOverflow.Ellipsis)
                home?.count?.let { Text("  $it", style = MaterialTheme.typography.bodySmall) }
                Spacer(Modifier.weight(.15f))
                IconButton({ model.refresh() }, enabled = !screen.busy) {
                    Icon(Icons.Default.Refresh, tr("Atualizar","Refresh"), Modifier.size(20.dp))
                }
            }
            if (screen.busy || preparing) LinearProgressIndicator(Modifier.fillMaxWidth())
            (screen.error ?: error)?.let {
                Column(Modifier.padding(18.dp)) {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    TextButton({ error = null; model.refresh() }) { Text(tr("Tentar de novo","Try again")) }
                }
            }
        }
        if (home == null) return@LazyColumn
        if (home.genres.isNotEmpty()) {
            item {
                RailTitle(tr("Gêneros","Genres"), if (home.genres.size > 12) {
                    { expanded = !expanded }
                } else null, expanded)
            }
            items((if (expanded) home.genres else home.genres.take(12)).chunked(2)) { pair ->
                Row(Modifier.padding(horizontal = 16.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { name ->
                        Surface(onClick = { model.browseAlbums(genre = name) }, modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                            Box(Modifier.heightIn(min = 46.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                                Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        listOf("plays","random","newest","played","released").forEach { key ->
            val rail = home.shelves.firstOrNull { it.key == key } ?: return@forEach
            item(key) {
                RailTitle(if (key == "random") tr("Explorar","Explore") else rail.title, { model.browseAlbums(sort = key) })
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(rail.albums, key = { it.id }) { album ->
                        Column(Modifier.width(166.dp).clickable { model.open(album) }) {
                            CollectionArt(Modifier.size(166.dp),album=album,open={model.open(album)}) { Cover(album.image(380),it) }
                            Spacer(Modifier.height(8.dp))
                            ItemTitle(album.title, album.subtitle)
                        }
                    }
                }
            }
        }
        if (home.genres.isEmpty() && home.shelves.isEmpty()) item {
            Text(tr("Nenhum álbum disponível.", "No albums available."), Modifier.padding(18.dp))
        }
    }
}

@Composable
private fun RailTitle(title: String, show: (() -> Unit)?, expanded: Boolean = false) {
    Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 24.dp, bottom = 6.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = headingStyle(20))
        if (show != null) TextButton(show) {
            Text(if (expanded) tr("Ver menos", "Show less") else tr("Ver tudo", "Show all"),
                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
