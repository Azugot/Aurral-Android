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
            fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

private fun LazyListScope.albumRail(title: String, cards: List<CardItem>, model: LibraryModel) {
    if (cards.isEmpty()) return
    heading(title)
    item {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(cards, key = { it.id }) { album ->
                Column(Modifier.width(148.dp).clickable { model.open(album) }) {
                    Cover(album.image(360), Modifier.size(148.dp), album.artist || title == "Adicionados recentemente")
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

internal fun LazyListScope.discoveryRows(screen: Screen, model: LibraryModel, mode: Int) {
    item {
        Text("Descobrir", Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp),
            fontSize = 28.sp, fontWeight = FontWeight.Bold)
    }
    val rails = when (mode) {
        1 -> emptyList()
        2 -> screen.shelves.filter { it.title == "Adicionados recentemente" || it.title == "Ouvidos recentemente" }
        3 -> screen.shelves.filter { it.title == "Mais ouvidos" }
        else -> screen.shelves
    }
    rails.firstOrNull()?.let { albumRail(it.title, it.albums, model) }
    if (mode <= 1) artists("Artistas para descobrir", screen.picks, model)
    rails.drop(1).forEach { albumRail(it.title, it.albums, model) }
    if (mode > 0 && rails.isEmpty() && (mode != 1 || screen.picks.isEmpty()) && !screen.busy && screen.error == null)
        item { Text("Ainda não há sugestões nesta seção.", Modifier.padding(16.dp)) }
}

internal fun LazyListScope.catalogRows(
    screen: Screen, model: LibraryModel, pending: Set<String>, requested: Set<String>, confirm: (Release) -> Unit
) {
    albumRail("Álbuns da biblioteca", screen.local.albums, model)
    albumRail("Artistas da biblioteca", screen.local.artists, model)
    artists("Artistas do catálogo", screen.catalog.names, model)
    if (screen.catalog.releases.isNotEmpty()) heading("Álbuns do catálogo")
    items(screen.catalog.releases) { album ->
        val sent = album.mbid in requested
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(album.image, Modifier.size(56.dp))
            Column(Modifier.weight(1f)) { ItemTitle(album.title, album.artist) }
            when {
                sent -> SmallText("Solicitado")
                album.owned -> TextButton({ model.findAlbum(album.title) }) {
                    Text("Na biblioteca")
                }
                album.requestable -> FilledTonalButton({ confirm(album) }, enabled = album.mbid !in pending) {
                    Text(if (album.mbid in pending) "Enviando…" else "Solicitar")
                }
                else -> SmallText("Sem edição")
            }
        }
    }
}
