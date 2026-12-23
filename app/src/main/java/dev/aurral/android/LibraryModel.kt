package dev.aurral.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.ConnectException
import java.net.UnknownHostException
import java.net.NoRouteToHostException
import javax.net.ssl.SSLPeerUnverifiedException
import org.json.JSONException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Tab(private val translate: () -> String) { DISCOVER({ tr("Descobrir", "Discover") }), LIBRARY({ tr("Biblioteca", "Library") }), ACTIVITY({ tr("Atividade", "Activity") }), SEARCH({ tr("Buscar", "Search") });
    val title get() = translate()
}

data class Screen(
    val server: Server? = null,
    val session: Session? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val query: String = "",
    val availability: Availability = Availability.ALL,
    val favorites: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val next: Int? = null,
    val tab: Tab = Tab.LIBRARY,
    val kind: String = "tracks",
    val made: List<MusicList> = emptyList(),
    val editorial: List<MusicList> = emptyList(),
    val overview: Overview? = null,
    val genre: String = "",
    val sort: String = "",
    val parent: CardItem? = null,
    val entries: List<PlaylistEntry> = emptyList(),
    val mix: MusicList? = null,
    val lists: List<MusicList> = emptyList(),
    val groups: List<SavedGroup> = emptyList(),
    val group: Int = -1,
    val includeEmpty:Boolean = false,
    val savedDates: Map<String,Long> = emptyMap(),
    val bytes: Long = 0,
    val unavailable: Int = 0,
    val cards: List<CardItem> = emptyList(),
    val shelves: List<Shelf> = emptyList(),
    val picks: List<Suggestion> = emptyList(),
    val local: Results = Results(),
    val catalog: Results = Results(),
)

fun message(error: Exception): String = when (error) {
    is InvalidAddress -> tr("Informe o endereço do servidor, sem usuário, senha ou parâmetros.", "Enter the server address without credentials or query parameters.")
    is InvalidCode -> tr("O código de pareamento deve ter 10 caracteres.", "Pairing codes must have 10 characters.")
    is PublicHttp -> tr("Use HTTPS para domínios e endereços públicos. HTTP só é aceito com IP privado.", "Use HTTPS for domains and public addresses. HTTP requires a private IP.")
    is InvalidRoute -> tr("Para o DNS manual, informe um domínio HTTPS e o IPv4 privado do proxy, sem porta.", "For manual DNS, enter an HTTPS domain and the private IPv4 address of the proxy without a port.")
    is Incompatible -> tr("Servidor incompatível. Use o Aurral com API v2.", "Incompatible server. Use Aurral with API v2.")
    is HttpError -> when (error.status) {
        401 -> tr("Credenciais inválidas ou código expirado.", "Invalid credentials or expired code.")
        403 -> tr("Acesso negado. Confira suas permissões ou use o pareamento.", "Access denied. Check permissions or use pairing.")
        429 -> tr("Muitas tentativas. Aguarde antes de tentar novamente.", "Too many attempts. Wait and try again.")
        in 300..399 -> tr("Use o endereço HTTPS final, sem redirecionamento.", "Enter the final HTTPS address without redirects.")
        else -> tr("O servidor respondeu com erro ${error.status}.", "The server returned error ${error.status}.")
    }
    is UnknownHostException -> tr("O Android não resolveu o domínio. Confira o DNS da VPN ou informe o IP do proxy em DNS manual.", "Android could not resolve the domain. Check VPN DNS or enter the proxy IP under Manual DNS.")
    is NoRouteToHostException -> tr("Sem rota até o servidor. Confira o Wi-Fi e se a VPN inclui o Aurral.", "No route to server. Check Wi-Fi and VPN settings for Aurral.")
    is ConnectException -> tr("Não foi possível abrir a conexão. Confira o IP, a porta e o acesso pela VPN.", "Connection failed. Check the IP, port and VPN access.")
    is SSLPeerUnverifiedException -> tr("O certificado HTTPS não corresponde ao domínio informado.", "The certificate does not match the domain.")
    is SSLException -> tr("Falha no HTTPS. Confira o protocolo, a porta e a autoridade do certificado no Android.", "HTTPS failed. Check protocol, port and trusted certificates on Android.")
    is JSONException -> tr("A resposta não é a esperada da API do Aurral. Verifique o endereço e o proxy.", "Unexpected Aurral API response. Check the address and proxy.")
    is SocketTimeoutException -> tr("O servidor demorou para responder.", "Server response timed out.")
    is IOException -> tr("Conexão interrompida (${error.javaClass.simpleName}). Confira a rede e o proxy.", "Connection interrupted (${error.javaClass.simpleName}). Check your network and proxy.")
    is IllegalArgumentException -> tr("Confira os dados informados.", "Check your input.")
    else -> tr("Não foi possível concluir a operação. Tente novamente.", "Could not complete the operation. Try again.")
}

class LibraryModel(application: Application) : AndroidViewModel(application) {
    private val coverRevisions = mutableMapOf<String,Long>()
    val listArt = androidx.compose.runtime.mutableStateMapOf<String,List<Track>>()
    private val previews = kotlinx.coroutines.sync.Semaphore(2)
    suspend fun preview(list: MusicList) {
        val session = app.session ?: return
        if (listArt.containsKey(list.id) || list.size == 0) return
        previews.acquire()
        try {
            val result = app.api.contents(session,list)
            if (app.session === session && !listArt.containsKey(list.id))
                listArt[list.id] = result.playable.filter { it.cover.isNotBlank() }.distinctBy { it.cover }.take(4)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* The playlist can still be opened manually. */ }
        finally { previews.release() }
    }
    private val app = application as Aurral
    private val store = SessionStore(app)
    private val state = MutableStateFlow(Screen(busy = true))
    val screen = state.asStateFlow()
    val restoring = MutableStateFlow(true)
    private var indexing: Job? = null
    private var job: Job? = null
    private val history = ArrayDeque<Screen>()
    private val tabs = mutableMapOf<Tab, Screen>()
    private val notices = Channel<String>(Channel.BUFFERED)
    val messages = notices.receiveAsFlow()
    private val sending = MutableStateFlow(setOf<String>())
    val pending = sending.asStateFlow()
    private val sent = MutableStateFlow(setOf<String>())
    val requested = sent.asStateFlow()

    private lateinit var singlePipeline: DownloadPipeline
    private val downloads = mutableMapOf<String, Job>()

    private var batch: Job? = null
    private val storageBusy get() = app.transfers.recovering || indexing?.isActive == true || batch?.isActive == true || app.playlistSync.busy
    val saved = MutableStateFlow<Map<String,Boolean>>(emptyMap())
    private var offlineIndex: Screen? = null
    private var validated: Pair<Session,List<Pair<Track,Long>>>? = null
    private suspend fun updateGroups(session: Session) {
        offlineIndex = null
        val (known,index,entries) = withContext(Dispatchers.IO) {
            val files = Offline(app.noBackupFilesDir,session,app)
            val entries = files.list()
            val valid = entries.map { it.first }
            Triple(files.savedGroups(valid),files.index(valid),entries)
        }
        if (app.session === session) {
            saved.value = known
            app.downloaded.value = index
            validated = session to entries
            offlineIndex = null
        }
    }
    internal val center = app.center
    private var lastGroup: Screen? = null
    fun retryFailed() {
        if (storageBusy || downloads.isNotEmpty() || disconnected.value) return
        val group = lastGroup
        if (group != null && !center.fromSync) downloadAll(group)
        else center.failed().forEach { offline(it,false) }
    }
    val progress = MutableStateFlow("")
    val manualOffline = MutableStateFlow(app.api.blocked)
    fun offlineMode(on: Boolean) {
        probe?.cancel()
        manualOffline.value = on
        app.streaming.edit().putBoolean("offline",on).apply()
        app.api.blocked = on
        if (!on) app.session?.let { DownloadRecovery(app,it).schedulePending() }
        app.playlistSync.schedule()
        if (on) {
            app.lounge.reset()
            setOffline(true)
            app.api.http.dispatcher.cancelAll()
            enterOffline()
        } else reconnect()
        if (on) app.playbackSource.refresh()
    }
    val disconnected = MutableStateFlow(false)
    private val net = app.getSystemService(android.net.ConnectivityManager::class.java)
    private val callback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onLost(network: android.net.Network) { checkNetwork() }
        override fun onAvailable(network: android.net.Network) { checkNetwork() }
    }
    private var probe: Job? = null
    private fun checkNetwork() {
        viewModelScope.launch {
            probe?.cancel()
            probe = viewModelScope.launch {
                delay(350)
                val session = app.session
                if (session != null && !app.api.blocked) {
                    val lost = try { !reachable(session) } catch (_: HttpError) { return@launch }
                    if (app.session === session && !app.api.blocked) {
                        val recovered = !lost && disconnected.value && !app.api.blocked
                        val automatic = app.streaming.getBoolean("autoOffline",true)
                        val entering = lost && automatic && !disconnected.value
                        setOffline(lost && automatic)
                        if (entering) enterOffline()
                        if (recovered) {
                            tabs.remove(Tab.LIBRARY)
                            if (state.value.kind == "offline" && state.value.group < 0)
                                show(fresh(Tab.LIBRARY).copy(kind = "overview"))
                            else if (state.value.error != null) refresh()
                        }
                    }
                }
            }
        }
    }
    private suspend fun reachable(session: Session): Boolean {
        if (app.api.blocked || !app.connected(session)) return false
        return app.api.routes?.verify() ?: false
    }
    private fun setOffline(value: Boolean) {
        disconnected.value = value || app.api.blocked
        app.api.assets?.offline = disconnected.value
        if (disconnected.value) {
            if (!app.api.blocked) app.playbackSource.useSavedCopy()
        } else app.session?.let { app.listening.flush(it) }
    }
    private fun enterOffline() {
        history.clear()
        tabs.remove(Tab.LIBRARY)
        batch?.cancel()
        show(fresh(Tab.LIBRARY).copy(kind = "offline"))
    }
    fun reconnect() {
        if (app.api.blocked) return
        val session = app.session ?: return
        viewModelScope.launch {
            val ok = try { reachable(session) } catch (_: HttpError) { false }
            if (app.session === session) {
                setOffline(!ok && app.streaming.getBoolean("autoOffline",true))
                if (ok) show(fresh(Tab.LIBRARY)) else notices.send(tr("Servidor ainda indisponível.", "Server still unavailable."))
            }
        }
    }
    override fun onCleared() {
        runCatching { net?.unregisterNetworkCallback(callback) }
        app.playlistSync.foregroundBusy = null
        super.onCleared()
    }
    private fun clearNavigation() {
        offlineIndex = null
        validated = null
        indexing?.cancel()
        probe?.cancel()
        batch?.cancel()
        app.transfers.cancel()
        center.clear()
        lastGroup = null
        saved.value = emptyMap()
        progress.value = ""
        disconnected.value = false
        downloads.values.toList().forEach { it.cancel() }
        downloads.clear()
        history.clear()
        tabs.clear()
        listArt.clear()
        favoriteChanges.value = emptyMap()
        sent.value = emptySet()
        waiting.value = emptySet()
        sending.value = emptySet()
    }

    init {
        app.playlistSync.foregroundBusy = { indexing?.isActive == true || batch?.isActive == true || downloads.isNotEmpty() || state.value.session == null }
        viewModelScope.launch {
            app.playlistSync.changed.collect { revision ->
                val owner = app.session
                if (revision > 0 && owner != null) {
                    updateGroups(owner)
                    tabs.remove(Tab.LIBRARY)
                    if (state.value.kind == "offline") refresh()
                }
            }
        }
        net?.registerDefaultNetworkCallback(callback)
        viewModelScope.launch {
            app.playbackSource.networkChecks.collect { if (probe?.isActive != true) checkNetwork() }
        }
        viewModelScope.launch {
            app.api.unavailable.collect { if (!disconnected.value && probe?.isActive != true) checkNetwork() }
        }
        viewModelScope.launch {
            var ticks = 0
            while (true) {
                delay(15000L)
                if (!disconnected.value && ++ticks % 3 != 0) continue
                if (app.session != null && !app.api.blocked && probe?.isActive != true) checkNetwork()
            }
        }
        perform(Screen()) {
            val session = try { app.session ?: withContext(Dispatchers.IO) { store.read() } }
                finally { restoring.value = false }
            if (session == null) {
                // A missing session must not leave the sign-in screen locked offline.
                if (app.api.blocked) offlineMode(false)
                state.value = Screen()
            } else {
                app.session = session
                state.value = Screen(session = session, busy = true, kind = "overview")
                indexing = viewModelScope.launch {
                    try {
                        while (app.playlistSync.busy || app.transfers.busy) delay(250)
                        WidgetState.render(app)
                        Offline(app.noBackupFilesDir,session,app).migrate { i,total ->
                            progress.value = tr("Movendo músicas","Moving music")+" · $i/$total"
                        }
                        updateGroups(session)
                        val current = state.value
                        if (current.kind=="offline" && !current.busy && current.tracks.any { it.key !in app.downloaded.value })
                            refresh(current)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        notices.trySend(tr("Não foi possível atualizar todos os arquivos.", "Some files could not be updated."))
                    } finally { progress.value = "" }
                }
                val automatic = app.streaming.getBoolean("autoOffline",true)
                val online = coroutineScope {
                    val check = async { reachable(session) }
                    // A server timeout must not block access to a saved library.
                    if (!automatic) return@coroutineScope check.await()
                    kotlinx.coroutines.withTimeoutOrNull(700) { check.await() } ?: run {
                        setOffline(true)
                        state.value = Screen(session=session,kind="offline",busy=true)
                        load()
                        check.await().also { connected ->
                            if (connected) state.value = Screen(session=session,kind="overview",busy=true)
                        }
                    }
                }
                setOffline(!online && automatic)
                if (disconnected.value) {
                    if (state.value.kind!="offline") {
                        state.value = Screen(session = session, kind = "offline",busy=true)
                        load()
                    }
                    if (!app.api.blocked) notices.send(tr("Servidor indisponível. Mostrando músicas offline.", "Server unavailable. Showing offline music."))
                    return@perform
                }
                load()
            }
        }
    }

    private fun perform(start: Screen, action: suspend () -> Unit) {
        job?.cancel()
        state.value = start.copy(busy = true, error = null)
        job = viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (probe?.isActive != true && app.session != null && error is IOException && (error !is HttpError || error.status >= 500)) checkNetwork()
                if (error is HttpError && error.status == 401 && app.session != null) {
                    clearNavigation()
                    synchronized(app) { app.session = null }
                    WidgetState.update(app,null)
                    withContext(Dispatchers.IO) { store.clear() }
                    state.value = Screen(error = tr("Sessão expirada. Conecte-se de novo.", "Session expired. Sign in again."))
                } else state.value = state.value.copy(busy = false, error = message(error))
            }
        }
    }

    fun connect(address: String, routeIp: String) = perform(Screen()) {
        val base = serverUrl(address)
        val server = try {
            app.api.bootstrap(base, routeIp.trim().ifEmpty { null })
        } catch (error: HttpError) {
            if (error.status !in listOf(401, 403, 404)) throw error
            state.value = Screen(error = tr("A API de conexão respondeu HTTP ${error.status}. Confira o endereço e as regras do proxy.", "Connection API returned HTTP ${error.status}. Check the address and proxy rules."))
            return@perform
        }
        state.value = Screen(server = server)
    }

    fun localAccess() {
        val server = state.value.server ?: return
        val username = server.localUsername ?: return
        perform(state.value) {
            val session = Session(server.url, username, null, server.routeIp)
            app.api.verify(session)
            openLibrary(session)
        }
    }

    private suspend fun openLibrary(session: Session) {
        withContext(Dispatchers.IO) { store.save(session) }
        app.session = session
        setOffline(false)
        updateGroups(session)
        state.value = Screen(session = session, busy = true, kind = "overview")
        load()
    }

    fun back() {
        job?.cancel()
        state.value = Screen()
    }

    fun signIn(username: String, secret: String, pairing: Boolean) {
        val server = state.value.server ?: return
        perform(state.value) {
            val session = if (pairing) app.api.pair(server, secret)
                else app.api.login(server, username, secret)
            openLibrary(session)
        }
    }

    fun signOut() {
        val previous = app.session ?: return
        val wasBlocked = app.api.blocked
        manualOffline.value = false
        app.streaming.edit().remove("offline").apply()
        val assets = app.api.assets
        viewModelScope.launch(Dispatchers.IO) { Offline(app.noBackupFilesDir,previous,app).clear(); assets?.clear() }
        clearNavigation()
        synchronized(app) { app.session = null }
        app.api.blocked = false
        app.jumpy.reset()
        WidgetState.update(app,null)
        perform(Screen()) {
            withContext(Dispatchers.IO) { store.clear() }
            state.value = Screen()
        }
        viewModelScope.launch {
            try { if (!wasBlocked) app.api.logout(previous) } catch (_: IOException) { /* Already signed out locally. */ }
            catch (_: org.json.JSONException) { /* No local credentials remain. */ }
        }
    }

    private fun fresh(tab: Tab = state.value.tab) = Screen(session = app.session, tab = tab)

    private fun show(screen: Screen, typing: Boolean = false) {
        perform(screen) {
            if (typing && screen.kind != "offline" && screen.query.isNotBlank()) delay(300)
            load()
        }
    }

    private fun restore(screen: Screen) {
        job?.cancel()
        if (screen.busy) refresh(screen) else state.value = screen
    }

    fun select(tab: Tab, query: String? = null) {
        val root = history.firstOrNull() ?: state.value
        tabs[root.tab] = root
        history.clear()
        if (query != null) show(fresh(tab).copy(query = query))
        else tabs[tab]?.let(::restore) ?: show(if (tab == Tab.LIBRARY) fresh(tab).copy(kind = "overview") else fresh(tab))
    }

    fun findAlbum(title: String) {
        val root = history.firstOrNull() ?: state.value
        tabs[root.tab] = root
        history.clear()
        show(fresh(Tab.LIBRARY).copy(kind = "albums", query = title))
    }

    fun profile() {
        if (state.value.kind == "profile") return
        history.addLast(state.value)
        job?.cancel()
        state.value = fresh().copy(kind = "profile")
    }

    fun showDownloads() {
        val root = history.firstOrNull() ?: state.value
        tabs[root.tab] = root
        history.clear()
        show(fresh(Tab.LIBRARY).copy(kind = "offline"))
    }

    fun openCredit(song: Track, artist: String? = null) {
        val session = app.session ?: return
        history.addLast(state.value)
        val target = fresh(Tab.LIBRARY)
        perform(target) {
            if (artist != null) {
                val local = secondary { app.api.searchResults(session, artist, true) }
                val card = local?.artists?.firstOrNull { it.title.equals(artist, true) }
                    ?: secondary { app.api.library(session, artist, kind = "artists") }?.cards
                        ?.firstOrNull { it.title.equals(artist,true) }
                if (card != null) {
                    state.value = target.copy(parent = card, kind = "albums", busy = true)
                    load()
                } else {
                    loadCatalogArtist(session, target, artist, local)
                }
            } else {
                val album = if (song.albumId > 0) CardItem(song.albumId, song.album.ifBlank { song.title }, song.artist)
                else {
                    val term = song.album.ifBlank { song.title }
                    val matches = secondary { app.api.searchResults(session, term, true) }
                    matches?.albums?.singleOrNull { it.title.equals(term, true) &&
                        (it.subtitle.equals(song.artist,true) || song.artistNames().any { name -> it.subtitle.equals(name,true) }) }
                        ?: matches?.tracks?.firstOrNull { it.title.equals(song.title,true) && it.artist.equals(song.artist,true) &&
                            (song.album.isBlank() || it.album.equals(song.album,true)) }
                            ?.let { CardItem(it.albumId, it.album, it.artist) }
                }
                state.value = if (album != null) target.copy(parent = album, busy = true)
                    else fresh(Tab.SEARCH).copy(query = song.album.ifBlank { song.title }, busy = true)
                load()
            }
        }
    }

    fun open(item: CardItem) {
        history.addLast(state.value)
        show(fresh().copy(kind = if (item.artist) "albums" else "tracks", parent = item))
    }

    fun openList(list: MusicList) {
        history.addLast(state.value)
        show(fresh().copy(kind = "lists", mix = list))
    }

    fun up() {
        history.removeLastOrNull()?.let(::restore)
    }

    fun refresh(screen: Screen = state.value) {
        if (screen.kind=="offline" && screen.session!=null && offlineIndex!=null && !storageBusy) {
            indexing = viewModelScope.launch {
                try {
                    updateGroups(screen.session)
                    if (state.value===screen) show(screen)
                } catch (e: IOException) {
                    notices.trySend(tr("Erro ao verificar arquivos.","Could not check files."))
                }
            }
            return
        }
        offlineIndex = null
        show(fresh(screen.tab).copy(
        availability=screen.availability, includeEmpty=screen.includeEmpty, parent = screen.parent, mix = screen.mix, genre = screen.genre, sort = screen.sort, group = screen.group, kind = screen.kind, query = screen.query, favorites = screen.favorites))
    }

    fun availability(value: Availability) = show(fresh(Tab.SEARCH).copy(query=state.value.query,availability=value))

    fun search(query: String) = show(fresh().copy(query = query, availability=state.value.availability, includeEmpty=state.value.includeEmpty, genre = state.value.genre, sort = state.value.sort, group = state.value.group, kind = state.value.kind,
        favorites = state.value.favorites), typing = true)

    fun filter(kind: String, favorites: Boolean) =
        show(fresh().copy(query = if (kind == "offline" || kind == "overview") "" else state.value.query, favorites = favorites, kind = kind))
    fun browseAlbums(genre: String = "", sort: String = "") {
        show(fresh(Tab.LIBRARY).copy(kind = "albums", genre = genre, sort = sort))
    }

    fun toggleCached() = show(fresh(Tab.LIBRARY).copy(kind="offline",includeEmpty=!state.value.includeEmpty))
    private suspend fun snapshot(page: Screen) = withContext(Dispatchers.IO) {
        val session = page.session ?: return@withContext
        if(app.session===session) runCatching { Offline(app.noBackupFilesDir,session,app).rememberCollection(page) }
    }

    fun chooseGroup(index: Int) = show(fresh().copy(kind = "offline",group = index, includeEmpty=state.value.includeEmpty))

    fun more() {
        val current = state.value
        if (!current.busy && current.next != null) perform(current) { load() }
    }

    private suspend fun loadCatalogArtist(session: Session, target: Screen, artist: String, local: Results?) {
        val catalog = secondary { app.api.searchResults(session, artist, false) }
        state.value = target.copy(parent = CardItem(0, artist, artist = true), kind = "artistCatalog", busy = false,
            cards = local?.albums.orEmpty().filter { it.subtitle.equals(artist, true) },
            tracks = (local?.tracks.orEmpty() + catalog?.tracks.orEmpty())
                .filter { it.artistNames().any { name -> name.equals(artist, true) } }.distinctBy { it.id },
            catalog = Results(releases = catalog?.releases.orEmpty().filter { it.artist.equals(artist, true) }),
            error = if (local == null && catalog == null) tr("Artista indisponível.", "Artist unavailable.") else null)
    }

    private suspend fun load() {
        val current = state.value
        val session = current.session ?: return
        if (current.kind == "artistCatalog" && current.parent != null) {
            val artist = current.parent.title
            loadCatalogArtist(session, current, artist, secondary { app.api.searchResults(session, artist, true) })
            return
        }
        if (current.tab == Tab.ACTIVITY) {
            state.value = current.copy(busy = false)
            return
        }
        if (current.kind == "offline") {
            val valid = validated?.takeIf { it.first === session }?.second
            val index = offlineIndex?.takeIf { it.session === session && it.includeEmpty == current.includeEmpty }
                ?: withContext(Dispatchers.IO) {
                    // Read the saved descriptors. Background repair and playback check the actual content URIs.
                    val files = Offline(app.noBackupFilesDir,session)
                    val all = valid ?: files.list()
                    val songs = all.map { app.listening.display(session,it.first) }
                    Screen(session=session,tracks=songs,groups=files.cachedGroups(songs,current.includeEmpty),
                        savedDates=files.savedDates(songs),bytes=all.sumOf { it.second },includeEmpty=current.includeEmpty)
                }.also { if(valid===validated?.second) offlineIndex = it }
            val group = current.group.takeIf { it in index.groups.indices } ?: -1
            val selected = index.groups.getOrNull(group)
            val songs = selected?.tracks ?: index.tracks
            val matches = if (current.query.isBlank()) songs else withContext(Dispatchers.Default) {
                val query = MusicQuery(current.query)
                songs.filter { query.matches(it) }
            }
            state.value = current.copy(busy=false,tracks=matches,groups=index.groups,group=group,
                entries=selected?.entries.orEmpty(),savedDates=index.savedDates,bytes=index.bytes)
            return
        }
        if (current.kind == "overview") {
            state.value = current.copy(busy = false, overview = app.api.overview(session))
            return
        }
        if (current.kind == "lists") {
            state.value = if (current.mix == null) {
                val lists = app.api.lists(session).map { it.copy(revision = coverRevisions[it.id] ?: it.revision) }.filter { it.name.contains(current.query.trim(), true) }
                current.copy(busy = false, lists = lists)
            } else {
                val result = app.api.contents(session, current.mix)
                val copies = withContext(Dispatchers.IO) {
                    LocalCopies(Offline(app.noBackupFilesDir, session, app).list().map { it.first })
                }
                result.playable.forEach {
                    val alias = copies.find(it)?.key ?: it.id.takeIf { id -> id > 0 }?.toString()
                    if (alias != null) app.playlistAliases[it.stream(session.url).toString()] = alias
                }
                listArt[current.mix.id] = result.playable.distinctBy { it.cover }.take(4)
                val starred = if (result.playable.any { it.favoriteKey != null }) secondary {
                    val ids = app.api.request(session.url.resolve("api/library/favorites")!!, session.token,
                        routeIp = session.routeIp).optJSONArray("songIds")
                    (0 until (ids?.length() ?: 0)).map { ids!!.optString(it) }.toSet()
                } else null
                val tracks = if (starred == null) result.playable else result.playable.map { it.copy(favorite = it.favoriteKey in starred) }
                current.copy(busy = false, tracks = tracks, entries = result.entries, unavailable = result.unavailable)
            }
            if (current.mix!=null) snapshot(state.value)
            return
        }
        if (current.parent == null && current.tab == Tab.DISCOVER) {
            return coroutineScope {
                val personal = async { secondary { app.api.browseLists(session,true) }.orEmpty() }
                val editorial = async { secondary { app.api.browseLists(session,false) }.orEmpty() }
                val picks = async { secondary { app.api.discovery(session) } }
                val rails = secondary { app.api.home(session) }.orEmpty()
                state.value = current.copy(shelves = rails)
                val results = picks.await()
                state.value = state.value.copy(picks=results.orEmpty(),made=personal.await())
                state.value = state.value.copy(busy = false, editorial=editorial.await(),
                    error = if (results == null) tr("Recomendações indisponíveis.", "Recommendations unavailable.") else null)
            }
        }
        if (current.parent == null && current.tab == Tab.SEARCH) {
            val term = current.query.trim()
            if (term.isEmpty()) {
                state.value = current.copy(busy = false)
                return
            }
            state.value = app.searchMusic(session,current,disconnected.value)
            return
        }
        val page = app.api.library(session, current.query, current.next ?: 1,
            current.favorites, current.kind, current.parent, current.genre, current.sort)
        state.value = state.value.copy(
            busy = current.parent?.artist==false && page.hasMore,
            parent = current.parent?.let { if (!it.artist && it.groupId.isBlank()) it.copy(groupId=page.album?.groupId.orEmpty()) else it },
            tracks = (state.value.tracks + page.tracks).distinctBy { it.id },
            entries = current.entries + page.entries,
            cards = (current.cards + page.cards).distinctBy { it.id },
            next = if (page.hasMore) page.number + 1 else null
        )
        if(current.parent?.artist==false) {
            if(page.hasMore && page.number==(current.next ?: 1)) {
                load()
            } else {
                val loaded=state.value
                val result=secondary { app.api.completeAlbum(session,loaded) }
                if(result!=null) state.compareAndSet(loaded,result)
                snapshot(state.value)
            }
        }
    }

    private suspend fun <T> secondary(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is HttpError && e.status == 401) throw e
        null
    }

    private fun submit(key: String, action: suspend (Session) -> String?) {
        val session = app.session ?: return
        if (key in sending.value) return
        sending.value += key
        viewModelScope.launch {
            try {
                val info = action(session)
                if (info != null && app.session === session) notices.send(info)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (app.session === session) notices.send(message(e))
            } finally {
                if (app.session === session) sending.value -= key
            }
        }
    }

    val waiting = MutableStateFlow<Set<String>>(emptySet())

    suspend fun refreshRequests(owner: Session) {
        val before = waiting.value
        val active = mutableSetOf<String>()
        var offset = 0
        try {
            do {
                val page = app.api.activity(owner,Feed.QUEUE,offset,false)
                page.rows.filter { it.status in activeRequests }.forEach { active += requestKey(it.title,it.artist) }
                offset += PAGE
            } while (page.hasNext && offset < page.total)
            if (app.session === owner) waiting.value = active + (waiting.value - before)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Keep successful submissions if the activity feed is unavailable. */ }
    }

    private fun markQueued(owner: Session, row: PlaylistEntry, response: org.json.JSONObject) {
        if (app.session === owner && (response.optBoolean("success") || response.optBoolean("reused") ||
            response.optBoolean("alreadyOwned"))) waiting.value += row.requestKey
    }

    fun requestMissing(page:Screen) = submit("collection-request") { session ->
        var queued=0
        var existing=0
        var failed=0
        for(row in page.missingTracks()) {
            if(app.session!==session) return@submit null
            if (row.queued || row.requestKey in waiting.value || row.requestKey in sending.value) continue
            try {
                val result=app.api.requestOne(session,row,page.parent?.title.orEmpty(),if(page.parent!=null) row.id.toLongOrNull() else null)
                markQueued(session,row,result)
                when {
                    result.optBoolean("alreadyOwned") || result.optBoolean("reused") -> existing++
                    result.optBoolean("success") -> queued++
                    else -> failed++
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                if(e is HttpError && e.status in listOf(401,403,429)) throw e
                failed++
            }
        }
        tr("$queued solicitadas · $existing existentes · $failed falhas","$queued requested · $existing existing · $failed failed")
    }

    fun requestSong(row:PlaylistEntry,album:String,trackId:Long?) = submit(row.requestKey) { session ->
        if (row.queued || row.requestKey in waiting.value || "collection-request" in sending.value) return@submit null
        val response=app.api.requestOne(session,row,album,trackId)
        markQueued(session,row,response)
        when {
            response.optBoolean("alreadyOwned") -> tr("Já está na biblioteca.","Already in your library.")
            response.optBoolean("reused") -> tr("Já está na fila.","Already queued.")
            response.optBoolean("success") -> tr("Faixa solicitada","Track requested")+" · "+row.title
            else -> throw IOException()
        }
    }

    val favoriteChanges = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    fun favorite(track: Track) {
        val key = track.favoriteKey ?: return
        submit(key) { session ->
            val add = !track.favorite
            app.listening.favorite(session,track,add)
            if (app.session !== session) return@submit null
            reflectFavorite(key,add)
            null
        }
    }

    internal fun reflectFavorite(key:String,add:Boolean) {
            offlineIndex = null
            favoriteChanges.value += key to add
            // Requery saved views when returning to them, especially filtered favorites.
            tabs.remove(Tab.LIBRARY)
            for (i in history.indices) history[i] = history[i].copy(busy = true)
            val current = state.value
            state.value = current.copy(tracks = current.tracks.mapNotNull {
                when {
                    it.favoriteKey != key -> it
                    !add && current.favorites -> null
                    else -> it.copy(favorite = add)
                }
            })
            if (!add && current.favorites && current.next != null) refresh()
    }

    fun offline(track: Track, remove: Boolean) {
        val session = app.session ?: return
        if (storageBusy) return
        val kbps = downloadQuality
        val key = "save:" + track.key
        downloads[key]?.let { it.cancel(); return }
        if (downloads.isEmpty()) singlePipeline = DownloadPipeline(storage,kbps != null)
        if (!remove) {
            if (downloads.isEmpty()) center.clear()
            lastGroup = null
            center.set(track,Stage.Pending)
        }
        sending.value += key
        val task = (if (remove) viewModelScope else app.transfers.scope).launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val files = Offline(app.noBackupFilesDir,session,app)
                if (remove) withContext(Dispatchers.IO) {
                    val copy = LocalCopies(files.list().map { it.first }).find(track) ?: return@withContext
                    files.remove(copy)
                    app.api.assets?.unpin(copy,files.list().map { it.first })
                }
                else {
                    singlePipeline.forSong(track) {
                        val copy = withContext(Dispatchers.IO) { LocalCopies(files.list().map { it.first }).find(track) }
                        if (copy == null) {
                            DownloadRecovery(app,session).protect(listOf(track),kbps,single=true) {
                                center.save(singlePipeline,files,app,session,track,kbps)
                                withContext(Dispatchers.IO) { files.keepSingle(track) }
                                center.set(track,Stage.Done)
                            }
                        } else {
                            center.set(track,Stage.Existing)
                            withContext(Dispatchers.IO) { files.keepSingle(copy) }
                        }
                        app.api.assets?.pin(copy ?: track)
                    }
                }
                if (app.session === session) {
                    withContext(kotlinx.coroutines.NonCancellable) { updateGroups(session) }
                    if (tabs[Tab.LIBRARY]?.kind == "offline") tabs.remove(Tab.LIBRARY)
                    if (state.value.kind == "offline") refresh()
                    notices.trySend(if (remove) tr("Cópia local removida.", "Local copy removed.") else tr("Disponível offline · ", "Available offline · ") + track.title)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (!remove && app.session === session) center.set(track,Stage.Failed)
                if (app.session === session) notices.trySend(tr("Falha ao salvar ou remover. Confira a conexão e o espaço livre.", "Could not save or remove. Check connection and free space."))
            } finally {
                if (app.session === session) {
                    sending.value -= key
                    downloads.remove(key)
                    center.finish(track)
                }
            }
        }
        downloads[key] = task
        if (!remove) app.transfers.watch(task)
        task.start()
    }

    private val storage = app.getSharedPreferences("storage",0)
    val compact = MutableStateFlow(storage.getBoolean("compact",false))
    val quality = MutableStateFlow(storage.getInt("kbps",96).takeIf { it in downloadRates } ?: 96)
    private val downloadQuality get() = quality.value.takeIf { compact.value }

    fun setQuality(kbps: Int) {
        require(kbps in downloadRates)
        quality.value = kbps
        storage.edit().putInt("kbps",kbps).apply()
    }

    fun setCompact(value: Boolean) {
        compact.value = value
        storage.edit().putBoolean("compact",value).apply()
    }

    val compressionReport = MutableStateFlow("")
    fun changeQuality(track:Track,rate:Int?,local:Boolean) {
        val session=app.session ?: return
        if(storageBusy || downloads.isNotEmpty()) {
            notices.trySend(tr("Aguarde os downloads.","Wait for downloads to finish."))
            return
        }
        batch=viewModelScope.launch {
            progress.value=tr("Alterando qualidade","Changing quality")+" · "+track.title
            try {
                val files=Offline(app.noBackupFilesDir,session,app)
                val song=withContext(Dispatchers.IO) {
                    val songs=files.list().map { it.first }
                    requireNotNull(LocalCopies(songs).find(track))
                }
                if(local) {
                    var reason=Skip.CODEC
                    if(files.compress(song,requireNotNull(rate)){reason=it}<=0) {
                        notices.send(reason.label)
                        return@launch
                    }
                } else files.download(app.api,session,song,rate,replace=true)
                notices.send(tr("Qualidade atualizada","Quality updated")+" · "+song.title)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { notices.send(tr("Falha ao alterar a qualidade.","Could not change audio quality.")) }
            finally {
                progress.value=""
                if(app.session===session) {
                    withContext(kotlinx.coroutines.NonCancellable) { updateGroups(session) }
                    if(state.value.kind=="offline") refresh()
                }
            }
        }
    }

    fun compressDownloads() {
        val session = app.session ?: return
        if (storageBusy || downloads.isNotEmpty()) {
            notices.trySend(tr("Aguarde os downloads em andamento.", "Wait for current downloads to finish."))
            return
        }
        batch = viewModelScope.launch {
            val files = Offline(app.noBackupFilesDir,session,app)
            val kbps = quality.value
            var savedBytes = 0L
            var changed = 0
            val skipped = mutableMapOf<Skip,Int>()
            try {
                val songs = withContext(Dispatchers.IO) { files.list() }
                var finished = 0
                val pipeline = DownloadPipeline(storage.encoderCount(),null)
                progress.value = tr("Compactando","Compressing")+" · 0/${songs.size}"
                pipeline.run(songs.map { it.first }) { song ->
                    var reason: Skip? = null
                    val bytes = try { center.encode(app) { files.compress(song,kbps) { reason = it } } }
                    catch(e:CancellationException) { throw e }
                    catch(_:Exception) { reason = Skip.CHECK; 0L }
                    // Merge each worker's result on the main dispatcher.
                    reason?.let { skipped[it] = (skipped[it] ?: 0) + 1 }
                    if (bytes > 0) {
                        savedBytes += bytes
                        changed++
                    }
                    progress.value = tr("Compactando","Compressing")+" · ${++finished}/${songs.size}"
                }
                val space = android.text.format.Formatter.formatShortFileSize(app,savedBytes)
                compressionReport.value = (listOf(tr("Compactadas $changed de ${songs.size} · $space liberados", "Compressed $changed of ${songs.size} · $space freed")) +
                    skipped.map { (why,n) -> "$n · ${why.label}" }).joinToString("\n")
            } finally {
                if (app.session === session) {
                    progress.value = ""
                    tabs.remove(Tab.LIBRARY)
                    if (state.value.kind == "offline") refresh()
                }
            }
        }
    }

    internal val review = MutableStateFlow<MatchReview?>(null)
    private suspend fun chooseMatch(title: String, choices: List<String>): Int {
        val prompt = MatchReview(title, choices)
        review.value = prompt
        return try { prompt.result.await() } finally { review.compareAndSet(prompt,null) }
    }

    fun scanMusic(tree:android.net.Uri?) {
        val session=app.session ?: return
        if (storageBusy || downloads.isNotEmpty()) {
            notices.trySend(tr("Aguarde os downloads.","Wait for downloads to finish."))
            return
        }
        batch=viewModelScope.launch {
            progress.value=tr("Lendo pasta","Reading folder")
            try {
                notices.send(scanFolder(app,session,tree,::chooseMatch) { progress.value=it })
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { notices.send(message(e)) }
            finally {
                if(app.session===session) {
                    progress.value=""
                    withContext(kotlinx.coroutines.NonCancellable) { updateGroups(session) }
                    tabs.remove(Tab.LIBRARY)
                    if(state.value.kind=="offline" || state.value.parent!=null) refresh()
                }
            }
        }
    }

    fun checkMovedFiles() {
        val session=app.session ?: return
        if(storageBusy || downloads.isNotEmpty()) return
        viewModelScope.launch {
            val fixed=withContext(Dispatchers.IO) { runCatching { Offline(app.noBackupFilesDir,session,app).repair() }.getOrDefault(false) }
            if(fixed && app.session===session) {
                updateGroups(session)
                if(state.value.kind=="offline") refresh()
            }
        }
    }

    fun moveDownloads() {
        val session=app.session ?: return
        if (storageBusy || downloads.isNotEmpty()) {
            notices.trySend(tr("Aguarde os downloads.","Wait for downloads to finish."))
            return
        }
        batch=viewModelScope.launch {
            val files=Offline(app.noBackupFilesDir,session,app)
            var moved=0
            var failed=0
            try {
                val songs=withContext(Dispatchers.IO) { files.list() }
                songs.forEachIndexed { index,(song,_) ->
                    progress.value=tr("Movendo","Moving")+" · "+(index+1)+"/"+songs.size+" · "+song.title
                    try { if (files.move(song)) moved++ }
                    catch(e:CancellationException) { throw e }
                    catch(_:Exception) { failed++ }
                }
                notices.send(tr("$moved movidas · $failed falhas","$moved moved · $failed failed"))
            } finally {
                progress.value=""
                if (app.session===session) withContext(kotlinx.coroutines.NonCancellable) { updateGroups(session) }
            }
        }
    }

    fun cancelBatch() { batch?.cancel() }

    fun deleteGroup(key: String) {
        if (storageBusy || downloads.isNotEmpty()) return
        val session = app.session ?: return
        app.playlistSync.forget(session,key)
        val assets = app.api.assets
        batch = viewModelScope.launch {
            try {
                progress.value = tr("Removendo cópia local…", "Removing local copy…")
                withContext(Dispatchers.IO) {
                    val files = Offline(app.noBackupFilesDir,session,app)
                    val removed = files.removeGroup(key)
                    val others = files.list().map { it.first }
                    removed.forEach { assets?.unpin(it,others) }
                }
                notices.send(tr("Download removido. Faixas compartilhadas foram mantidas.", "Download removed. Shared tracks were kept."))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notices.send(tr("Falha ao remover a coleção.", "Could not remove the collection.")) }
            finally {
                if (app.session === session) {
                    progress.value = ""
                    updateGroups(session)
                    tabs.remove(Tab.LIBRARY)
                    if (state.value.kind == "offline") chooseGroup(-1)
                }
            }
        }
    }

    fun downloadAll(page: Screen = state.value) {
        if (storageBusy || downloads.isNotEmpty()) return
        val session = page.session ?: return
        val title = page.mix?.name ?: page.parent?.title ?: return
        center.clear()
        lastGroup = page
        val id = page.mix?.let { "list:" + it.id } ?: "album:" + page.parent?.id
        val files = Offline(app.noBackupFilesDir,session,app)
        batch = app.transfers.scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val kbps = downloadQuality
                progress.value = tr("Preparando ", "Preparing ") + title
                val songs = page.tracks.toMutableList()
                val entries = page.entries.toMutableList()
                var next = page.next
                while (next != null && page.parent != null) {
                    val more = app.api.library(session,"",next,parent = page.parent)
                    songs.addAll(more.tracks)
                    entries.addAll(more.entries)
                    next = if (more.hasMore && more.number >= next) more.number + 1 else null
                }
                snapshot(page.copy(tracks=songs,entries=entries))
                val unique = withContext(Dispatchers.IO) {
                    files.planGroup(id,title,songs,page.parent?.releaseType.orEmpty())
                }
                var failed = page.unavailable
                val prefs = app.getSharedPreferences("storage",0)
                val pipeline = DownloadPipeline(prefs,kbps != null)
                center.existing.intValue = songs.distinctBy { it.key }.size - unique.size
                unique.forEach { center.set(it,Stage.Pending) }
                var completed = 0
                progress.value = "$title · 0/${unique.size}"
                DownloadRecovery(app,session).protect(unique,kbps) {
                    pipeline.run(unique) { song ->
                        try {
                            center.save(pipeline,files,app,session,song,kbps)
                            val item = withContext(Dispatchers.IO) { files.index(listOf(song)) }
                            if (app.session === session) app.downloaded.value += item
                            center.set(song,Stage.Done)
                            app.api.assets?.pin(song)
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) {
                            failed++
                            center.set(song,Stage.Failed)
                        } finally {
                            progress.value = "$title · ${++completed}/${unique.size}"
                        }
                    }
                }
                notices.trySend(if (failed == 0) tr("Disponível offline · $title", "Available offline · $title") else tr("$title · $failed indisponíveis. Tente baixar novamente.", "$title · $failed unavailable. Try downloading again."))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notices.trySend(message(e)) }
            finally {
                if (app.session === session) {
                    center.finish()
                    progress.value = ""
                    withContext(kotlinx.coroutines.NonCancellable) { updateGroups(session) }
                    if (tabs[Tab.LIBRARY]?.kind == "offline") tabs.remove(Tab.LIBRARY)
                    if (state.value.kind == "offline") refresh()
                }
            }
        }
        app.transfers.watch(requireNotNull(batch))
        batch?.start()
    }

    fun playlistChanged(updated: MusicList? = null, removed: Boolean = false) {
        for (i in history.indices) if (history[i].kind == "lists") history[i] = history[i].copy(busy = true)
        val page = state.value
        val owner = page.session
        if (owner != null && page.mix != null) {
            val key = digest("list:" + page.mix.id)
            if (removed) app.playlistSync.forget(owner,key)
            else if (key in app.playlistSync.selected.value) app.playlistSync.keep(owner,updated ?: page.mix)
        }
        if (removed) up()
        else if (page.kind == "lists") {
            val edited = updated?.copy(revision = System.currentTimeMillis())
            if (edited != null) coverRevisions[edited.id] = edited.revision
            refresh(page.copy(mix = edited ?: page.mix))
        }
        listArt.clear()
        if (tabs[Tab.LIBRARY]?.kind == "lists") tabs.remove(Tab.LIBRARY)
    }

    fun request(release: Release) {
        if (release.mbid in sent.value) return
        submit(release.mbid) { session ->
            val queued = app.api.requestAlbum(session, release)
            if (app.session === session) sent.value += release.mbid
            if (queued) tr("Álbum adicionado à fila do servidor.", "Album added to server queue.") else tr("Pedido salvo no servidor, sem download na fila.", "Request saved without queuing a download.")
        }
    }
}
