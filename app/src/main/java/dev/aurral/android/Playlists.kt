package dev.aurral.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@Composable
internal fun PlaylistRow(list: MusicList, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(painterResource(if (list.flow) R.drawable.ic_discover else R.drawable.ic_queue),
            null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            ItemTitle(list.name, buildList {
                add(if (list.flow) "Flow" else "Playlist")
                if (list.synced) add(tr("Sincronizada", "Synced"))
                list.size?.let { add(if (it == 1) tr("1 faixa", "1 track") else tr("$it faixas", "$it tracks")) }
            }.joinToString(" · "))
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
    }
}

@Composable
internal fun ListSummary(screen: Screen, enabled: Boolean, online: Boolean, play: (Boolean) -> Unit,
    refresh: () -> Unit, search: () -> Unit, menu: () -> Unit, edit: () -> Unit, download: @Composable () -> Unit) {
    val list = screen.mix ?: return
    val count = screen.tracks.size
    val total = maxOf(count + screen.unavailable, list.size ?: 0)
    val source = list.provider.removePrefix("plugin:").replaceFirstChar { it.uppercase() }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 24.dp)) {
        Box(Modifier.fillMaxWidth()) {
            PlaylistImage(list, Modifier.align(Alignment.Center).widthIn(max = 330.dp).fillMaxWidth(.78f).aspectRatio(1f)) {
                if (count > 0) DownloadArt(screen.tracks, Modifier.fillMaxSize())
                else Icon(painterResource(R.drawable.ic_queue), null, Modifier.size(56.dp))
            }
            if (online) IconButton(refresh, Modifier.align(Alignment.TopEnd)) {
                Icon(Icons.Default.Refresh, tr("Atualizar", "Refresh"), Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(list.name, style = headingStyle(29))
        Spacer(Modifier.height(6.dp))
        Text(buildList {
            add(list.ownerName.ifBlank { screen.session?.username.orEmpty() })
            val amount = if (total > count) "$count/$total" else "$count"
            add(if (total == 1) tr("1 faixa", "1 track") else tr("$amount faixas", "$amount tracks"))
            if (list.synced) add(if (source.isBlank()) tr("Sincronizada","Synced") else tr("Sincronizada com $source","Synced from $source"))
            if (list.flow) add("Flow")
            if (!list.history) add(tr("Histórico desativado","History off"))
        }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button({ play(false) }, enabled = enabled && count > 0,
                contentPadding = PaddingValues(horizontal = 15.dp), modifier = Modifier.height(44.dp)) {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(19.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (list.flow && count == 1) tr("Tocar 1 faixa","Play 1 track") else tr("Tocar","Play"))
            }
            IconButton({ play(true) }, enabled = enabled && count > 0) {
                Icon(painterResource(R.drawable.ic_shuffle), tr("Tocar em ordem aleatória","Shuffle play"), Modifier.size(19.dp))
            }
            download()
            IconButton(menu) { Icon(Icons.Default.MoreVert, tr("Opções da playlist","Playlist options"), Modifier.size(20.dp)) }
        }
        if (count == 0) Text(tr("Nenhuma faixa disponível para tocar.", "No playable tracks."), style = MaterialTheme.typography.bodySmall)

        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            IconButton(search, enabled = count > 0) {
                Icon(painterResource(R.drawable.ic_glass), tr("Pesquisar na playlist","Search playlist"), Modifier.size(19.dp))
            }
            if (online && !list.flow && list.browse.isEmpty()) IconButton(edit) {
                Icon(painterResource(R.drawable.ic_pencil), tr("Editar playlist","Edit playlist"), Modifier.size(18.dp))
            }
        }
    }
}

internal fun matchingJobs(rows:List<org.json.JSONObject>,track:Track):List<String> =
    rows.filter { row ->
        val id=row.optLong("libraryTrackId")
        if(id>0) id==track.id
        else musicKey(row.text("trackName"))==musicKey(track.title) &&
            musicKey(row.text("artistName"))==musicKey(track.artist) &&
            (row.text("albumName").isBlank() || musicKey(row.text("albumName"))==musicKey(track.album))
    }.map { it.getString("id") }.distinct()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistPicker(session:Session,track:Track,dismiss:()->Unit,done:()->Unit) = key(session,track.id) {
    val app=LocalContext.current.applicationContext as Aurral
    val model=LocalTrackOptions.current?.model
    val scope=rememberCoroutineScope()
    val committed=remember { mutableStateMapOf<String,Boolean>() }
    val jobs=remember { mutableStateMapOf<String,List<String>>() }
    val selected=remember { mutableStateMapOf<String,Boolean>() }
    var options by remember { mutableStateOf<List<MusicList>?>(null) }
    var error by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var alphabetical by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var favorite by remember { mutableStateOf(track) }
    var liked by remember { mutableStateOf(false) }
    var originalLike by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        loading=true
        error=""
        try {
            if(options==null) {
                if(track.favoriteKey==null) favorite=runCatching {
                    app.api.library(session,track.title).tracks.firstOrNull { it.id==track.id }
                }.getOrNull() ?: track
                originalLike=model?.favoriteChanges?.value?.get(favorite.favoriteKey) ?: favorite.favorite
                liked=originalLike
                options=app.api.lists(session).filter { !it.flow && !it.synced }
            }
            val limit=Semaphore(4)
            coroutineScope {
                options.orEmpty().filter { it.id !in jobs }.forEach { list ->
                    launch {
                        try {
                            val ids=limit.withPermit { matchingJobs(app.api.playlistJobs(session,list),track) }
                            jobs[list.id]=ids
                            selected[list.id]=ids.isNotEmpty()
                        } catch(e:CancellationException) { throw e }
                        catch(e:Exception) { error=message(e) }
                    }
                }
            }
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { error=message(e) }
        finally { loading=false }
    }

    fun cancel() {
        if(!sending) {
            if(changed) model?.playlistChanged()
            dismiss()
        }
    }
    fun save() {
        if(sending) return
        sending=true
        error=""
        scope.launch {
            suspend fun applyChange(block:suspend ()->Unit) {
                try {
                    check(app.session===session)
                    block()
                    changed=true
                } catch(e:CancellationException) { throw e }
                catch(e:Exception) { error=message(e) }
            }
            if(liked!=originalLike) applyChange {
                app.listening.favorite(session,favorite,liked)
                originalLike=liked
                favorite.favoriteKey?.let { model?.reflectFavorite(it,liked) }
            }
            if(creating && name.isNotBlank()) applyChange {
                app.api.addTrack(session,track,null,name)
                name=""
                creating=false
            }
            for(list in options.orEmpty()) {
                val ids=jobs[list.id] ?: continue
                val add=selected[list.id]==true
                if(list.id in committed || add==ids.isNotEmpty()) continue
                applyChange {
                    if(add) {
                        app.api.addTrack(session,track,list)
                        // A confirmed addition must not be posted twice on partial retry.
                        committed[list.id]=true
                    } else {
                        val url=session.url.resolve("api/playlists/static-playlists")!!.withId(list.id).withId("tracks")
                        for(id in ids) {
                            app.api.request(url.withId(id),session.token,routeIp=session.routeIp,verb="DELETE")
                            jobs[list.id]=jobs[list.id].orEmpty()-id
                            changed=true
                        }
                    }
                }
            }
            sending=false
            if(error.isEmpty()) done()
        }
    }
    ModalBottomSheet(onDismissRequest=::cancel,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.93f).padding(horizontal=16.dp).imePadding()) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                TextButton(::cancel,enabled=!sending) { Text(tr("Cancelar","Cancel")) }
                Spacer(Modifier.weight(1f))
                Button(::save,enabled=!loading && !sending && options!=null && (!creating || name.isNotBlank())) {
                    Text(tr("Pronto","Done"))
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(tr("Conteúdo salvo em","Saved in"),Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                TextButton({ creating=!creating },enabled=!sending) {
                    Text(if(creating) tr("Voltar","Back") else tr("Nova playlist","New playlist"))
                }
            }
            SmallText(track.title+" · "+track.artist)
            if(creating) {
                OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),enabled=!sending,
                    singleLine=true,label={ Text(tr("Nome da playlist","Playlist name")) })
            }
            if(loading || sending) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank()) Row(verticalAlignment=Alignment.CenterVertically) {
                Text(error,Modifier.weight(1f),color=MaterialTheme.colorScheme.error)
                if(!loading && !sending) TextButton({retry++}) { Text(tr("Atualizar","Refresh")) }
            }
            val lists=options.orEmpty().filter { it.id in jobs }.filter { musicKey(it.name).contains(musicKey(query)) }
                .let { if(alphabetical) it.sortedBy { list -> musicKey(list.name) } else it }
            LazyColumn(Modifier.weight(1f)) {
                if(favorite.favoriteKey!=null) item {
                    SelectionRow(tr("Músicas curtidas","Liked songs"),"",liked,!sending,{ liked=!liked }) {
                        Icon(Icons.Default.Favorite,null,Modifier.size(34.dp),tint=MaterialTheme.colorScheme.primary)
                    }
                }
                for(saved in listOf(true,false)) {
                    if(!saved) item {
                        Row(Modifier.padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                            OutlinedTextField(query,{ query=it },Modifier.weight(1f),singleLine=true,
                                placeholder={Text(tr("Encontrar playlist","Find playlist"),maxLines=1)})
                            FilterChip(alphabetical,{ alphabetical=!alphabetical },{Text("A–Z")},Modifier.padding(start=8.dp))
                        }
                    }
                    items(lists.filter { (it.id in committed || !jobs[it.id].isNullOrEmpty())==saved },key={it.id}) { list ->
                        val checked=selected[list.id]==true
                        val info=listOfNotNull(list.ownerName.takeIf { it.isNotBlank() },
                                list.size?.let { "$it "+tr("faixas","tracks") }).joinToString(" · ")
                        SelectionRow(list.name,info,checked,!sending && list.id in jobs && list.id !in committed,{selected[list.id]=!checked}) {
                            PlaylistImage(list,Modifier.size(50.dp)) { Icon(painterResource(R.drawable.ic_queue),null) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionRow(title:String,info:String,checked:Boolean,enabled:Boolean,click:()->Unit,image:@Composable ()->Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled=enabled,onClick=click).padding(vertical=8.dp),
        horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(50.dp),contentAlignment=Alignment.Center) { image() }
        Column(Modifier.weight(1f)) { ItemTitle(title,info) }
        Icon(if(checked) Icons.Default.CheckCircle else Icons.Default.AddCircle,
            if(checked) tr("Selecionada","Selected") else tr("Adicionar","Add"),Modifier.size(28.dp),
            tint=if(checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
