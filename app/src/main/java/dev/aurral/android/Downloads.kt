package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class DownloadTile(val id: String,val title: String,val kind: String,val songs: List<Track>,val added: Long,val group: Int = -1)

internal fun Screen.tiles(filter: Int, alphabetical: Boolean): List<DownloadTile> {
    val results = mutableListOf<DownloadTile>()
    val included = mutableSetOf<String>()
    groups.forEachIndexed { index,g ->
        val playlist = g.type == "Playlist"
        g.tracks.forEach { included.add(it.key) }
        if (filter == 3 || (filter == 1 && !playlist) || (filter == 2 && playlist)) return@forEachIndexed
        val term = query.trim()
        if (g.title.contains(term,true) || g.tracks.any { (it.title+" "+it.artist).contains(term,true) })
            results.add(DownloadTile(g.key,g.title,g.type,g.tracks,g.added,index))
    }
    if (filter == 0 || filter == 3) tracks.forEach { song ->
        if (filter == 3 || song.key !in included)
            results.add(DownloadTile("t:"+song.key,song.title,tr("Faixa", "Track"),listOf(song),savedDates[song.key] ?: 0))
    }
    return if (alphabetical) results.sortedBy { it.title.lowercase() } else results.sortedByDescending { it.added }
}

@Composable
internal fun DownloadArt(songs: List<Track>, modifier: Modifier) {
    val covers = remember(songs) { songs.asSequence().map { if (it.albumId > 0) albumImage(it.albumId,320) else it.cover }
        .filter { it.isNotBlank() }.distinct().take(4).toList() }
    if (covers.size == 4) {
        Column(modifier.clip(RoundedCornerShape(8.dp))) {
            repeat(2) { y ->
                Row(Modifier.weight(1f)) {
                    repeat(2) { x -> Cover(covers[2*y+x],Modifier.weight(1f).fillMaxHeight()) }
                }
            }
        }
    } else Cover(covers.firstOrNull().orEmpty(),modifier)
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun Downloads(screen: Screen, model:LibraryModel, pinned:Set<String>, localMix:Boolean, open: (Int) -> Unit, play: (List<Track>,Int) -> Unit,
    remove: (Track) -> Unit, enqueue: (Track,Boolean) -> Unit, add: (Track) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("appearance",0) }
    var grid by remember { mutableStateOf(prefs.getBoolean("grid",true)) }
    var alphabetical by remember { mutableStateOf(prefs.getBoolean("alphabetical",false)) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val saved by model.saved.collectAsState()
    val tiles = remember(screen,filter,alphabetical,english,pinned) { screen.tiles(filter,alphabetical).sortedByDescending { it.id in pinned } }
    val songs = remember(tiles) { tiles.filter { it.group < 0 }.map { it.songs.first() } }
    val dark = MaterialTheme.colorScheme.isDark
    val green = if (dark) Color(0xFF91DC9E) else Color(0xFF17683D)
    val scroll = rememberLazyGridState()
    LaunchedEffect(filter,screen.query,alphabetical) { scroll.scrollToItem(0) }
    Column {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!screen.includeEmpty, {
                if(model.disconnected.value) model.toggleCached()
                else model.filter(listOf("overview","lists","albums","tracks")[filter],false)
            },{ Text("Downloads") },leadingIcon={Icon(if(screen.includeEmpty) Icons.Default.Add else Icons.Default.Close,null,Modifier.size(16.dp))},shape=RoundedCornerShape(24.dp))
            listOf(tr("Todas", "All"),"Playlists",tr("Álbuns", "Albums"),tr("Faixas", "Tracks")).forEachIndexed { index,text ->
                FilterChip(filter == index,{ filter = index },{ Text(text) },shape = RoundedCornerShape(24.dp),
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = green,
                        selectedLabelColor = if (dark) Color(0xFF102F1C) else Color.White))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),verticalAlignment = Alignment.CenterVertically) {
            TextButton({
                alphabetical = !alphabetical
                prefs.edit().putBoolean("alphabetical",alphabetical).apply()
            }) { Text(if (alphabetical) tr("↕  Nome", "↕  Name") else tr("↕  Recentes", "↕  Recent"),fontWeight = FontWeight.Bold) }
            if(localMix) {
                val mixing = (context.applicationContext as Aurral).mixing
                FilterChip(mixing.enabled,{mixing.enable(!mixing.enabled)},{Text(tr("Mixagem","Mixing"))})
            }
            Spacer(Modifier.weight(1f))
            Text(android.text.format.Formatter.formatShortFileSize(context,screen.bytes),style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton({ grid = !grid; prefs.edit().putBoolean("grid",grid).apply() }) {
                if (grid) Icon(Icons.AutoMirrored.Filled.List,tr("Exibir lista", "List view"))
                else Icon(painterResource(R.drawable.ic_grid),tr("Exibir grade", "Grid view"))
            }
        }
        if (screen.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (tiles.isEmpty()) Text(if (screen.bytes == 0L) tr("Use o menu de uma faixa e toque em Salvar offline.", "Open a track menu and tap Save offline.")
            else tr("Nenhum resultado neste filtro.", "No matches for this filter."),Modifier.padding(16.dp))
        else LazyVerticalGrid(if (grid) GridCells.Adaptive(100.dp) else GridCells.Fixed(1),state = scroll,
            contentPadding = PaddingValues(start = 14.dp,end = 14.dp,bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(tiles,key = { it.id }) { tile ->
                val track = tile.songs.firstOrNull() ?: Track(0,0,tile.title,"")
                var menu by remember { mutableStateOf(false) }
                val action = Modifier.fillMaxWidth().queueSwipe(track,tile.group < 0).clip(RoundedCornerShape(8.dp)).combinedClickable(onLongClick={menu=true}) {
                    if (tile.group >= 0) open(tile.group) else play(songs,songs.indexOf(track))
                }
                val label = @Composable {
                    Text(tile.title,maxLines = if (grid) 2 else 1,overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold,fontSize = if (grid) 14.sp else 16.sp,lineHeight = 18.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (tile.songs.isNotEmpty()) Icon(painterResource(R.drawable.ic_download),null,Modifier.size(14.dp),tint = green)
                        val sub = if (tile.kind == "Playlist") tile.songs.size.toString() + if (tile.songs.size == 1) tr(" faixa", " track") else tr(" faixas", " tracks") else track.artist
                        Text(tile.kind+" · "+sub,Modifier.padding(start = 4.dp),maxLines = 1,
                            overflow = TextOverflow.Ellipsis,fontSize = 12.sp,color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val options = @Composable {
                    Box {
                        IconButton({ menu = true }) {
                            Icon(Icons.Default.MoreVert,tr("Opções de ", "Options for ")+track.title,Modifier.size(24.dp)
                                .background(if (grid) Color(0xA6000000) else Color.Transparent,RoundedCornerShape(12.dp)).padding(3.dp),
                                tint = if (grid) Color.White else LocalContentColor.current)
                        }
                        if (menu && tile.group>=0) {
                            val queue=LocalQueue.current
                            Actions({menu=false}) {
                                if(tile.songs.isNotEmpty()) QueueActions { queue(tile.songs,it);menu=false }
                                Action(R.drawable.ic_info_line,tr("Abrir","Open")) { menu=false;open(tile.group) }
                                if(tile.id in saved) Action(R.drawable.ic_bin,tr("Remover download","Remove download"),danger=true) { menu=false;model.deleteGroup(tile.id) }
                            }
                        } else if (menu) TrackActions(track, true, false, { menu = false },
                            { enqueue(track, it) }, { add(track) }, { remove(track) })
                    }
                }
                if (grid) Column(action) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        DownloadArt(tile.songs,Modifier.fillMaxWidth().aspectRatio(1f))
                        options()
                    }
                    Spacer(Modifier.height(8.dp))
                    label()
                } else Row(action,verticalAlignment = Alignment.CenterVertically) {
                    DownloadArt(tile.songs,Modifier.size(62.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) { label() }
                    options()
                }
            }
        }
    }
}
