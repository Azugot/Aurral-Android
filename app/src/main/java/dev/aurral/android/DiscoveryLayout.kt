package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal suspend fun AurralApi.browseLists(session: Session, personal: Boolean): List<MusicList> {
    val suffix = if(personal) "/made-for-you" else "?scope=all"
    val data = request(session.url.resolve("api/discover/playlists$suffix")!!,session.token,routeIp=session.routeIp)
    val rows = if(personal) data.objects("discovery")+data.objects("mixes")
        else data.objects("forYou")+data.objects("categories").flatMap { it.objects("playlists") }
    return rows.mapNotNull {
        val provider=it.text("provider")
        val id=it.text("id")
        if(provider.isBlank() || id.isBlank()) return@mapNotNull null
        MusicList("$provider:$id",it.text("name"),false,it.optInt("trackCount"),false,true,
            ownerName=it.text("curator").ifBlank { "Aurral" },browse=provider,art=it.text("artworkUrl"))
    }.distinctBy { it.id }
}

internal val defaultRails = listOf("newest","made","editorial","released","artists","played","plays","random")

@Composable
internal fun CustomizeDiscover(layout: List<String>, save:(List<String>)->Unit, close:()->Unit) {
    val order=remember { (layout.map { it.removePrefix("-") }+defaultRails).distinct().toMutableStateList() }
    val hidden=remember { layout.filter { it.startsWith("-") }.map { it.drop(1) }.toMutableStateList() }
    Actions(close) {
        Text(tr("Personalizar Descobrir","Customize Discover"),Modifier.padding(18.dp),style=headingStyle(20))
        SmallText(tr("     Arraste para reordenar","     Drag to reorder"))
        order.forEach { id -> key(id) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("⠿",Modifier.pointerInput(id) {
                    var delta=0f
                    detectDragGestures(onDragStart={delta=0f}) { change, offset ->
                        change.consume()
                        delta+=offset.y
                        val i=order.indexOf(id)
                        val step=56.dp.toPx()
                        if(kotlin.math.abs(delta)>step*.6f) {
                            val dir=if(delta>0) 1 else -1
                            if(i+dir in order.indices) { order.add(i+dir,order.removeAt(i)); delta-=step*dir }
                        }
                    }
                }.padding(14.dp))
                Text(when(id) {
                    "made" -> tr("Feito para você","Made for you")
                    "editorial" -> "Playlists"
                    "artists" -> tr("Artistas para descobrir","Artists to discover")
                    else -> Shelf(id, emptyList()).title
                },Modifier.weight(1f))
                Switch(id !in hidden,{ if(it) hidden.remove(id) else hidden.add(id) })
            }
        } }
        Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.SpaceBetween) {
            TextButton({order.clear(); order.addAll(defaultRails); hidden.clear()}) { Text(tr("Restaurar","Reset")) }
            TextButton(close) { Text(tr("Cancelar","Cancel")) }
            Button({save(order.map { if(it in hidden) "-$it" else it })},enabled=hidden.size<order.size) { Text(tr("Salvar","Save layout")) }
        }
    }
}

@Composable
private fun MixTile(list:MusicList,model:LibraryModel,modifier:Modifier) {
    Column(modifier.clickable { model.openList(list) }) {
        CollectionArt(Modifier.fillMaxWidth().aspectRatio(1f),list=list,open={model.openList(list)}) {
            PlaylistImage(list,it) { Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_queue),null) }
        }
        Spacer(Modifier.height(7.dp))
        ItemTitle(list.name,"${list.size} "+tr("faixas","tracks"))
    }
}

internal fun LazyListScope.mixes(title:String,lists:List<MusicList>,model:LibraryModel,grid:Boolean,all:()->Unit) {
    if(lists.isEmpty()) return
    item {
        Row(Modifier.padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(title,Modifier.weight(1f),style=headingStyle(20))
            if(!grid) TextButton(all) { Text(tr("Ver tudo","Show all")) }
        }
    }
    if (!grid) item {
        LazyRow(contentPadding=PaddingValues(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            items(lists,key={it.id}) { MixTile(it,model,Modifier.width(144.dp)) }
        }
    } else items(lists.chunked(2)) { pair ->
        Row(Modifier.padding(horizontal=16.dp,vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(15.dp)) {
            pair.forEach { MixTile(it,model,Modifier.weight(1f)) }
            if(pair.size==1) Spacer(Modifier.weight(1f))
        }
    }
}
