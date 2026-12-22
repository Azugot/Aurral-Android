@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package dev.aurral.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.Player
import coil.compose.AsyncImage
import kotlinx.coroutines.*
import org.json.JSONObject

private val cyan=Color(0xff46e2ee)
private val rounded=RoundedCornerShape(14.dp)
private enum class PageJam { Player, Songs, Queue }

@Composable
internal fun LocalJamPanel(app:Aurral,session:Session,player:Player?,dismiss:()->Unit) {
    val jam=remember(session) { LanSession(app,session) }
    var page by remember { mutableStateOf(PageJam.Player) }
    var settings by remember { mutableStateOf(false) }
    var mini by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    DisposableEffect(jam) {
        jam.discovery.browse()
        onDispose { jam.close() }
    }
    DisposableEffect(player, jam.active) {
        val guard = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady && jam.active) player?.pause()
            }
        }
        if (jam.active) {
            player?.addListener(guard)
            player?.pause()
        }
        onDispose { player?.removeListener(guard) }
    }
    LaunchedEffect(jam, jam.active) {
        if (jam.active) app.downloaded.collect { jam.refreshCatalog() }
    }
    if (jam.ended) {
        LaunchedEffect(Unit) {
            settings = false
            confirm = false
            if (jam.status.isBlank()) dismiss()
        }
    }
    if(mini && jam.active) {
        Surface(onClick={ mini=false },color=Color(0xff123342),contentColor=Color.White) {
            Row(Modifier.fillMaxWidth().padding(10.dp),verticalAlignment=Alignment.CenterVertically) {
                JamImage(jam.cover)
                Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                    Label(jam.queue.firstOrNull()?.title ?: jam.roomName)
                    Text("Lounge · "+jam.roomName,color=cyan,maxLines=1)
                }
                if(jam.hosting) IconButton(jam::toggle) { PlaybackIcon(jam.playing,Modifier.size(24.dp)) }
                IconButton({ page=PageJam.Queue; mini=false }) { Icon(painterResource(R.drawable.ic_queue),tr("Fila","Queue")) }
            }
        }
        return
    }
    val back:()->Unit={
        when {
            !jam.active -> dismiss()
            page!=PageJam.Player -> page=PageJam.Player
            else -> mini=true
        }
    }
    Dialog(back,DialogProperties(usePlatformDefaultWidth=false)) {
        MaterialTheme(colorScheme=darkColorScheme(primary=cyan,onPrimary=Color.Black)) {
            val shade by produceState(Color(0xff17384f),jam.cover) {
                val file=jam.cover ?: return@produceState
                value=withContext(Dispatchers.IO) {
                    val bmp=android.graphics.BitmapFactory.decodeFile(file.path,android.graphics.BitmapFactory.Options().apply { inSampleSize=16 })
                    if(bmp==null) Color.DarkGray else {
                        val tiny=android.graphics.Bitmap.createScaledBitmap(bmp,1,1,true)
                        Color(tiny.getPixel(0,0)).also { tiny.recycle(); bmp.recycle() }
                    }
                }
            }
            val gradient=Brush.verticalGradient(listOf(shade,Color(0xff10131d),Color(0xff07080a)))
            Surface(Modifier.fillMaxSize(),color=Color.Black,contentColor=Color.White) {
                Column(Modifier.background(gradient).safeDrawingPadding().padding(horizontal=18.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        IconButton(back) { Icon(Icons.Default.KeyboardArrowDown,tr("Voltar","Back")) }
                        Text(when(page) {
                            PageJam.Player -> if(jam.active) jam.roomName else tr("Lounge local","Local Lounge")
                            PageJam.Songs -> tr("Adicionar ao Lounge","Add to Lounge")
                            PageJam.Queue -> tr("Fila do Lounge","Lounge queue")
                        },Modifier.weight(1f).basicMarquee(),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                        if(jam.active) IconButton({ settings=true }) { Icon(Icons.Default.MoreVert,tr("Sala","Room")) }
                    }
                    if(jam.status.isNotBlank()) Text(jam.status)
                    if(jam.ended) TextButton(dismiss) { Text(tr("Fechar","Close")) }
                    if(jam.problem.isNotBlank()) Text(jam.problem,color=MaterialTheme.colorScheme.error)
                    if(jam.connecting || jam.sharing || jam.requesting) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if(!jam.active && !jam.connecting && !jam.ended) Rooms(jam,{ settings=true }) { jam.start(it,player) }
                    if(jam.active) when(page) {
                        PageJam.Songs -> SongPicker(jam,back)
                        PageJam.Player -> JamPlayer(jam,{ settings=true }) { page=it }
                        PageJam.Queue -> JamQueue(jam) { page=PageJam.Songs }
                    }
                }
            }
            if(settings && !jam.ended) ModalBottomSheet(onDismissRequest={ settings=false }) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(if(jam.active) jam.roomName else tr("Criar sala","Create room"),style=MaterialTheme.typography.headlineSmall)
                    if(!jam.active) OutlinedTextField(jam.roomName,{ jam.roomName=it.take(40) },Modifier.fillMaxWidth(),
                        label={ Text(tr("Nome da sala","Room name")) },singleLine=true)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("Compartilhar biblioteca offline","Share offline library"))
                            Text(tr("Participantes podem ver e enfileirar suas músicas nesta sala.",
                                "Room members can browse and queue your songs."), style=MaterialTheme.typography.bodySmall)
                        }
                        Switch(jam.publishing, jam::publish)
                    }
                    if(jam.hosting) {
                        Text(tr("Onde tocar?","Where to play?"),fontWeight=FontWeight.Bold)
                        listOf(tr("Todos os aparelhos","All devices"),tr("Só neste aparelho","This device only")).forEachIndexed { i,t ->
                            Row(Modifier.fillMaxWidth().clickable { jam.everyone=i==0 },verticalAlignment=Alignment.CenterVertically) {
                                RadioButton(jam.everyone==(i==0),{ jam.everyone=i==0 }); Text(t)
                            }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(tr("Convidados podem adicionar músicas","Guests can add tracks"),Modifier.weight(1f))
                            Switch(jam.additions,{ jam.additions=it })
                        }
                    }
                    if(!jam.active) {
                        Text(tr("Na rede, todos podem ver a música e a capa e entrar na sala.","Anyone on this network can see the song and artwork and join."))
                        Button({ settings=false; jam.start(null,player) },Modifier.fillMaxWidth(),enabled=jam.roomName.isNotBlank()) {
                            Text(tr("Iniciar Lounge","Start Lounge"))
                        }
                    } else {
                        jam.members.entries.forEachIndexed { i,(id,m) ->
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text(m.name,Modifier.weight(1f))
                                if(i==0) Text(tr("Anfitrião","Host"))
                                else if(jam.hosting) TextButton({ jam.remove(id,true) }) { Text(tr("Expulsar","Remove")) }
                            }
                        }
                        TextButton({ settings=false; confirm=true }) { Text(if(jam.hosting) tr("Encerrar Lounge","End Lounge") else tr("Sair do Lounge","Leave Lounge"),color=MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if(confirm && !jam.ended) AlertDialog(onDismissRequest={ confirm=false },title={ Text(if(jam.hosting) tr("Encerrar o Lounge?","End Lounge?") else tr("Sair do Lounge?","Leave Lounge?")) },
                confirmButton={ TextButton({ confirm=false; jam.leave() }) { Text(tr("Sim","Yes")) } },
                dismissButton={ TextButton({ confirm=false }) { Text(tr("Cancelar","Cancel")) } })
        }
    }
}

@Composable private fun Rooms(jam:LanSession,create:()->Unit,join:(LanRoom)->Unit) {
    val rooms by jam.discovery.rooms.collectAsState()
    val error by jam.discovery.error.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(refreshing) { if(refreshing) { jam.discovery.refresh(); delay(1200); refreshing=false } }
    Button(create,Modifier.fillMaxWidth().height(52.dp)) { Icon(Icons.Default.Add,null); Text(tr("Criar sala","Create room")) }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(tr("Salas próximas","Nearby rooms"),Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
        IconButton({refreshing=true}) { Icon(Icons.Default.Refresh,tr("Atualizar","Refresh")) }
    }
    if (rooms.size > 3 || query.isNotEmpty()) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(bottom=12.dp),
            placeholder = { Text(tr("Buscar sala","Search rooms")) }, singleLine = true)
    }
    val matches = rooms.filter { it.name.contains(query.trim(), true) }
    PullToRefreshBox(refreshing,{refreshing=true}) {
        LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            if(error.isNotEmpty()) item { Text(error) }
            if(rooms.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top=80.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    val pulse by rememberInfiniteTransition(label="scan").animateFloat(.55f,1f,infiniteRepeatable(tween(1200),RepeatMode.Reverse),label="wave")
                    Icon(painterResource(R.drawable.ic_radio),null,Modifier.size(104.dp).graphicsLayer { alpha=pulse; scaleX=pulse; scaleY=pulse },tint=cyan)
                    Text(tr("Procurando salas…","Searching for rooms…"),style=MaterialTheme.typography.titleLarge)
                    Text(tr("Use o mesmo Wi-Fi ou hotspot do anfitrião. O Lounge funciona sem internet.","Join the host’s Wi-Fi or hotspot. No internet required."),Modifier.padding(20.dp))
                }
            }
            if (rooms.isNotEmpty() && matches.isEmpty()) item {
                Text(tr("Nenhuma sala encontrada","No matching rooms"))
            }
            items(matches,key={ it.endpoint.id+it.name }) { room ->
                val info by produceState<JSONObject?>(null,room) {
                    while(isActive) { value=runCatching { jam.preview(room) }.getOrNull(); delay(6000) }
                }
                Card(onClick={join(room)},colors=CardDefaults.cardColors(containerColor=Color.White.copy(.09f),contentColor=Color.White)) {
                    Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                        JamImage(remember(info) { runCatching { info?.thumbnailBytes() }.getOrNull() })
                        Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                            Label(room.name)
                            info?.let {
                                Text(it.optString("title").ifBlank { tr("Fila vazia","Empty queue") },maxLines=2)
                                Text("● "+it.optInt("count")+" · "+if(it.optBoolean("everyone")) tr("Todos","All devices") else tr("Só anfitrião","Host only"),color=cyan)
                            }
                        }
                        Text(tr("Entrar","Join"),color=cyan)
                    }
                }
            }
        }
    }
}

@Composable private fun Label(text:String) = Text(text,Modifier.basicMarquee(),fontWeight=FontWeight.Bold,maxLines=1)

@Composable private fun JamImage(model:Any?,modifier:Modifier=Modifier.size(54.dp)) {
    Box(modifier.clip(rounded).background(Color.White.copy(.08f)),contentAlignment=Alignment.Center) {
        if(model==null) Icon(painterResource(R.drawable.ic_notes),null,Modifier.size(32.dp))
        else AsyncImage(model,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
    }
}

@Composable private fun ColumnScope.JamPlayer(jam:LanSession,settings:()->Unit,open:(PageJam)->Unit) {
    val song=jam.queue.firstOrNull()
    var flipped by remember(song?.key) { mutableStateOf(false) }
    val angle by animateFloatAsState(if(flipped) 180f else 0f,label="lyrics")
    TextButton(settings,Modifier.align(Alignment.CenterHorizontally)) {
        Icon(Icons.Default.Person,null)
        Text(" "+jam.members.size+tr(" participantes"," participants"))
    }
    Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
        val swipe=if(!flipped && jam.hosting) Modifier.skipSwipe(jam::back,jam::skip) else Modifier
        Box(Modifier.aspectRatio(1f).then(swipe).graphicsLayer {
            rotationY=if(angle>90) angle-180 else angle
            cameraDistance=12*density
        }.clip(rounded).clickable { flipped=!flipped }) {
            if(angle<=90) JamImage(jam.cover,Modifier.fillMaxSize())
            else Box(Modifier.fillMaxSize().background(Color.Black.copy(.55f)).border(1.dp,Color.White.copy(.25f),rounded)) {
                LiveLyrics(jam.lyrics,jam.lyrics.lineAt(jam.position),false,jam.hosting,{ flipped=false },jam::seek)
                IconButton({flipped=false},Modifier.align(Alignment.TopEnd)) { Icon(Icons.Default.Close,tr("Capa","Cover")) }
            }
        }
    }
    val line=jam.lyrics.getOrNull(jam.lyrics.lineAt(jam.position))?.value.orEmpty()
    Box(Modifier.fillMaxWidth().height(42.dp).clickable { flipped=!flipped },contentAlignment=Alignment.Center) {
        Text(if(flipped) "" else line,maxLines=2)
    }
    Text(song?.title?.substringBefore(" · ") ?: tr("Fila vazia","Empty queue"),Modifier.basicMarquee(),style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
    Text(song?.title?.substringAfter(" · ","").orEmpty(),Modifier.basicMarquee(),color=Color.LightGray)
    Text(if(jam.everyone) tr("Áudio sincronizado","Synced audio") else tr("Somente no anfitrião","Host only"),color=cyan)
    JamControls(jam)
    Row(verticalAlignment=Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_volume),tr("Volume local","Local volume"))
        Slider(jam.volume,jam::setLevel)
    }
    Row(Modifier.padding(bottom=8.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        OutlinedButton({open(PageJam.Songs)},Modifier.weight(1f),enabled=jam.hosting || jam.additions) {
            Text(tr("+ Adicionar músicas","+ Add songs"))
        }
        OutlinedButton({open(PageJam.Queue)}) {
            Icon(painterResource(R.drawable.ic_queue),null,Modifier.size(20.dp))
            Text(tr(" Fila"," Queue"))
        }
    }
}

@Composable private fun JamControls(jam:LanSession) {
    if(jam.buffering) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=20.dp))
    else Slider(jam.position.toFloat().coerceIn(0f,jam.duration.toFloat()),{ jam.seek(it.toLong()) },
        valueRange=0f..jam.duration.coerceAtLeast(1).toFloat(),enabled=jam.hosting && jam.duration>0)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        Text(timeLabel(jam.position)); Text(timeLabel(jam.duration))
    }
    if(jam.hosting) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
        IconButton(jam::back) { Icon(painterResource(R.drawable.ic_previous),tr("Anterior","Previous")) }
        FilledIconButton(jam::toggle,Modifier.size(62.dp),enabled=jam.queue.isNotEmpty() && !jam.buffering) {
            PlaybackIcon(jam.playing,Modifier.size(28.dp))
        }
        IconButton(jam::skip) { Icon(painterResource(R.drawable.ic_next),tr("Próxima","Next")) }
    }
}

@Composable private fun ColumnScope.JamQueue(jam:LanSession,add:()->Unit) {
    val upcoming=jam.queue.drop(1)
    if (jam.unavailable.isNotEmpty()) {
        TextButton(add) {
            Text(tr("Indisponíveis · buscar outras cópias","Unavailable · find other copies") +
                " (" + jam.unavailable.size + ")")
        }
    }
    Text(tr("Tocando agora","Now playing"),style=MaterialTheme.typography.titleMedium)
    Row(Modifier.padding(vertical=14.dp),verticalAlignment=Alignment.CenterVertically) {
        JamImage(jam.cover)
        Spacer(Modifier.width(12.dp))
        Label(jam.queue.firstOrNull()?.title ?: tr("Fila vazia","Empty queue"))
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(tr("A seguir","Up next"),Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
        if(jam.hosting || jam.additions) TextButton(add) { Text(tr("+ Adicionar","+ Add")) }
    }
    DragRows(upcoming.map { it.key },jam.hosting,{ a,b -> jam.edit(a+1,b+1) },Modifier.weight(1f)) { index ->
        val song=upcoming[index]
        val art by produceState<ByteArray?>(null,song.key) { value=runCatching { jam.thumbnail(song) }.getOrNull() }
        Row(Modifier.padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
            JamImage(art)
            Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                Label(song.title.substringBefore(" · "))
                Text(song.title.substringAfter(" · ",""),maxLines=1,overflow=TextOverflow.Ellipsis,color=Color.LightGray)
                Text(tr("Por ","By ")+(if(song.owner==jam.mine) tr("você","you") else jam.members[song.owner]?.name.orEmpty()),color=cyan,maxLines=1)
            }
            if(jam.hosting) {
                var menu by remember(song.key) { mutableStateOf(false) }
                Box {
                    IconButton({menu=true}) { Icon(Icons.Default.MoreVert,tr("Opções","Options"),Modifier.size(19.dp)) }
                    DropdownMenu(menu,{menu=false}) {
                        DropdownMenuItem({Text(tr("Tocar a seguir","Play next"))},{menu=false; jam.edit(index+1,1)})
                        DropdownMenuItem({Text(tr("Remover","Remove"))},{menu=false; jam.edit(index+1,null)})
                    }
                }
                Text("☰",color=Color.LightGray)
            }
        }
    }
    JamControls(jam)
}

@Composable private fun ColumnScope.SongPicker(jam:LanSession,back:()->Unit) {
    if (!jam.hosting && !jam.additions) {
        Text(tr("O anfitrião desativou as adições à fila.", "The host disabled queue additions."))
        TextButton(back) { Text(tr("Voltar","Back")) }
        return
    }
    val catalogs = remember(jam) { mutableStateMapOf<String, LoungeCatalog>() }
    val peers = (jam.members.keys + jam.mine).toList()
    LaunchedEffect(peers) {
        catalogs.keys.toList().filterNot { it in peers }.forEach { catalogs.remove(it) }
        for (id in peers.filterNot { it == jam.mine }) launch {
            while (isActive) {
                val peer = jam.members[id] ?: break
                try {
                    val updated = jam.catalog(peer, catalogs[id])
                    if (updated == null) catalogs.remove(id) else catalogs[id] = updated
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { catalogs.remove(id) }
                delay(6000)
            }
        }
    }
    jam.localCatalog.let { local ->
        LaunchedEffect(local) { if (local != null) catalogs[jam.mine] = local }
    }
    var query by remember { mutableStateOf("") }
    var tab by remember { mutableIntStateOf(0) }
    var owner by remember { mutableStateOf<String?>(null) }
    var group by remember { mutableStateOf<LoungeGroup?>(null) }
    val selected = remember { mutableStateListOf<LoungeTrack>() }
    val available = catalogs.toMap().filterKeys { it in peers }
    LaunchedEffect(available) {
        if (owner !in available.keys) owner = null
        if (group?.let { it !in available[it.owner]?.groups.orEmpty() } == true) group = null
        selected.removeAll { available[it.owner]?.byToken?.containsKey(it.token) != true }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { jam.share(uri); back() }
    }
    fun name(id: String): String {
        if (id == jam.mine) return tr("Você","You")
        val label = jam.members[id]?.name.orEmpty()
        return if (jam.members.values.count { it.name == label } > 1) "$label · ${peers.indexOf(id) + 1}" else label
    }
    val visible = peers.filter { owner == null || owner == it }.mapNotNull { available[it] }
    val search = remember(query) { MusicQuery(query) }
    val songs = remember(available, owner, group, query, tab, jam.unavailable) {
        if (tab > 0 && group == null) emptyList()
        else {
            val matches = (group?.songs ?: visible.flatMap { it.songs }).filter { search.matches(it.track) }
            if (group != null || jam.unavailable.isEmpty()) matches
            else matches.sortedByDescending { song -> jam.unavailable.any(song::matches) }
        }
    }
    val queued = remember(jam.queue) { jam.queue.groupBy { musicKey(it.title) } }
    val missing = remember(jam.unavailable) { jam.unavailable.groupBy { musicKey(it.title) } }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(tr("Compartilhar minha biblioteca","Share my library"), Modifier.weight(1f))
        Switch(jam.publishing, jam::publish)
    }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
        placeholder = { Text(tr("Buscar no Lounge","Search Lounge")) }, singleLine = true)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf(tr("Músicas","Songs"),tr("Álbuns","Albums"),"Playlists").forEachIndexed { i,label ->
            FilterChip(tab==i,{tab=i;group=null},{Text(label)})
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(owner == null, { owner = null; group = null }, { Text(tr("Todos","Everyone")) })
        peers.filter { it in available }.forEach { id ->
            FilterChip(owner == id, { owner = id; group = null }, { Text(name(id)) })
        }
    }
    group?.let { TextButton({group=null}) { Text("‹ "+it.title, maxLines=1) } }
    if (jam.localCatalog == null) LinearProgressIndicator()
    LazyColumn(Modifier.weight(1f)) {
        if (tab > 0 && group == null) {
            val groups = visible.flatMap { it.groups }.filter { g ->
                g.playlist == (tab == 2) && (search.matches(g.title,"") || g.songs.any { search.matches(it.track) })
            }
            if (groups.isEmpty()) item { Text(tr("Nenhum resultado","No results")) }
            items(groups) { g ->
                Row(Modifier.fillMaxWidth().clickable {group=g;query=""}.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    if (g.owner == jam.mine) DownloadArt(g.songs.map { it.track }, Modifier.size(48.dp))
                    else JamImage(null, Modifier.size(48.dp))
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        Label(g.title)
                        Text(name(g.owner)+" · "+g.songs.size, color=cyan)
                    }
                }
            }
        } else {
            if (jam.unavailable.isNotEmpty()) item {
                Text(jam.unavailable.joinToString("\n") { it.title }, maxLines=3, overflow=TextOverflow.Ellipsis, color=Color.LightGray)
            }
            if (songs.isEmpty()) item { Text(tr("Nenhuma faixa encontrada","No songs found")) }
            items(songs) { song ->
                val checked = song in selected
                val exists = queued[song.match].orEmpty().any(song::matches)
                val replacement = missing[song.match].orEmpty().any(song::matches)
                Row(Modifier.fillMaxWidth().clickable(enabled=checked || (!exists && selected.size+jam.queue.size<32)) {
                    if (checked) selected.remove(song) else selected.add(song)
                }.padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    if (song.owner == jam.mine) Cover(song.track.cover,Modifier.size(48.dp).clip(rounded))
                    else JamImage(null, Modifier.size(48.dp))
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(song.track.title, Modifier.weight(1f,fill=false),maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text(name(song.owner), Modifier.padding(start=6.dp).widthIn(max=88.dp),
                                style=MaterialTheme.typography.labelSmall,color=cyan,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                        Text(song.track.artist,maxLines=1,color=Color.LightGray)
                        if (replacement) Text(tr("Cópia alternativa","Alternate copy"), color=cyan)
                    }
                    if(exists) Text(tr("Na fila","Queued"),color=cyan)
                    else Icon(if(checked) Icons.Default.Check else Icons.Default.Add,null,tint=if(checked) cyan else Color.LightGray)
                }
            }
        }
    }
    TextButton({picker.launch(arrayOf("audio/*"))},enabled=!jam.requesting && !jam.sharing && jam.queue.size<32) { Text(tr("Escolher arquivo do aparelho","Choose device file")) }
    Button({jam.addSongs(selected.toList()); back()},Modifier.fillMaxWidth(),enabled=!jam.requesting && !jam.sharing && selected.isNotEmpty() && selected.size+jam.queue.size<=32) {
        Text(tr("Compartilhar e adicionar ","Share and add ")+selected.size+tr(" à fila"," to queue"))
    }
}
