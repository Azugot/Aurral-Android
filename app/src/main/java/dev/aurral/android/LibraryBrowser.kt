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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun LibraryBrowser(screen:Screen,model:LibraryModel,saved: Map<String,Boolean>,
    song: @Composable (List<Track>,Int,Boolean)->Unit) {
    val prefs=LocalContext.current.getSharedPreferences("appearance",0)
    var grid by remember { mutableStateOf(prefs.getBoolean("shelves",false)) }
    var sort by remember { mutableIntStateOf(prefs.getInt("sort",0)) }
    var choosing by remember { mutableStateOf(false) }
    val options=listOf(tr("Ordem do servidor", "Server order"),tr("Nome · A a Z", "Name · A to Z"),tr("Nome · Z a A", "Name · Z to A"))
    fun <T> sorted(items:List<T>, name:(T)->String) = when(sort) {
        1 -> items.sortedBy { name(it).lowercase() }
        2 -> items.sortedByDescending { name(it).lowercase() }
        else -> items
    }
    val tracks=remember(screen.tracks,sort) { sorted(screen.tracks){it.title} }
    val cards=remember(screen.cards,sort) { sorted(screen.cards){it.title} }
    val lists=remember(screen.lists,sort) { sorted(screen.lists){it.name} }
    val count=tracks.size+cards.size+lists.size
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton({choosing=true}) { Text("↕  "+options[sort],fontWeight=FontWeight.Bold,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                DropdownMenu(choosing,{choosing=false}) {
                    options.forEachIndexed { i,label -> DropdownMenuItem({Text(label)},{
                        sort=i; choosing=false; prefs.edit().putInt("sort",i).apply()
                    }) }
                }
            }
            IconButton({model.refresh()},enabled=!screen.busy) { Icon(Icons.Default.Refresh,tr("Atualizar", "Refresh")) }
            IconButton({grid=!grid; prefs.edit().putBoolean("shelves",grid).apply()}) {
                if(grid) Icon(Icons.AutoMirrored.Filled.List,tr("Exibir lista", "List view"))
                else Icon(painterResource(R.drawable.ic_grid),tr("Exibir grade", "Grid view"))
            }
        }
        key(screen.kind,screen.query,screen.favorites,sort) {
            LazyVerticalGrid(if(grid) GridCells.Adaptive(102.dp) else GridCells.Fixed(1),
                Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=if(grid) 14.dp else 0.dp,vertical=6.dp),
                horizontalArrangement=Arrangement.spacedBy(12.dp), verticalArrangement=Arrangement.spacedBy(if(grid) 18.dp else 2.dp)) {
                items(tracks.size,key={"t:"+tracks[it].key}) { song(tracks,it,grid) }
                items(cards,key={"c:"+it.id}) { card ->
                    val type = if(card.artist) tr("Artista", "Artist") else listOf(card.releaseType.ifBlank { tr("Álbum", "Album") },card.subtitle).filter { it.isNotBlank() }.joinToString(" · ")
                    ShelfEntry(grid,card.title,type,!card.artist && saved[digest("album:"+card.id)]==true,{model.open(card)},album=card) {
                        Cover(card.image(320),it,card.artist)
                    }
                }
                items(lists,key={"p:"+it.flow+it.id}) { list ->
                    val type = (if(list.flow) "Flow" else "Playlist") + (list.size?.let { " · "+it+tr(" faixas", " tracks") } ?: "")
                    ShelfEntry(grid,list.name,type,saved[digest("list:"+list.id)]==true,{model.openList(list)},list=list) { mod ->
                        PlaylistImage(list, mod) {
                        val cached = model.listArt[list.id]
                        if (cached == null) LaunchedEffect(list) { model.preview(list) }
                        if (!cached.isNullOrEmpty()) DownloadArt(cached,Modifier.fillMaxSize())
                        else {
                            val tint = Color.hsv((list.name.hashCode() and 0x7fffffff)%360f,.58f,.75f)
                            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(tint,lerp(tint,Color.Black,.75f))),RoundedCornerShape(7.dp)),
                                contentAlignment=Alignment.Center) {
                                Icon(painterResource(if(list.flow) R.drawable.ic_discover else R.drawable.ic_queue),null,
                                    Modifier.fillMaxSize(.48f),tint=Color.White)
                            }
                        }
                    }
                }
                }
                item(span={GridItemSpan(maxLineSpan)}) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        when {
                            screen.busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            screen.error!=null -> {
                                Text(screen.error,color=MaterialTheme.colorScheme.error)
                                TextButton({if(screen.next!=null) model.more() else model.refresh()}) { Text(tr("Tentar de novo", "Try again")) }
                            }
                            screen.next!=null -> TextButton(model::more,Modifier.fillMaxWidth()) { Text(tr("Carregar mais", "Load more")) }
                            count==0 -> Text(when {
                                screen.query.isNotBlank() -> tr("Nenhum resultado na biblioteca.", "No library results.")
                                screen.favorites -> tr("Toque no coração de uma faixa para adicioná-la aqui.", "Tap the heart on a track to add it here.")
                                screen.kind=="lists" -> tr("Use o menu de uma faixa para criar uma playlist.", "Use a track menu to create a playlist.")
                                else -> tr("Nenhum item disponível.", "Nothing available.")
                            })
                        }
                        if(count==0 && screen.query.isNotBlank() && !screen.busy)
                            TextButton({model.select(Tab.SEARCH,screen.query)}) { Text(tr("Buscar no catálogo", "Search catalog")) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfEntry(grid:Boolean,title:String,sub:String,downloaded:Boolean,click:()->Unit,album:CardItem?=null,list:MusicList?=null,art:@Composable (Modifier)->Unit) {
    val label = @Composable {
        Text(title,fontWeight=FontWeight.SemiBold,maxLines=if(grid) 2 else 1,overflow=TextOverflow.Ellipsis,
            fontSize=if(grid) 14.sp else 17.sp,lineHeight=19.sp)
        Row(verticalAlignment=Alignment.CenterVertically) {
            if(downloaded) Icon(painterResource(R.drawable.ic_download),tr("Baixado", "Downloaded"),Modifier.size(17.dp),tint=MaterialTheme.colorScheme.primary)
            SmallText(sub)
        }
    }
    val mod=Modifier.fillMaxWidth().clickable(onClick=click)
    if(grid) Column(mod) {
        CollectionArt(Modifier.fillMaxWidth().aspectRatio(1f),album,list,click,art)
        Spacer(Modifier.height(7.dp))
        label()
    } else Row(mod.padding(horizontal=16.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
        CollectionArt(Modifier.size(62.dp),album,list,click,art)
        Column(Modifier.weight(1f).padding(start=13.dp)) { label() }
    }
}
