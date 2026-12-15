package dev.aurral.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.launch

@Composable
fun Library(screen: Screen, model: LibraryModel, player: Player?, theme: () -> Unit = {}) {
    val session = screen.session ?: return
    val saved by model.saved.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("appearance",0) }
    var style by remember { mutableStateOf(PlayerStyle.entries.find { it.name == prefs.getString("style",null) } ?: PlayerStyle.BLACK) }
    var personalize by rememberSaveable { mutableStateOf(false) }
    val tints = remember { Tints(prefs) }
    var storageOpen by remember { mutableStateOf(false) }
    val kbps by model.quality.collectAsStateWithLifecycle()
    val compact by model.compact.collectAsStateWithLifecycle()
    val batch by model.progress.collectAsStateWithLifecycle()
    val disconnected by model.disconnected.collectAsStateWithLifecycle()
    val pending by model.pending.collectAsStateWithLifecycle()
    val requested by model.requested.collectAsStateWithLifecycle()
    val notices = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val states = rememberSaveableStateHolder()
    var confirm by remember { mutableStateOf<Release?>(null) }
    val root = screen.parent == null && screen.mix == null
    var discoverMode by rememberSaveable { mutableIntStateOf(0) }
    val discovering = root && screen.tab == Tab.DISCOVER
    var removeCopy by remember { mutableStateOf<Track?>(null) }
    var receive by rememberSaveable(session.username,session.url.toString()) { mutableStateOf(false) }
    val route = remember(session) { RemoteRoute() }
    var remote by rememberSaveable { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<Track?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var accountOpen by remember { mutableStateOf(false) }
    var current by remember(player) { mutableStateOf(player?.currentMediaItem?.mediaId) }
    var localArt by remember(player) { mutableStateOf(player?.currentMediaItem?.song()?.cover.orEmpty()) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                current = player.currentMediaItem?.mediaId
                localArt = player.currentMediaItem?.song()?.cover.orEmpty()
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    LaunchedEffect(model) { model.messages.collect { notices.showSnackbar(it) } }
    BackHandler(!root) { model.up() }
    val offline = screen.kind == "offline"
    val browsing = screen.tab == Tab.LIBRARY && root && !offline
    var searchingDownloads by rememberSaveable(offline,screen.group) { mutableStateOf(false) }
    val collection = screen.groups.getOrNull(screen.group)
    fun leaveDownloads() { if (screen.group >= 0) model.chooseGroup(-1) else model.filter("tracks",false) }
    BackHandler(offline) { leaveDownloads() }
    var randomPlay = false
    val playTracks: (List<Track>,Int) -> Unit = { tracks,index ->
        focus.clearFocus()
        if (route.selected) route.queue(session,tracks,index,"play_queue",randomPlay)
        else player?.run {
            shuffleModeEnabled = randomPlay
            setMediaItems(tracks.map { it.media(session.url) }, index, 0L)
            prepare()
            play()
        }
    }
    val play: (Int) -> Unit = { playTracks(screen.tracks,it) }
    val enqueue: (Track,Boolean) -> Unit = { track,next ->
        if (route.selected) route.queue(session,listOf(track),0,if (next) "queue_next" else "add_to_queue")
        else player?.run {
            val position = if (next) (currentMediaItemIndex + 1).coerceIn(0, mediaItemCount)
                else manualQueueEnd()
            addMediaItem(position, track.media(session.url))
            if (playbackState == Player.STATE_IDLE) prepare()
            scope.launch { notices.showSnackbar(if (next) tr("Toca a seguir", "Playing next") else tr("Adicionada à fila", "Added to queue")) }
        }
    }
    val downloads by (context.applicationContext as Aurral).downloaded.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalStyle provides style,LocalDownloads provides downloads.keys) {
    ArtworkProvider(session) {
    ThemedApp(tints,if (route.selected) route.cover else localArt) {
        Column(Modifier.widthIn(max = 820.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (browsing) IconButton({accountOpen=true}) {
                    Box(Modifier.size(34.dp).background(MaterialTheme.colorScheme.primary,androidx.compose.foundation.shape.CircleShape),
                        contentAlignment=Alignment.Center) {
                        Text(session.username.take(1).uppercase(),color=MaterialTheme.colorScheme.onPrimary,
                            fontWeight=FontWeight.Bold,modifier=Modifier.semantics { contentDescription=tr("Conta", "Account") })
                    }
                }
                if (offline) IconButton(::leaveDownloads) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack,tr("Voltar", "Back"))
                } else if (!root) IconButton(model::up) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Voltar", "Back")) }
                if (discovering) {
                    Row(Modifier.weight(1f).clickable { model.select(Tab.SEARCH) }.height(48.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Search, null, Modifier.size(21.dp))
                        Text(tr("Pesquisar", "Search"), Modifier.padding(start = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Text(if (offline) collection?.title ?: "Downloads" else if(browsing) tr("Sua biblioteca", "Your library") else screen.parent?.title ?: screen.mix?.name ?: screen.tab.title, Modifier.weight(1f),
                        fontSize = if (root && collection == null) 24.sp else 16.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!disconnected) IconButton({ remote = true; route.openPicker?.invoke() }) {
                    Icon(painterResource(R.drawable.ic_devices), tr("Controle remoto", "Remote control"),
                        tint = if (route.selected) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                }
                if (offline || browsing) IconButton({
                    if (searchingDownloads || screen.query.isNotEmpty()) {
                        focus.clearFocus()
                        model.search("")
                        searchingDownloads = false
                    } else searchingDownloads = true
                }) {
                    if (searchingDownloads || screen.query.isNotEmpty()) Icon(Icons.Default.Close,tr("Fechar pesquisa", "Close search"))
                    else Icon(Icons.Default.Search,if (offline) tr("Pesquisar downloads", "Search downloads") else tr("Pesquisar biblioteca", "Search library"))
                } else {
                    IconButton({ if (screen.tab == Tab.ACTIVITY) reload++ else model.refresh() }, enabled = !screen.busy) { Icon(Icons.Default.Refresh, tr("Atualizar", "Refresh")) }
                }
                if (root && screen.kind == "lists" && !disconnected) IconButton({ editing = true }) {
                    Icon(Icons.Default.Add, tr("Nova playlist", "New playlist"))
                }
                if (root && !browsing) IconButton({ accountOpen = true }) { Icon(Icons.Default.Person, tr("Conta", "Account")) }
            }
            if (discovering) {
                SectionTabs(listOf(tr("Para você", "For you"), tr("Artistas", "Artists"), tr("Recentes", "Recent"), tr("Mais ouvidos", "Most played")), discoverMode) { discoverMode = it }
            }
            if (root && screen.tab != Tab.DISCOVER && screen.tab != Tab.ACTIVITY && (!(offline || browsing) || searchingDownloads || screen.query.isNotEmpty())) {
                OutlinedTextField(screen.query, model::search,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(20.dp), singleLine = true,
                    placeholder = { Text(when {
                        screen.tab == Tab.SEARCH -> tr("Artista, álbum ou faixa", "Artist, album or track")
                        offline -> tr("Pesquisar downloads", "Search downloads")
                        screen.kind == "lists" -> tr("Filtrar playlists e Flows", "Filter playlists and Flows")
                        else -> tr("Filtrar biblioteca", "Filter library")
                    }) },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    trailingIcon = {
                        if (screen.query.isNotEmpty()) IconButton({ model.search("") }) { Icon(Icons.Default.Close, "Limpar") }
                    })
            }
            if (browsing) Filters(screen,model)
            if (disconnected) {
                LaunchedEffect(Unit) { remote = false }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Offline · conteúdo salvo", "Offline · saved content"), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    TextButton(model::reconnect) { Text(tr("Reconectar", "Reconnect")) }
                }
            }
            if (batch.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(batch, Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(model::cancelBatch) { Text(tr("Cancelar", "Cancel")) }
            }
            val entrance = remember(screen.tab,screen.kind,screen.parent,screen.mix,screen.group,discoverMode) {
                androidx.compose.animation.core.Animatable(0f)
            }
            LaunchedEffect(entrance) { entrance.animateTo(1f,androidx.compose.animation.core.tween(210)) }
            Box(Modifier.fillMaxWidth().weight(1f).graphicsLayer {
                alpha = .42f + .58f * entrance.value
                translationY = 10.dp.toPx() * (1f - entrance.value)
            }) {
                if ((discovering || screen.parent != null || screen.mix!=null) && !tints.oled) {
                    val top = if (tints.sync || tints.base!=0) MaterialTheme.colorScheme.secondaryContainer else if (MaterialTheme.colorScheme.isDark) { if (discovering) Color(0xFF471F20) else Color(0xFF46381D) } else if (discovering) Color(0xFFFFC3D1) else Color(0xFFF4D3C6)
                    Spacer(Modifier.fillMaxWidth().height(310.dp).background(
                        Brush.verticalGradient(listOf(top, MaterialTheme.colorScheme.surface))))
                }
                if (screen.tab == Tab.ACTIVITY) ActivityPanel(session, player.takeUnless { route.selected }, reload, model, notices)
                else if (browsing) states.SaveableStateProvider("collection") {
                    LibraryBrowser(screen,model,saved) { songs,index,grid ->
                        val track = songs[index]
                        SongRow(track,player!=null,current==track.key,pending.contains(track.favoriteKey),
                            {playTracks(songs,index)},{model.favorite(track)},{chosen=track},false,"save:"+track.key in pending,
                            {model.offline(track,false)},grid) {enqueue(track,it)}
                    }
                }
                else if (offline && screen.group < 0) states.SaveableStateProvider("downloads") {
                    Downloads(screen,{ focus.clearFocus(); model.chooseGroup(it) },playTracks,{ removeCopy = it },enqueue,{ chosen = it })
                }
                else {
                    val slot = screen.mix?.let { "mix" } ?: screen.parent?.let { if (it.artist) "artist" else "album" } ?: screen.tab.name
                    states.SaveableStateProvider(slot) {
                        key(screen.kind, screen.favorites, screen.query, screen.parent?.id, screen.mix?.id, discoverMode) {
                            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 14.dp)) {
                                val searching = root && screen.tab == Tab.SEARCH
                                if (discovering) discoveryRows(screen, model, discoverMode)
                                screen.parent?.let { parent ->
                                    item {
                                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                            Cover(parent.image(640), Modifier.align(Alignment.CenterHorizontally)
                                                .widthIn(max = 260.dp).fillMaxWidth(0.72f).aspectRatio(1f), parent.artist)
                                            Spacer(Modifier.height(16.dp))
                                            Text(parent.title, fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 27.sp)
                                            if (parent.subtitle.isNotBlank()) Text(parent.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (screen.tracks.isNotEmpty()) {
                                                Spacer(Modifier.height(10.dp))
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Button({ play(0) }, enabled = player != null) {
                                                        Icon(Icons.Default.PlayArrow, null)
                                                        Text(tr("Tocar", "Play"))
                                                    }
                                                    IconButton({
                                                        randomPlay = true
                                                        play(screen.tracks.indices.random()); randomPlay = false
                                                    }, enabled = player != null) { Icon(painterResource(R.drawable.ic_shuffle), tr("Tocar em ordem aleatória", "Shuffle play")) }
                                                    SmallText(tr("${screen.tracks.size} faixas", "${screen.tracks.size} tracks"))
                                                }
                                            }
                                        }
                                    }
                                }
                                if (screen.kind == "lists") {
                                    if (screen.mix == null) {
                                        items(screen.lists, key = { "list:${it.flow}:${it.id}" }) {
                                            PlaylistRow(it) { focus.clearFocus(); model.openList(it) }
                                        }
                                    } else if (!screen.busy && screen.error == null) {
                                        item { ListSummary(screen, player != null) { play(0) } }
                                        if (!disconnected && !screen.mix.flow) item {
                                            OutlinedButton({ editing = true }, Modifier.padding(horizontal = 16.dp)) {
                                                Icon(Icons.Default.Edit, null)
                                                Text(tr("Editar playlist", "Edit playlist"), Modifier.padding(start = 8.dp))
                                            }
                                        }
                                    }
                                }
                                if ((screen.parent?.artist == false || screen.mix != null) && screen.tracks.isNotEmpty()) item {
                                    val id = digest(screen.mix?.let { "list:" + it.id } ?: "album:" + screen.parent?.id)
                                    val ready = saved[id] == true
                                    Row(Modifier.padding(horizontal = 16.dp),verticalAlignment = Alignment.CenterVertically) {
                                        FilterChip(ready, { if (ready) model.deleteGroup(id) else model.downloadAll() },
                                            label = { Text(if (ready) tr("Baixado · remover", "Downloaded · remove") else if (id in saved) tr("Completar download", "Finish download")
                                                else if (screen.mix == null) tr("Baixar álbum", "Download album") else tr("Baixar playlist", "Download playlist")) },
                                            leadingIcon = { if (ready) Icon(Icons.Default.CheckCircle,tr("Remover download", "Remove download"),tint = Color(0xFF35BF75))
                                                else Icon(painterResource(R.drawable.ic_download),null) },
                                            enabled = batch.isEmpty() && pending.none { it.startsWith("save:") } && (ready || !disconnected))
                                        if (!ready && id in saved) TextButton({ model.deleteGroup(id) },enabled = batch.isEmpty()) { Text(tr("Remover", "Remove")) }
                                    }
                                }
                                if (collection != null) item {
                                    Column(Modifier.fillMaxWidth().padding(16.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                                        DownloadArt(collection.tracks,Modifier.widthIn(max = 230.dp).fillMaxWidth(.58f).aspectRatio(1f))
                                        Text(collection.title,Modifier.padding(top = 14.dp),style = MaterialTheme.typography.titleLarge,fontWeight = FontWeight.Bold)
                                        Text(collection.type + " · " + collection.tracks.size + if (collection.tracks.size == 1) tr(" faixa", " track") else tr(" faixas", " tracks"),color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Button({ play(0) },enabled = screen.tracks.isNotEmpty() && player != null) {
                                                Icon(Icons.Default.PlayArrow,null); Text(tr("Tocar", "Play"))
                                            }
                                            TextButton({ model.deleteGroup(collection.key) },enabled = batch.isEmpty()) {
                                                Icon(Icons.Default.CheckCircle,tr("Remover download da coleção", "Remove collection download"),tint = Color(0xFF35BF75))
                                                Text(tr(" Baixado · remover", " Downloaded · remove"))
                                            }
                                        }
                                        if (screen.tracks.isEmpty()) Text(tr("Nenhum resultado.", "No results."))
                                    }
                                }
                                if (searching && screen.tracks.isNotEmpty()) heading(tr("Disponíveis para ouvir", "Available to play"))
                                itemsIndexed(screen.tracks, key = { i, track -> "t$i:${track.key}" }) { index, track ->
                                    SongRow(track, player != null, current == track.key,
                                        pending.contains(track.favoriteKey), { play(index) }, { model.favorite(track) }, { chosen = track },
                                        screen.kind == "offline", "save:" + track.key in pending,
                                        { if (screen.kind == "offline") removeCopy = track else model.offline(track,false) }) { next ->
                                        enqueue(track,next)
                                    }
                                }
                                items(screen.cards, key = { "c${it.id}" }) { ItemRow(it, model::open) }
                                if (searching) catalogRows(screen, model, pending, requested) { confirm = it }
                                item {
                                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                        when {
                                            screen.busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                                            screen.error != null -> {
                                                Text(screen.error, color = MaterialTheme.colorScheme.error)
                                                TextButton({ if (screen.next == null) model.refresh() else model.more() }) {
                                                    Text(tr("Tentar de novo", "Try again"))
                                                }
                                            }
                                            screen.next != null -> TextButton(model::more, Modifier.fillMaxWidth()) {
                                                Text(tr("Carregar mais", "Load more"))
                                            }
                                            screen.empty() && screen.mix == null && screen.kind != "offline" -> {
                                                val text = when {
                                                    searching && screen.query.isBlank() -> tr("Busque na biblioteca e no catálogo do Aurral.", "Search your library and the Aurral catalog.")
                                                    screen.kind == "lists" && screen.query.isBlank() ->
                                                        tr("Use o menu de uma faixa da biblioteca para criar uma playlist.", "Use a library track menu to create a playlist.")
                                                    discovering -> tr("Ainda não há recomendações ou álbuns disponíveis.", "No recommendations or albums available yet.")
                                                    screen.favorites && screen.query.isBlank() -> tr("Toque no coração de uma faixa para adicioná-la aqui.", "Tap the heart on a track to add it here.")
                                                    else -> tr("Nenhum resultado disponível.", "No results available.")
                                                }
                                                Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                if (root && screen.tab == Tab.LIBRARY && screen.query.isNotBlank())
                                                    TextButton({ model.select(Tab.SEARCH, screen.query) }) { Text(tr("Buscar no catálogo", "Search catalog")) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                SnackbarHost(notices, Modifier.align(Alignment.BottomCenter))
            }
            if (!route.selected && player != null) NowPlaying(player) {
                if (disconnected) scope.launch { notices.showSnackbar(tr("Reconecte para controlar outro dispositivo.", "Reconnect to control another device.")) }
                else remote = true
            }
            if ((remote || receive) && !disconnected) RemotePanel(session,player,route,remote,receive) { remote = false }
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface,
                windowInsets = WindowInsets(0), modifier = Modifier.height(64.dp)) {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(selected = tab == screen.tab, onClick = { focus.clearFocus(); model.select(tab) },
                        icon = {
                            when (tab) {
                                Tab.ACTIVITY -> Icon(painterResource(R.drawable.ic_pulse), null)
                                Tab.SEARCH -> Icon(Icons.Default.Search, null)
                                Tab.LIBRARY -> Icon(painterResource(R.drawable.ic_library), null)
                                Tab.DISCOVER -> Icon(painterResource(R.drawable.ic_discover), null)
                            }
                        }, label = { Text(tab.title, fontSize = 11.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha=.14f),
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary))
                }
            }
        }
        removeCopy?.let { track ->
            AlertDialog(onDismissRequest = { removeCopy = null }, title = { Text(tr("Remover do aparelho?", "Remove from device?")) },
                text = { Text(track.title + tr(" continuará no servidor.", " will stay on the server.")) },
                confirmButton = { Button({ model.offline(track,true); removeCopy = null }) { Text(tr("Remover", "Remove")) } },
                dismissButton = { TextButton({ removeCopy = null }) { Text(tr("Voltar", "Back")) } })
        }
        if (editing) PlaylistEditor(session, screen.mix, screen.entries, { editing = false }) { updated, removed ->
            editing = false
            model.playlistChanged(updated, removed)
        }
        chosen?.let { song ->
            PlaylistPicker(session, song.copy(job = null), { chosen = null }) {
                chosen = null
                model.playlistChanged()
                scope.launch { notices.showSnackbar(tr("Faixa enviada para a playlist.", "Track sent to playlist.")) }
            }
        }
        confirm?.let { release ->
            AlertDialog(onDismissRequest = { confirm = null }, title = { Text(tr("Solicitar álbum?", "Request album?")) },
                text = { Text(tr("Enviar o pedido de “${release.title}”, de ${release.artist}, ao servidor ${session.url.host}?", "Request “${release.title}” by ${release.artist} from ${session.url.host}?")) },
                confirmButton = { Button({ model.request(release); confirm = null }) { Text(tr("Solicitar", "Request")) } },
                dismissButton = { TextButton({ confirm = null }) { Text(tr("Cancelar", "Cancel")) } })
        }
        if (personalize) Appearance(theme, { style = it; prefs.edit().putString("style",it.name).apply() }, { personalize = false })
        val report by model.compressionReport.collectAsStateWithLifecycle()
        if (report.isNotEmpty()) AlertDialog({model.compressionReport.value=""},
            title={Text(tr("Resultado da compactação", "Compression results"))}, text={Text(report)},
            confirmButton={TextButton({model.compressionReport.value=""}) {Text(tr("Fechar", "Close"))}})
        if (storageOpen) AlertDialog(onDismissRequest = { storageOpen = false },
            title = { Text(tr("Armazenamento", "Storage")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(tr("Economizar espaço", "Save space"),Modifier.weight(1f),fontWeight=FontWeight.Bold)
                        Switch(compact,model::setCompact)
                    }
                    Text(if (compact) tr("Novos downloads em AAC a $kbps kbps.", "New downloads use AAC at $kbps kbps.") else tr("Novos downloads na qualidade do servidor.", "New downloads use server quality."))
                    Text(tr("Qualidade da compactação", "Compression quality"),fontWeight=FontWeight.Bold)
                    Column {
                        downloadRates.forEach { rate ->
                            val selected = rate == kbps
                            val estimate = String.format(java.util.Locale.forLanguageTag("pt-BR"),"%.1f MB",rate*.03)
                            Row(Modifier.fillMaxWidth().heightIn(min=48.dp)
                                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,RoundedCornerShape(12.dp))
                                .clickable { model.setQuality(rate) }.padding(horizontal=10.dp),
                                verticalAlignment=Alignment.CenterVertically) {
                                RadioButton(selected,null)
                                Text("$rate kbps",Modifier.weight(1f).padding(start=8.dp))
                                Text(estimate,style=MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    Text(tr("Estimativa para 4 minutos de áudio. Taxas menores ocupam menos espaço e reduzem a qualidade.", "Estimate for four minutes of audio. Lower bitrates save space at the cost of audio quality."),style=MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text(tr("Compactar os downloads atuais substitui cada cópia local após a verificação. Arquivos incompatíveis ou sem economia ficam como estão. Para recuperar a qualidade original, baixe novamente com a opção desligada.", "Compression replaces each local copy after verification. Unsupported files and files with no size savings stay unchanged. To restore original quality, turn off compression and download again."))
                    OutlinedButton({ storageOpen=false; model.compressDownloads() },enabled=batch.isEmpty()) {
                        Text(tr("Compactar downloads atuais · $kbps kbps", "Compress existing downloads · $kbps kbps"))
                    }
                }
            },confirmButton={ TextButton({storageOpen=false}) { Text(tr("Fechar", "Close")) } })
        if (accountOpen) Account(session, disconnected, receive, { receive = it }, compact, kbps,
            storage = { accountOpen = false; storageOpen = true },
            appearance = { accountOpen = false; personalize = true },
            dismiss = { accountOpen = false }, signOut = { accountOpen = false; model.signOut() })
    }
    }
    }
}

private fun Screen.empty() = tracks.isEmpty() && lists.isEmpty() && cards.isEmpty() && shelves.isEmpty() && picks.isEmpty() &&
    local.albums.isEmpty() && local.artists.isEmpty() && catalog.releases.isEmpty() && catalog.names.isEmpty()

@Composable
private fun Filters(screen: Screen, model: LibraryModel) {
    val choices = listOf("tracks", "albums", "artists", "offline", "lists", "favorites")
    val active = choices.indexOf(if (screen.favorites) "favorites" else screen.kind)
    val colors = MaterialTheme.colorScheme
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=14.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf(tr("Faixas", "Tracks"),tr("Álbuns", "Albums"),tr("Artistas", "Artists"),"Offline","Playlists",tr("Favoritas", "Favorites")).forEachIndexed { index,label ->
            FilterChip(index==active,{model.filter(if(index==5) "tracks" else choices[index],index==5)},
                { Text(label) },shape=RoundedCornerShape(22.dp),border=null,
                colors=FilterChipDefaults.filterChipColors(containerColor=colors.surfaceContainerHigh,
                    selectedContainerColor=colors.primary,selectedLabelColor=colors.onPrimary))
        }
    }
    HorizontalDivider(color=colors.outlineVariant.copy(.45f))
}

@Composable
internal fun SectionTabs(labels: List<String>, active: Int, select: (Int) -> Unit) {
    val scroll = rememberScrollState()
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        labels.forEachIndexed { index, title ->
            val selected = index == active
            val indicator by androidx.compose.animation.core.animateFloatAsState(
                if (selected) 1f else 0f,label=tr("Seção", "Section"))
            Column(Modifier.width(IntrinsicSize.Max).clickable { select(index) }) {
                Text(title, Modifier.padding(vertical = 13.dp), fontSize = 14.sp, maxLines = 1,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.fillMaxWidth().height(3.dp).graphicsLayer {
                    scaleX = indicator
                    alpha = indicator
                }.background(MaterialTheme.colorScheme.primary,RoundedCornerShape(2.dp)))
            }
        }
    }
}

@Composable
fun SmallText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun ItemTitle(title: String, subtitle: String, active: Boolean = false) {
    Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    if (subtitle.isNotBlank()) SmallText(subtitle)
}

@Composable
private fun ItemRow(item: CardItem, open: (CardItem) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { open(item) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Cover(item.image(180), Modifier.size(60.dp), item.artist)
        Column(Modifier.weight(1f)) { ItemTitle(item.title, item.subtitle) }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
    }
}

@Composable
private fun SongRow(track: Track, enabled: Boolean, active: Boolean, pending: Boolean,
    play: () -> Unit, like: () -> Unit, add: () -> Unit, saved: Boolean, saving: Boolean, offline: () -> Unit, grid: Boolean = false, enqueue: (Boolean) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val options = @Composable {
        Box {
            IconButton({ menu = true }, enabled = enabled) { Icon(Icons.Default.MoreVert, tr("Opções de ${track.title}", "Options for ${track.title}")) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(tr("Tocar a seguir", "Play next")) }, { menu = false; enqueue(true) })
                if (track.id > 0 && track.albumId > 0)
                    DropdownMenuItem({ Text(tr("Adicionar à playlist", "Add to playlist")) }, { menu = false; add() })
                if (track.job != null || (track.id > 0 && track.albumId > 0)) DropdownMenuItem({
                    Text(if (saved) tr("Remover do aparelho", "Remove from device") else if (saving) tr("Cancelar download local", "Cancel local download") else tr("Salvar offline", "Save offline"))
                }, { menu = false; offline() })
                DropdownMenuItem({ Text(tr("Adicionar à fila", "Add to queue")) }, { menu = false; enqueue(false) })
            }
        }
    }

    if (grid) Column(Modifier.fillMaxWidth().clickable(enabled=enabled,onClick=play)) {
        Box(contentAlignment=Alignment.TopEnd) {
            Cover(if(track.albumId>0) albumImage(track.albumId,320) else track.cover,Modifier.fillMaxWidth().aspectRatio(1f))
            Surface(color=MaterialTheme.colorScheme.surface.copy(alpha=.84f),shape=RoundedCornerShape(12.dp)) { options() }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment=Alignment.CenterVertically) {
            DownloadMark(track)
            Column(Modifier.weight(1f)) { ItemTitle(track.title,track.artist,active) }
            if(track.favoriteKey!=null) IconButton(like,enabled=!pending,modifier=Modifier.size(34.dp)) {
                Icon(if(track.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    if(track.favorite) tr("Remover das favoritas", "Remove from favorites") else tr("Favoritar", "Add to favorites"),Modifier.size(20.dp),tint=MaterialTheme.colorScheme.primary)
            }
        }
        return
    }
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClickLabel = tr("Reproduzir", "Play"), onClick = play)
        .padding(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(track.cover, Modifier.size(50.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp)) { ItemTitle(track.title, track.artist, active) }
        DownloadMark(track)
        if (track.favoriteKey != null) IconButton(like, enabled = !pending) {
            Icon(if (track.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                if (track.favorite) tr("Remover das favoritas", "Remove from favorites") else tr("Favoritar", "Add to favorites"),
                tint = if (track.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
        }
        options()
    }
}
