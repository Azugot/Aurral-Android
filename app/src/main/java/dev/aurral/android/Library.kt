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
import androidx.compose.material3.pulltorefresh.*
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import kotlinx.coroutines.launch

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun Library(screen: Screen, model: LibraryModel, player: Player?, theme: () -> Unit = {}) {
    val session = screen.session ?: return
    val saved by model.saved.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("appearance",0) }
    var style by remember { mutableStateOf(PlayerStyle.entries.find { it.name == prefs.getString("style",null) } ?: PlayerStyle.BLACK) }
    var personalize by rememberSaveable { mutableStateOf(false) }
    val tints = remember { Tints(prefs) }
    val kbps by model.quality.collectAsStateWithLifecycle()
    val compact by model.compact.collectAsStateWithLifecycle()
    val batch by model.progress.collectAsStateWithLifecycle()
    val forced by model.manualOffline.collectAsStateWithLifecycle()
    val disconnected by model.disconnected.collectAsStateWithLifecycle()
    val pending by model.pending.collectAsStateWithLifecycle()
    val waiting by model.waiting.collectAsStateWithLifecycle()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(screen.entries,disconnected,session,lifecycle) {
        if (!disconnected && screen.entries.any { !it.ready }) {
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                while (true) {
                    model.refreshRequests(session)
                    kotlinx.coroutines.delay(30000)
                }
            }
        }
    }
    val requested by model.requested.collectAsStateWithLifecycle()
    val notices = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val states = rememberSaveableStateHolder()
    var confirm by remember { mutableStateOf<Release?>(null) }
    val profile = screen.kind == "profile"
    val root = screen.parent == null && screen.mix == null && !profile
    val overview = screen.kind == "overview"
    var showCenter by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var mixEditor by remember(screen.mix) { mutableStateOf(false) }
    var playlistMenu by remember(screen.mix) { mutableStateOf(false) }
    var playlistFilter by remember(screen.mix) { mutableStateOf<String?>(null) }
    var section by remember(screen.mix) { mutableStateOf(EditSection.TRACKS) }
    var discoverMode by rememberSaveable { mutableIntStateOf(0) }
    val layoutPrefs = context.getSharedPreferences("discover",0)
    var layout by remember { mutableStateOf(layoutPrefs.getString("layout",null)?.split(",") ?: defaultRails) }
    var customize by remember { mutableStateOf(false) }
    val discovering = root && screen.tab == Tab.DISCOVER
    var removeCopy by remember { mutableStateOf<Track?>(null) }
    var receive by rememberSaveable(session.username,session.url.toString()) { mutableStateOf(false) }
    val route = remember(session) { RemoteRoute() }
    var localJam by remember { mutableStateOf(false) }
    var remote by rememberSaveable { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<Track?>(null) }
    var catalogRelease by remember { mutableStateOf<Release?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var flowId by remember { mutableStateOf<String?>(null) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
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
    fun leaveDownloads() { if (screen.group >= 0) model.chooseGroup(-1) else if (disconnected) model.toggleCached() else model.filter("tracks",false) }
    BackHandler(offline) { leaveDownloads() }
    val app = context.applicationContext as Aurral
    val localMix = !route.selected && !localJam && app.mixing.local
    val canMix = localMix && app.mixing.enabled
    val mixList = screen.mix ?: collection?.let { MusicList("offline-"+it.key,it.title,false,it.tracks.size,false,true) }
    val pins = remember(session) { context.getSharedPreferences("pins-"+session.ownerKey,0) }
    var pinned by remember(session) { mutableStateOf(pins.getStringSet("lists",emptySet()).orEmpty()) }
    fun togglePin(key:String) {
        pinned = if(key in pinned) pinned-key else pinned+key
        pins.edit().putStringSet("lists",pinned).apply()
    }
    fun showJamHint() {
        scope.launch { notices.showSnackbar(tr("Use Adicionar músicas no Lounge.", "Use Add songs in the Lounge.")) }
    }
    var randomPlay = false
    val playTracks: (List<Track>,Int) -> Unit = { tracks,index ->
        focus.clearFocus()
        if (localJam) showJamHint()
        else if (app.lounge.guest.active) app.lounge.guest.submit(listOf(tracks[index]))
        else if (route.selected) route.queue(session,tracks,index,"play_queue",randomPlay)
        else player?.run {
            shuffleModeEnabled = false
            val list = mixList
            val keys = if (list == null) emptyList() else tracks.zipWithNext { a,b -> mixKey(session,list,a,b) }
            setMediaItems(tracks.mapIndexed { i, track ->
                val item = track.media(session.url)
                if (list == null) item else item.withTransition(keys.getOrNull(i),keys.getOrNull(i-1))
            }, index, 0L)
            shuffleModeEnabled = randomPlay
            prepare()
            play()
        }
    }
    val visibleTracks = remember(screen.tracks,screen.entries,playlistFilter) {
        val query = MusicQuery(playlistFilter.orEmpty())
        if (screen.entries.isNotEmpty() && screen.entries.count { it.ready } == screen.tracks.size) {
            var index=0
            return@remember screen.entries.mapIndexedNotNull { pos, row ->
                val value = if(row.ready) index++ else -pos-1
                value.takeIf { query.matches(row.title,row.artist) }
            }
        }
        screen.tracks.indices.filter { query.matches(screen.tracks[it]) }
    }
    val play: (Int) -> Unit = { playTracks(screen.tracks,it) }
    val queueTracks: (List<Track>,Boolean) -> Unit = { tracks,next ->
        if (localJam) showJamHint()
        else if (app.lounge.guest.active) app.lounge.guest.submit(tracks)
        else if (route.selected) route.queue(session,tracks,0,if (next) "queue_next" else "add_to_queue")
        else player?.run {
            app.playbackSource.enqueue(this,tracks.map { it.media(session.url) },next)
            scope.launch { notices.showSnackbar(if (next) tr("Toca a seguir", "Playing next") else tr("Adicionada à fila", "Added to queue")) }
        }
    }
    val enqueue: (Track, Boolean) -> Unit = { track, next -> queueTracks(listOf(track), next) }
    val sync = app.playlistSync
    val syncing by sync.progress.collectAsStateWithLifecycle()
    val startRadio: (Track) -> Unit = { song ->
        if (route.selected) route.submit?.invoke(org.json.JSONObject().put("type", "start_radio")
            .put("first", song.remoteRow(session)).put("seed", song.seed()).put("label", song.title.take(200)))
        else if (localJam || app.lounge.guest.active) showJamHint()
        else if (player != null) scope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
            val before = player.currentMediaItem
            val timeline = player.currentTimeline
            val result = try { app.recommend(session,song,song,listOf(song)) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { notices.showSnackbar(message(e)); return@launch }
            if (app.session === session && !route.selected && player.currentMediaItem == before &&
                player.sameRadioQueue(timeline) && !app.lounge.guest.active && app.lounge.room == null) {
                if (result.tracks.isEmpty()) notices.showSnackbar(tr("Sem recomendações.", "No recommendations."))
                else {
                    player.shuffleModeEnabled = false
                    player.repeatMode = Player.REPEAT_MODE_OFF
                    val station = if (result.seedAvailable) listOf(result.seed) + result.tracks else result.tracks
                    player.setMediaItems(station.map { result.item(session,it,false) })
                    player.prepare()
                    player.play()
                }
            }
        }
    }
    val downloadButton: @Composable () -> Unit = {
        val mix=screen.mix
        if(mix!=null) PlaylistDownloadControl(mix,session,model)
        else {
        val id = digest("album:" + screen.parent?.id)
        val ready = saved[id] == true
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment = Alignment.CenterVertically) {
            FilterChip(ready, { if (ready) model.deleteGroup(id) else model.downloadAll() },
                shape = RoundedCornerShape(22.dp), border = null, label = { Text(if (ready) tr("Baixado · remover", "Downloaded · remove") else if (id in saved) tr("Completar download", "Finish download")
                    else tr("Baixar álbum", "Download album")) },
                leadingIcon = { if (ready) Icon(Icons.Default.CheckCircle,tr("Remover download", "Remove download"),tint = Color(0xFF35BF75))
                    else Icon(painterResource(R.drawable.ic_download),null) },
                enabled = batch.isEmpty() && pending.none { it.startsWith("save:") } && (ready || !disconnected))
            if (!ready && id in saved) TextButton({ model.deleteGroup(id) },enabled = batch.isEmpty()) { Text(tr("Remover", "Remove")) }
        }
        }
    }
    val downloads by (context.applicationContext as Aurral).downloaded.collectAsStateWithLifecycle()
    val localKeys = remember(downloads,screen.tracks,session) {
        val aliases = (context.applicationContext as Aurral).playlistAliases
        downloads.keys + screen.tracks.filter {
            (it.id > 0 && it.id.toString() in downloads) ||
                (it.job != null && aliases[it.stream(session.url).toString()] in downloads)
        }.map { it.key }
    }
    val swipeQueue = streamSwitch("swipeQueue")
    val swipeNext = streamSwitch("swipeNext")
    val queueAvailable = !localJam && (player != null || route.selected)
    val guest = app.lounge.guest
    val swipes = QueueSwipes(queueAvailable && swipeQueue && (!guest.active || guest.room?.optBoolean("guestQueueEnabled")==true),
        queueAvailable && swipeNext && !guest.active)
    CompositionLocalProvider(LocalQueueSwipes provides swipes,LocalQueue provides queueTracks,LocalStyle provides style,LocalDownloads provides localKeys,
        LocalTrackOptions provides TrackOptions(model, if (player == null || (disconnected && route.selected)) null else startRadio)) {
    ArtworkProvider(session) {
    ThemedApp(tints,if (route.selected) route.cover else localArt) {
        Column(Modifier.widthIn(max = 820.dp).fillMaxSize()) {
            val compactHeader = !root || overview || discovering
            Row(Modifier.fillMaxWidth().padding(horizontal = if (compactHeader) 4.dp else 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if ((browsing && !overview || offline && collection==null)) IconButton({settingsOpen=true}) {
                    Box(Modifier.size(34.dp).background(MaterialTheme.colorScheme.primary,androidx.compose.foundation.shape.CircleShape),
                        contentAlignment=Alignment.Center) {
                        Text(session.username.take(1).uppercase(),color=MaterialTheme.colorScheme.onPrimary,
                            fontWeight=FontWeight.Bold,modifier=Modifier.semantics { contentDescription=tr("Conta", "Account") })
                    }
                }
                if (offline && collection!=null) IconButton(::leaveDownloads) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack,tr("Voltar", "Back"))
                } else if (!root) IconButton(model::up) { Icon(painterResource(R.drawable.ic_back_line), tr("Voltar", "Back")) }
                if (compactHeader) {
                    Row(Modifier.weight(1f).clickable { model.select(Tab.SEARCH) }.height(48.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_glass), null, Modifier.size(21.dp))
                        Text(tr("Pesquisar", "Search"), Modifier.padding(start = 10.dp), maxLines=1, overflow=TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Text(if (offline) collection?.title ?: tr("Sua biblioteca","Your library") else if(browsing) tr("Sua biblioteca", "Your library") else screen.parent?.title ?: screen.mix?.name ?: screen.tab.title, Modifier.weight(1f),
                        fontSize = if (root && collection == null) 24.sp else 16.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (discovering) IconButton({customize=true}) { Icon(painterResource(R.drawable.ic_tune),tr("Personalizar Descobrir","Customize Discover")) }
                if (compactHeader) IconButton({ model.select(Tab.ACTIVITY) }) {
                    Icon(painterResource(R.drawable.ic_inbox), tr("Caixa de entrada", "Inbox"), Modifier.size(23.dp))
                }
                if (!compactHeader && !disconnected) IconButton({ remote = true; route.openPicker?.invoke() }) {
                    Icon(painterResource(R.drawable.ic_devices), tr("Controle remoto", "Remote control"),
                        tint = if (route.selected) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                }
                if (!compactHeader && (offline || browsing)) IconButton({
                    if (searchingDownloads || screen.query.isNotEmpty()) {
                        focus.clearFocus()
                        model.search("")
                        searchingDownloads = false
                    } else searchingDownloads = true
                }) {
                    if (searchingDownloads || screen.query.isNotEmpty()) Icon(Icons.Default.Close,tr("Fechar pesquisa", "Close search"))
                    else Icon(Icons.Default.Search,if (offline) tr("Pesquisar downloads", "Search downloads") else tr("Pesquisar biblioteca", "Search library"))
                } else if (!compactHeader) {
                    IconButton({ if (screen.tab == Tab.ACTIVITY) reload++ else model.refresh() }, enabled = !screen.busy) { Icon(Icons.Default.Refresh, tr("Atualizar", "Refresh")) }
                }
                if (root && screen.kind == "lists" && !disconnected) IconButton({ editing = true }) {
                    Icon(Icons.Default.Add, tr("Nova playlist", "New playlist"))
                }
                if (root && !browsing && !compactHeader) IconButton({ settingsOpen = true }) { Icon(Icons.Default.Person, tr("Conta", "Account")) }
            }
            if (discovering) {
                if(customize) CustomizeDiscover(layout,{ layout=it; layoutPrefs.edit().putString("layout",it.joinToString(",")).apply(); customize=false },{customize=false})
                val modes=listOf(0,4,1,2,3)
                SectionTabs(listOf(tr("Para você", "For you"), "Playlists", tr("Artistas", "Artists"), tr("Recentes", "Recent"), tr("Mais ouvidos", "Most played")), modes.indexOf(discoverMode)) { discoverMode = modes[it] }
            }
            if (root && !overview && screen.tab != Tab.DISCOVER && screen.tab != Tab.ACTIVITY && (!(offline || browsing) || searchingDownloads || screen.query.isNotEmpty())) {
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
                        if (screen.query.isNotEmpty()) IconButton({ model.search("") }) { Icon(Icons.Default.Close, tr("Limpar", "Clear")) }
                    })
            }
            if (root && screen.tab == Tab.SEARCH && !disconnected) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=16.dp),
                    horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Availability.entries.forEach { source ->
                        val label = when (source) {
                            Availability.ALL -> tr("Tudo","All")
                            Availability.DEVICE -> tr("Neste aparelho","On device")
                            Availability.SERVER -> tr("No servidor","On server")
                        }
                        FilterChip(screen.availability == source,{ model.availability(source) },{ Text(label) })
                    }
                }
            }
            if (browsing) Filters(screen,model)
            if (browsing && (screen.genre.isNotEmpty() || screen.sort.isNotEmpty())) {
                val label = screen.genre.ifEmpty { Shelf(screen.sort, emptyList()).title }
                InputChip(true, { model.filter("overview", false) }, { Text(label) },
                    Modifier.padding(start = 16.dp), trailingIcon = { Icon(Icons.Default.Close, tr("Voltar","Back")) })
            }
            if (disconnected) {
                LaunchedEffect(Unit) { remote = false }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Offline · conteúdo salvo", "Offline · saved content"), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    TextButton({ if (forced) model.offlineMode(false) else model.reconnect() }) { Text(tr("Reconectar", "Reconnect")) }
                }
            }
            if (syncing.isNotEmpty()) {
                Text(syncing,Modifier.padding(horizontal=16.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (batch.isNotEmpty()) Row(Modifier.fillMaxWidth().clickable { showCenter=true }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(batch, Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(model::cancelBatch) { Text(tr("Cancelar", "Cancel")) }
            }
            val entrance = remember(screen.tab,screen.kind,screen.parent,screen.mix,screen.group,discoverMode) {
                androidx.compose.animation.core.Animatable(0f)
            }
            LaunchedEffect(entrance) { entrance.animateTo(1f,androidx.compose.animation.core.tween(210)) }
            var pulling by remember(entrance) { mutableStateOf(false) }
            val pull = rememberPullToRefreshState()
            LaunchedEffect(pulling,screen.busy) {
                if (pulling && !screen.busy) {
                    kotlinx.coroutines.delay(500)
                    pulling = false
                }
            }
            PullToRefreshBox(isRefreshing = pulling, state = pull, onRefresh = {
                if (!screen.busy && !pulling) {
                    pulling = true
                    if (profile || screen.tab == Tab.ACTIVITY) reload++ else model.refresh()
                }
            }, indicator = {
                if (pulling || pull.distanceFraction >= 1f) {
                    Surface(Modifier.align(Alignment.TopCenter).padding(top=10.dp),
                        shape = androidx.compose.foundation.shape.CircleShape, shadowElevation=4.dp) {
                        CircularProgressIndicator(Modifier.padding(9.dp).size(24.dp),strokeWidth=3.dp)
                    }
                } else if (pull.distanceFraction > 0f) {
                    Icon(Icons.Default.KeyboardArrowDown,null,Modifier.align(Alignment.TopCenter)
                        .graphicsLayer { alpha = pull.distanceFraction })
                }
            }, modifier = Modifier.fillMaxWidth().weight(1f).graphicsLayer {
                alpha = .42f + .58f * entrance.value
                translationY = 10.dp.toPx() * (1f - entrance.value)
            }) {
                if ((discovering || screen.parent != null || screen.mix != null || profile) && !tints.oled) {
                    val artPath = screen.parent?.image(360) ?: screen.tracks.firstOrNull()?.cover.orEmpty()
                    val colors = MaterialTheme.colorScheme
                    val color = if (artPath.isBlank()) Color(0xFFED6477) else coverColors(artPath).first
                    val tint by androidx.compose.animation.animateColorAsState(
                        androidx.compose.ui.graphics.lerp(colors.surface, color, if (colors.isDark) .27f else .23f), label = "Tint")
                    Spacer(Modifier.fillMaxWidth().height(416.dp).background(
                        Brush.verticalGradient(listOf(tint, colors.surface))))
                }
                if (profile) key(reload) { ProfilePage(session, model) }
                else if (overview) states.SaveableStateProvider("overview") {
                    LibraryOverview(screen, model, player != null, route.selected) { songs, shuffle ->
                        randomPlay = shuffle
                        playTracks(songs, if (shuffle) songs.indices.random() else 0)
                        randomPlay = false
                    }
                }
                else if (screen.tab == Tab.ACTIVITY) ActivityPanel(session, player.takeUnless { route.selected }, reload, model, notices)
                else if (browsing) states.SaveableStateProvider("collection") {
                    LibraryBrowser(screen,model,saved) { songs,index,grid ->
                        val track = songs[index]
                        SongRow(track,player!=null,current==track.key,pending.contains(track.favoriteKey),
                            {playTracks(songs,index)},{model.favorite(track)},{chosen=track},track.key in localKeys,"save:"+track.key in pending,
                            {if (track.key in localKeys) removeCopy=track else model.offline(track,false)},grid) {enqueue(track,it)}
                    }
                }
                else if (offline && screen.group < 0) states.SaveableStateProvider("downloads") {
                    Downloads(screen,model,pinned,localMix,{ focus.clearFocus(); model.chooseGroup(it) },playTracks,{ removeCopy = it },enqueue,{ chosen = it })
                }
                else {
                    val slot = screen.mix?.let { "mix" } ?: screen.parent?.let { if (it.artist) "artist" else "album" } ?: screen.tab.name
                    states.SaveableStateProvider(slot) {
                        key(screen.kind, screen.favorites, screen.query, screen.parent?.id, screen.mix?.id, discoverMode) {
                            val scroll = rememberLazyListState()
                            val jump = visibleTracks.indexOfFirst { screen.tracks.getOrNull(it)?.key == current && current != null }
                            LazyColumn(Modifier.fillMaxSize(), state=scroll, contentPadding = PaddingValues(bottom = 14.dp)) {
                                val searching = root && screen.tab == Tab.SEARCH
                                if (discovering) discoveryRows(screen, model, discoverMode,layout) { discoverMode=4 }
                                screen.parent?.let { parent ->
                                    item {
                                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                                            Cover(if (parent.id > 0) parent.image(640) else "", Modifier.align(Alignment.CenterHorizontally)
                                                .widthIn(max = 330.dp).fillMaxWidth(0.78f).aspectRatio(1f), parent.artist, artistName = if (parent.artist) parent.title else "")
                                            Spacer(Modifier.height(16.dp))
                                            Text(parent.title, style = headingStyle(29))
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
                                        items(screen.lists.sortedByDescending { digest("list:"+it.id) in pinned }, key = { "list:${it.flow}:${it.id}" }) {
                                            PlaylistRow(it) { focus.clearFocus(); model.openList(it) }
                                        }
                                    } else if (!screen.busy && screen.error == null) {
                                        item {
                                            ListSummary(screen, player != null, !disconnected, { shuffle ->
                                                randomPlay = shuffle
                                                play(if (shuffle) screen.tracks.indices.random() else 0)
                                                randomPlay = false
                                            }, { model.refresh() }, { playlistFilter = if (playlistFilter == null) "" else null },
                                                { playlistMenu = true }, {
                                                    section = if (screen.mix.synced) EditSection.MANAGE else EditSection.TRACKS
                                                    editing = true
                                                }) { downloadButton() }
                                        }
                                        if (screen.tracks.size > 1 && canMix) item {
                                            TextButton({ mixEditor = true }, Modifier.padding(horizontal=12.dp)) {
                                                Icon(painterResource(R.drawable.ic_tune), null, Modifier.size(20.dp))
                                                Text(tr("  Mixar","  Mix"))
                                            }
                                        }
                                        if (playlistFilter != null) item {
                                            val requester = remember { androidx.compose.ui.focus.FocusRequester() }
                                            OutlinedTextField(playlistFilter.orEmpty(), { playlistFilter = it },
                                                Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(requester),
                                                singleLine = true, placeholder = { Text(tr("Pesquisar na playlist","Search playlist")) },
                                                trailingIcon = { IconButton({ playlistFilter = null }) { Icon(Icons.Default.Close, tr("Fechar","Close")) } })
                                            LaunchedEffect(Unit) { requester.requestFocus() }
                                        }
                                    }
                                }
                                if (screen.parent?.artist == false && screen.tracks.isNotEmpty()) item {
                                    Box(Modifier.padding(horizontal = 16.dp)) { downloadButton() }
                                }
                                if(!disconnected && !offline && (screen.mix!=null || screen.parent?.artist==false) && screen.next==null)
                                    item { RequestCollection(screen,model) }
                                if (collection != null) item {
                                    Column(Modifier.fillMaxWidth().padding(16.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                                        DownloadArt(collection.tracks,Modifier.widthIn(max = 230.dp).fillMaxWidth(.58f).aspectRatio(1f))
                                        Text(collection.title,Modifier.padding(top = 14.dp),style = MaterialTheme.typography.titleLarge,fontWeight = FontWeight.Bold)
                                        Text(collection.type + " · " + collection.tracks.size + if (collection.tracks.size == 1) tr(" faixa", " track") else tr(" faixas", " tracks"),color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment = Alignment.CenterVertically) {
                                            Button({ play(0) },enabled = screen.tracks.isNotEmpty() && player != null) {
                                                Icon(Icons.Default.PlayArrow,null); Text(tr("Tocar", "Play"))
                                            }
                                            if(collection.key in saved) TextButton({ model.deleteGroup(collection.key) },enabled = batch.isEmpty()) {
                                                Icon(Icons.Default.CheckCircle,tr("Remover download da coleção", "Remove collection download"),tint = Color(0xFF35BF75))
                                                Text(tr(" Baixado · remover", " Downloaded · remove"))
                                            }
                                        }
                                        if (screen.tracks.isEmpty() && screen.entries.isEmpty()) Text(tr("Nenhum resultado.", "No results."))
                                    }
                                }
                                if (collection!=null || screen.mix!=null || screen.parent?.artist==false) item(key="jumpControls") {
                                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=12.dp)) {
                                        if (collection!=null && localMix && screen.tracks.size>1) TextButton({
                                            app.mixing.enable(true)
                                            mixEditor=true
                                        }) { Text(if(canMix) tr("Mixar","Mix") else tr("Ativar mixagem","Enable mixing")) }
                                        val pinKey = screen.mix?.let { digest("list:"+it.id) }
                                            ?: collection?.takeIf { it.type=="Playlist" }?.key
                                        if (pinKey!=null) TextButton({ togglePin(pinKey) }) {
                                            Text(if (pinKey in pinned) tr("Desafixar","Unpin") else tr("Fixar","Pin"))
                                        }
                                        if (jump>=0) TextButton({
                                            scroll.layoutInfo.visibleItemsInfo.firstOrNull { it.key=="jumpControls" }?.let { header ->
                                                scope.launch { scroll.animateScrollToItem(header.index+1+jump) }
                                            }
                                        }) { Text(tr("Ir à faixa atual","Jump to current")) }
                                    }
                                }
                                if (searching && screen.tracks.isNotEmpty()) heading(tr("Disponíveis para ouvir", "Available to play"))
                                val visible = visibleTracks
                                if (visible.isEmpty() && !playlistFilter.isNullOrBlank()) item {
                                    Text(tr("Nenhum resultado.", "No results."), Modifier.padding(16.dp))
                                }
                                items(visible.size, key = { "track:" + visible[it] + ":" + screen.tracks.getOrNull(visible[it])?.key }) { position ->
                                    val index = visible[position]
                                    if (index<0) {
                                        val row=screen.entries[-index-1]
                                        Row(Modifier.fillMaxWidth().heightIn(min=62.dp).padding(horizontal=16.dp)
                                            .graphicsLayer { alpha=.58f },
                                            verticalAlignment=Alignment.CenterVertically) {
                                            Icon(painterResource(R.drawable.ic_notes),null,Modifier.size(44.dp).padding(9.dp))
                                            Column(Modifier.padding(start=12.dp).weight(1f)) {
                                                ItemTitle(row.title,row.artist.ifBlank { tr("Indisponível","Unavailable") })
                                            }
                                            if (!disconnected && !offline && row.artist.isNotBlank()) {
                                                var confirmSong by remember(row) { mutableStateOf(false) }
                                                val queued = row.queued || row.requestKey in waiting || row.requestKey in pending
                                                IconButton({confirmSong=true},enabled=!queued && "collection-request" !in pending) {
                                                    if (queued) Icon(painterResource(R.drawable.ic_clock),tr("Já solicitada","Already requested"),Modifier.size(18.dp))
                                                    else Icon(Icons.Default.Add,tr("Solicitar faixa","Request song"))
                                                }
                                                if(confirmSong && !queued) AlertDialog({confirmSong=false},title={Text(tr("Solicitar faixa","Request song"))},
                                                    text={Text(row.title+" · "+row.artist)},confirmButton={TextButton({
                                                        confirmSong=false
                                                        model.requestSong(row,screen.parent?.title.orEmpty(),if(screen.parent!=null) row.id.toLongOrNull() else null)
                                                    }) { Text(tr("Solicitar","Request")) }},
                                                    dismissButton={TextButton({confirmSong=false}) { Text(tr("Cancelar","Cancel")) }})
                                            }
                                        }
                                        return@items
                                    }
                                    val track = screen.tracks[index]
                                    SongRow(track, player != null, current == track.key,
                                        pending.contains(track.favoriteKey), { play(index) }, { model.favorite(track) }, { chosen = track },
                                        screen.kind == "offline" || track.key in localKeys, "save:" + track.key in pending,
                                        { if (screen.kind == "offline" || track.key in localKeys) removeCopy = track else model.offline(track,false) }, playlist = screen.mix != null) { next ->
                                        enqueue(track,next)
                                    }
                                }
                                items(screen.cards, key = { "c${it.id}" }) { ItemRow(it, model::open) }
                                if (searching || screen.kind == "artistCatalog") catalogRows(screen, model, pending, requested, { catalogRelease = it }) { confirm = it }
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
            if (!localJam && !route.selected && player != null) NowPlaying(player) {
                if (disconnected) localJam = true
                else remote = true
            }
            if (!localJam && (remote || receive) && !disconnected) RemotePanel(session,player,route,remote,receive, { remote=false; localJam=true }) { remote = false }
            if (localJam) LocalJamPanel(app, session, player) { localJam=false }
            AppNavigation(screen.tab, profile, { focus.clearFocus(); model.select(it) }, { more = true })
        }
        flowId?.let { FlowManager(session, model, it) { flowId=null } }
        if (showCenter) DownloadPanel(model) { showCenter=false }
        val review by model.review.collectAsState()
        review?.let { ReviewDialog(it) }
        if (more) Actions({ more = false }) {
            Action(R.drawable.ic_glass, tr("Buscar","Search")) { more = false; model.select(Tab.SEARCH) }
            Action(R.drawable.ic_person_line, tr("Perfil","Profile")) { more = false; model.profile() }
            if(!disconnected) Action(R.drawable.ic_discover,"Flows",true) { more=false; flowId="" }
            Action(R.drawable.ic_download,tr("Central de downloads","Download manager")) { more=false; showCenter=true }
            Action(R.drawable.ic_download, "Downloads") { more = false; model.showDownloads() }
            Action(R.drawable.ic_devices, tr("Dispositivos","Devices")) {
                more = false; if (disconnected) localJam=true else { remote = true; route.openPicker?.invoke() }
            }
            ActionDivider()
            Action(R.drawable.ic_tune, tr("Configurações","Settings"), true) { more = false; settingsOpen = true }
        }
        if (canMix && mixEditor && mixList != null && screen.tracks.size > 1) {
            PlaylistMixer(session, mixList, screen.tracks, player, { mixEditor = false }) { ordered ->
                mixEditor = false
                playTracks(ordered, 0)
            }
        }
        if (playlistMenu && screen.mix != null) PlaylistActions(screen.mix, session, !disconnected, screen.tracks.isNotEmpty(), { playlistMenu = false },
            { next -> if (screen.tracks.isNotEmpty()) queueTracks(screen.tracks, next) },
            { if(screen.mix.flow) flowId=screen.mix.id else { section = it; editing = true } })
        removeCopy?.let { track ->
            AlertDialog(onDismissRequest = { removeCopy = null }, title = { Text(tr("Remover do aparelho?", "Remove from device?")) },
                text = { Text(track.title + tr(" continuará no servidor. Arquivos vinculados são preservados.", " will stay on the server. Linked files are preserved.")) },
                confirmButton = { Button({ model.offline(track,true); removeCopy = null }) { Text(tr("Remover", "Remove")) } },
                dismissButton = { TextButton({ removeCopy = null }) { Text(tr("Voltar", "Back")) } })
        }
        if (editing) PlaylistEditor(session, screen.mix, screen.entries, screen.tracks, section, { editing = false }) { updated, removed ->
            editing = false
            model.playlistChanged(updated, removed)
        }
        chosen?.let { song ->
            PlaylistPicker(session, song.copy(job = null), { chosen = null }) {
                chosen = null
                model.playlistChanged()
                scope.launch { notices.showSnackbar(tr("Alterações salvas.", "Changes saved.")) }
            }
        }
        catalogRelease?.let { release -> CatalogReleaseTracks(session,release,model) { catalogRelease=null } }
        confirm?.let { release ->
            AlertDialog(onDismissRequest = { confirm = null }, title = { Text(tr("Solicitar álbum?", "Request album?")) },
                text = { Text(tr("Enviar o pedido de “${release.title}”, de ${release.artist}, ao servidor ${session.url.host}?", "Request “${release.title}” by ${release.artist} from ${session.url.host}?")) },
                confirmButton = { Button({ model.request(release); confirm = null }) { Text(tr("Solicitar", "Request")) } },
                dismissButton = { TextButton({ confirm = null }) { Text(tr("Cancelar", "Cancel")) } })
        }
        val report by model.compressionReport.collectAsStateWithLifecycle()
        if (report.isNotEmpty()) AlertDialog({model.compressionReport.value=""},
            title={Text(tr("Resultado da compactação", "Compression results"))}, text={Text(report)},
            confirmButton={TextButton({model.compressionReport.value=""}) {Text(tr("Fechar", "Close"))}})
        if (personalize) Appearance(theme, { style = it; prefs.edit().putString("style",it.name).apply() }, { personalize = false })
        else if (settingsOpen) AppSettings(session, disconnected, receive, { receive = it },
            profile = { settingsOpen = false; model.profile() }, compact = compact, rate = kbps,
            appearance = { personalize = true }, dismiss = { settingsOpen = false },
            reconnect = model::reconnect, signOut = { settingsOpen = false; model.signOut() }) {
            ListItem(headlineContent={ Text(tr("Modo offline","Offline mode")) },
                supportingContent={ Text(tr("Usar apenas conteúdo salvo","Use saved content only")) },
                trailingContent={ Switch(forced,model::offlineMode) })
            SyncSettings(sync,session)
            HorizontalDivider()
            ConversionSettings(compact)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(tr("Economizar espaço", "Save space"),Modifier.weight(1f),fontWeight=FontWeight.Bold)
                Switch(compact,model::setCompact)
            }
            DownloadFolder(batch.isEmpty(), { settingsOpen=false; model.scanMusic(it) }) { settingsOpen=false; model.moveDownloads() }
            Text(if (compact) tr("Meta para novos downloads em AAC · $kbps kbps", "AAC target for new downloads · $kbps kbps") else tr("Novos downloads na qualidade do servidor.", "New downloads use server quality."))
            Text(tr("Qualidade da compactação", "Compression quality"),fontWeight=FontWeight.Bold)
            Column {
                downloadRates.forEach { rate ->
                    val selected = rate == kbps
                    val estimate = String.format(if (english) java.util.Locale.US else java.util.Locale.forLanguageTag("pt-BR"),"%.1f MB",rate*.03)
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
            Text(tr("Estimativa para 4 minutos de áudio. Taxas altas dependem do aparelho e do áudio de origem.", "Estimate for four minutes of audio. Higher rates depend on the device and source audio."),style=MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            Text(tr("Compactar os downloads atuais substitui cada cópia local após a verificação. Arquivos incompatíveis ou sem economia ficam como estão. Para recuperar a qualidade original, baixe novamente com a opção desligada.", "Compression replaces each local copy after verification. Unsupported files and files with no size savings stay unchanged. To restore original quality, turn off compression and download again."))
            OutlinedButton({ settingsOpen=false; model.compressDownloads() },enabled=batch.isEmpty()) {
                Text(tr("Compactar downloads atuais · $kbps kbps", "Compress existing downloads · $kbps kbps"))
            }
        }
    }
    }
    }
}

private fun Screen.empty() = made.isEmpty() && editorial.isEmpty() && entries.isEmpty() && tracks.isEmpty() && lists.isEmpty() && cards.isEmpty() && shelves.isEmpty() && picks.isEmpty() &&
    local.albums.isEmpty() && local.artists.isEmpty() && catalog.releases.isEmpty() && catalog.names.isEmpty()

@Composable
private fun Filters(screen: Screen, model: LibraryModel) {
    val choices = listOf("overview", "favorites", "artists", "tracks", "albums", "lists")
    val active = choices.indexOf(if (screen.favorites) "favorites" else screen.kind)
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment=Alignment.CenterVertically) {
    FilterChip(false,{model.filter("offline",false)},{Text("Offline")}, Modifier.padding(start=10.dp),
        leadingIcon={Icon(painterResource(R.drawable.ic_download),null,Modifier.size(16.dp))},shape=RoundedCornerShape(24.dp))
    SectionTabs(listOf(tr("Visão geral","Overview"), tr("Favoritas","Favorites"), tr("Artistas","Artists"),
        tr("Faixas","Tracks"), tr("Álbuns","Albums"), "Playlists"), active) { index ->
        val kind = choices[index]
        model.filter(if (kind == "favorites") "tracks" else kind, kind == "favorites")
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
    play: () -> Unit, like: () -> Unit, add: () -> Unit, saved: Boolean, saving: Boolean, offline: () -> Unit, grid: Boolean = false, playlist: Boolean = false, enqueue: (Boolean) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val options = @Composable {
        Box {
            IconButton({ menu = true }, enabled = enabled) { Icon(Icons.Default.MoreVert, tr("Opções de ${track.title}", "Options for ${track.title}"), Modifier.size(18.dp)) }
            if (menu) TrackActions(track, saved, saving, { menu = false }, enqueue, add, offline)
        }
    }

    if (grid) Column(Modifier.fillMaxWidth().queueSwipe(track,enabled).clickable(enabled=enabled,onClick=play)) {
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
    Row(Modifier.fillMaxWidth().queueSwipe(track,enabled).clickable(enabled = enabled, onClickLabel = tr("Reproduzir", "Play"), onClick = play)
        .padding(start = 16.dp, end = 4.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(track.cover, Modifier.size(50.dp))
        if (playlist) Box(Modifier.padding(start = 12.dp).size(7.dp).background(
            if (MaterialTheme.colorScheme.isDark) Color(0xFF85CA76) else Color(0xFF327525),
            androidx.compose.foundation.shape.CircleShape))
        Column(Modifier.weight(1f).padding(start = if (playlist) 8.dp else 12.dp)) {
            Text(track.title, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            if (track.artist.isNotEmpty()) SmallText(track.artist)
        }
        DownloadMark(track)
        options()
        if (track.favoriteKey != null) IconButton(like, enabled = !pending) {
            if (track.favorite) Icon(Icons.Default.Favorite, tr("Remover das favoritas","Remove from favorites"),
                Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
            else Icon(painterResource(R.drawable.ic_heart_line), tr("Favoritar","Add to favorites"),
                Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
