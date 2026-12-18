package dev.aurral.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun LazyListScope.heading(title: String) {
    item {
        Text(title, Modifier.padding(start = 16.dp, top = 18.dp, bottom = 10.dp),
            style = headingStyle(20))
    }
}

private fun LazyListScope.albumRail(title: String, cards: List<CardItem>, model: LibraryModel) {
    if (cards.isEmpty()) return
    heading(title)
    item {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cards, key = { it.id }) { album ->
                Column(Modifier.width(158.dp).clickable { model.open(album) }) {
                    CollectionArt(Modifier.size(158.dp),album=album,open={model.open(album)}) { Cover(album.image(360), it, album.artist || title == tr("Adicionados recentemente", "Recently added")) }
                    Spacer(Modifier.height(8.dp))
                    ItemTitle(album.title, album.subtitle)
                }
            }
        }
    }
}

private fun LazyListScope.artists(title: String, items: List<Suggestion>, model: LibraryModel) {
    if (items.isEmpty()) return
    heading(title)
    item {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items) { suggestion ->
                Column(Modifier.width(116.dp).clickable { model.select(Tab.SEARCH, suggestion.name) },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Cover(suggestion.image, Modifier.size(106.dp), round = true, alternate = suggestion.alternate, artistName = suggestion.name)
                    Spacer(Modifier.height(6.dp))
                    ItemTitle(suggestion.name, suggestion.reason)
                }
            }
        }
    }
}

internal fun LazyListScope.discoveryRows(screen: Screen, model: LibraryModel, mode: Int, layout:List<String>, all:()->Unit) {
    item {
        Text(tr("Descobrir", "Discover"), Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp),
            style = headingStyle(28))
    }
    if (mode == 0 || mode == 4) {
        val grid = mode == 4
        for (key in if(grid) listOf("made","editorial") else layout) when(key) {
            "made" -> mixes(tr("Feito para você","Made for you"),screen.made,model,grid,all)
            "editorial" -> mixes("Playlists",screen.editorial,model,grid,all)
            "artists" -> artists(tr("Artistas para descobrir","Artists to discover"),screen.picks,model)
            else -> screen.shelves.find { it.key==key }?.let { albumRail(it.title,it.albums,model) }
        }
        if (grid && screen.made.isEmpty() && screen.editorial.isEmpty() && !screen.busy)
            item { Text(tr("Nenhuma playlist disponível.","No playlists available."),Modifier.padding(16.dp)) }
        return
    }
    val rails = when (mode) {
        1 -> emptyList()
        2 -> screen.shelves.filter { it.key == "newest" || it.key == "played" }
        3 -> screen.shelves.filter { it.key == "plays" }
        else -> screen.shelves
    }
    rails.firstOrNull()?.let { albumRail(it.title, it.albums, model) }
    if (mode <= 1) artists(tr("Artistas para descobrir", "Artists to discover"), screen.picks, model)
    rails.drop(1).forEach { albumRail(it.title, it.albums, model) }
    if (mode > 0 && rails.isEmpty() && (mode != 1 || screen.picks.isEmpty()) && !screen.busy && screen.error == null)
        item { Text(tr("Ainda não há sugestões nesta seção.", "No suggestions here yet."), Modifier.padding(16.dp)) }
}

internal fun LazyListScope.catalogRows(
    screen: Screen, model: LibraryModel, pending: Set<String>, requested: Set<String>, inspect: (Release) -> Unit, confirm: (Release) -> Unit
) {
    albumRail(tr("Álbuns da biblioteca", "Library albums"), screen.local.albums, model)
    albumRail(tr("Artistas da biblioteca", "Library artists"), screen.local.artists, model)
    artists(tr("Artistas do catálogo", "Catalog artists"), screen.catalog.names, model)
    if (screen.catalog.releases.isNotEmpty()) heading(tr("Álbuns do catálogo", "Catalog albums"))
    items(screen.catalog.releases) { album ->
        val sent = album.mbid in requested
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(album.image, Modifier.size(56.dp))
            Column(Modifier.weight(1f).clickable { inspect(album) }) { ItemTitle(album.title, album.artist)
                Text(tr("Ver músicas", "View tracks"),style=MaterialTheme.typography.bodySmall) }
            when {
                sent -> SmallText(tr("Solicitado", "Requested"))
                album.owned -> TextButton({ model.findAlbum(album.title) }) {
                    Text(tr("Na biblioteca", "In library"))
                }
                album.requestable -> FilledTonalButton({ confirm(album) }, enabled = album.mbid !in pending) {
                    Text(if (album.mbid in pending) tr("Enviando…", "Sending…") else tr("Solicitar", "Request"))
                }
                else -> SmallText(tr("Sem edição", "No edition"))
            }
        }
    }
}
