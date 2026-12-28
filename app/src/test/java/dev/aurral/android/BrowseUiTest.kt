package dev.aurral.android

import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.mockwebserver.*
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Aurral::class, qualifiers = "w390dp-h840dp")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class BrowseUiTest {
    @get:Rule val ui = createComposeRule()
    private val previewRequests = AtomicInteger()
    private val streamingRates = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val artistLookups = AtomicInteger()
    private val requests = AtomicInteger()
    private lateinit var model: LibraryModel
    @Volatile private var unavailable = false
    private val server = MockWebServer()
    private var ws: MockResponse? = null
    private lateinit var player: ExoPlayer

    @Before fun setup() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                if (unavailable) return MockResponse().setResponseCode(503)
                if (url.encodedPath == "/api/library/stream/2/8") streamingRates.add(url.queryParameter("maxBitRate") ?: "raw")
                if (url.encodedPath == "/ws") return ws ?: MockResponse().setResponseCode(404)
                if (url.encodedPath == "/api/playlists/jobs/f") previewRequests.incrementAndGet()
                if (url.encodedPath == "/api/search/unified" && url.queryParameter("q") == "Grupo Verde") artistLookups.incrementAndGet()
                val body = when (url.encodedPath) {
                    "/api/people" -> """{"people":[{"username":"Lia","nowPlaying":{"title":"Sol","artist":"Lua"}}]}"""
                    "/api/library/tracks" -> """[{"trackName":"Flor"},{"trackName":"Folha"}]"""
                    "/api/library/downloads/track" -> {
                        assertEquals("Folha",org.json.JSONObject(request.body.readUtf8()).getString("trackName"))
                        requests.incrementAndGet()
                        """{"success":true}"""
                    }
                    "/api/lounge" -> """{"lounges":[{"id":"room1","hostName":"Bob","listenerCount":1}]}"""
                    "/api/lounge/room1/join" -> """{"lounge":{"id":"room1","hostName":"Bob","queue":[],"playback":{"isPlaying":false,"positionMs":3000,"currentTrack":{"entryId":"entry1","title":"Jam track","artist":"Band","durationMs":120000}}}}"""
                    "/api/lounge/time" -> """{"serverTimeMs":100000}"""
                    "/api/lounge/room1/leave" -> """{"ok":true}"""
                    "/api/playlists/status" -> """{"staticPlaylists":[{"id":"p","name":"Azul","ownerUserId":7}],
                        "flows":[{"id":"f","name":"Meu Flow","recordHistory":false}]}"""
                    "/api/playlists/flows/f" -> {
                        val payload = org.json.JSONObject(request.body.readUtf8())
                        if (request.method == "PUT" && payload.optInt("size")==35 &&
                            payload.getJSONObject("mix").optInt("discover")==15) requests.incrementAndGet()
                        """{"success":true}"""
                    }
                    "/api/playlists/jobs/p" -> """[{"id":"first","trackName":"Rain","status":"done"},
                        {"id":"waiting","trackName":"Sun","status":"pending"}]"""
                    "/api/playlists/static-playlists/p/tracks/first" -> {
                        if (request.method == "DELETE") requests.incrementAndGet()
                        """{"success":true}"""
                    }
                    "/api/playlists/jobs/f" -> """[{"id":"j","trackName":"Chuva","artistName":"Lua","status":"done"},
                        {"id":"l","trackName":"Brisa","status":"pending"}]"""
                    "/api/playlists/static-playlists", "/api/playlists/static-playlists/p/tracks", "/api/playlists/jobs/v/approve" -> {
                        requests.incrementAndGet()
                        """{"success":true}"""
                    }
                    "/api/requests/page" -> if (requests.get() > 0) """{"items":[]}""" else
                        """{"items":[{"jobId":"v","trackName":"Versão 1","status":"blocked","canReview":true},
                            {"jobId":"w","trackName":"Versão 2","status":"blocked","canReview":false}]}"""
                    "/api/play-events" -> """{"events":[{"title":"Outra","artist":"Céu","playedAt":1734000000000}]}"""
                    "/api/lyrics" -> """{"lyrics":{"synced":true,"lines":[{"start":0,"value":"Um novo dia"}]}}"""
                    "/api/playlists/stream/j" -> return MockResponse().setHeader("Content-Type","audio/mpeg").setBody("music")
                    "/api/library/albums/2/cover" -> return MockResponse().setHeader("Content-Type","image/jpeg").setBody("cover")
                    "/api/library/radio" -> """{"tracks":[{"libraryTrackId":9,"libraryAlbumId":2,"title":"Farol","artist":"Sol"}]}"""
                    "/api/library/stream/2/8" -> return MockResponse().setHeader("Content-Type", "audio/mpeg").setBody("abcdef")
                    "/api/auth/me" -> """{"user":{"username":"ana","id":7}}"""
                    "/api/library" -> """{"page":1,"hasMore":false,"artists":[{"id":1,"name":"Banda Azul"}],
                        "albums":[{"id":2,"artistId":1,"title":"Maré"}],
                        "tracks":[{"id":8,"title":"Onda","identityKey":"abc","userFavorite":false,"available":true,
                        "files":[{"available":true,"albumId":2}]}]}"""
                    "/api/library/favorites" -> """{"changedIds":["song:abc"]}"""
                    "/api/people/pool-stats" -> """{"pool":{"genres":[{"key":"rock","share":0.25}],
                        "artists":{"percentiles":[{"p":30,"listeners":20}],"buckets":[{"min":0,"max":null,"share":1}]}}}"""
                    "/api/people/ana" -> """{"topPlays":{"artists":[{"name":"Sol","plays":4}],"albums":[],
                        "tracks":[{"title":"${url.queryParameter("range")}","artist":"Sol","plays":4}],
                        "stats":{"plays":4,"minutes":12,"artists":1,"uniqueTracks":2,
                            "genres":[{"name":"Rock","key":"rock","share":0.5}],"decades":[{"decade":2010,"share":1}],
                            "obscurity":{"medianListeners":20},"heatmap":${List(168) { if (it == 35) 4 else 0 }}}}}"""
                    "/api/library/home" -> """{"genres":[{"name":"Jazz","tracks":4}],"trackTotal":4,"rails":{"newest":[2]},"albums":[{"id":2,"title":"Maré"}]}"""
                    "/api/discover" -> """{"recommendations":[{"name":"Grupo Verde"}]}"""
                    "/api/search/library" -> """{"tracks":[],"albums":[],"artists":[]}"""
                    "/api/search/unified" -> """{"albums":[{"id":"mbid","title":"Jardim","artistName":"Grupo Verde","artistMbid":"a"}]}"""
                    "/api/library/albums/request" -> {
                        requests.incrementAndGet()
                        """{"success":true,"queued":true}"""
                    }
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setHeader("Content-Type","application/json").setBody(body)
            }
        }
        val app = RuntimeEnvironment.getApplication() as Aurral
        app.session = Session(server.url("/"), "ana", "token")
        player = ExoPlayer.Builder(app).build()
        model = LibraryModel(app)
        ui.setContent {
            val screen = model.screen.collectAsState().value
            MaterialTheme { if (screen.session != null) Library(screen, model, player) }
        }
        waitText("Jazz")
        ui.onNodeWithText("Faixas").performScrollTo().performClick()
        waitText("Onda")
    }

    @Test fun overviewOpensGenreAndProfileRanges() {
        ui.onNodeWithText("Visão geral").performScrollTo().performClick()
        waitText("Jazz")
        ui.onNodeWithText("Jazz").performClick()
        waitText("Maré")
        ui.onNodeWithText("Mais").performClick()
        waitText("Perfil")
        ui.onNodeWithText("Perfil").performClick()
        waitText("30d")
        ui.onNodeWithText("6 meses").performScrollTo().performClick()
        waitText("6m")
        ui.onNodeWithText("Sempre").performScrollTo().performClick()
        waitText("all")
        waitText("Afinidade")
        ui.onNodeWithText("Pico em 2010").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Ter · 11h").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Mediana de ouvintes · 20").assertExists()
        ui.onNodeWithContentDescription("Voltar").performClick()
        waitText("Maré")
    }

    @Test fun swipeTrackBothWaysAndDisableIndependently() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val prefs = app.streaming
        ui.runOnIdle {
            player.setMediaItems(listOf(Track(100,2,"A","Artist"), Track(101,2,"B","Artist")).map { it.media(app.session!!.url) })
        }
        val song = ui.onNodeWithText("Onda")
        song.performTouchInput { swipeRight() }
        ui.runOnIdle {
            assertEquals(listOf("A","B","Onda"),(0 until player.mediaItemCount).map { player.getMediaItemAt(it).song().title })
            prefs.edit().putBoolean("swipeQueue",false).apply()
        }
        song.performTouchInput { swipeRight() }
        ui.runOnIdle { assertEquals(3,player.mediaItemCount) }
        song.performTouchInput { swipeLeft() }
        ui.runOnIdle {
            assertEquals(listOf("A","Onda","B","Onda"),(0 until player.mediaItemCount).map { player.getMediaItemAt(it).song().title })
            prefs.edit().putBoolean("swipeNext",false).apply()
        }
        song.performTouchInput { swipeLeft() }
        ui.runOnIdle { assertEquals(4,player.mediaItemCount) }
    }

    @Test fun swipeNextPreservesShuffleOrder() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val previous = ui.runOnIdle {
            player.setMediaItems((1L..5L).map { Track(it,2,"Song $it","Lua").media(app.session!!.url) },2,0)
            player.shuffleModeEnabled = true
            player.playbackIndices()
        }
        ui.onNodeWithText("Onda").performTouchInput { swipeLeft() }
        ui.runOnIdle {
            assertEquals(true,player.shuffleModeEnabled)
            assertEquals(2,player.currentMediaItemIndex)
            assertEquals(5,player.nextMediaItemIndex)
            assertEquals(previous,player.playbackIndices().filter { it != 5 })
        }
        ui.onNodeWithText("Onda").performTouchInput { swipeRight() }
        ui.runOnIdle { assertEquals(6,player.playbackIndices().last()) }
    }

    @Test fun playlistSwipeCancelsOnReturnAndPreservesJob() {
        ui.onNodeWithText("Playlists").performScrollTo().performClick()
        waitText("Azul")
        ui.onNodeWithText("Azul").performClick()
        waitText("Rain")
        val song = ui.onNodeWithText("Rain")
        song.performTouchInput {
            down(centerLeft)
            moveTo(centerRight)
            moveTo(centerLeft)
            up()
        }
        ui.runOnIdle { assertEquals(0,player.mediaItemCount) }
        song.performTouchInput { swipeRight() }
        ui.runOnIdle {
            assertEquals(1,player.mediaItemCount)
            assertEquals("first",player.getMediaItemAt(0).song().job)
        }
    }

    @Test fun queueFromPlaylistSheetAndSearchWithinIt() {
        ui.onNodeWithText("Playlists").performScrollTo().performClick()
        waitText("Azul")
        ui.onNodeWithText("Azul").performClick()
        waitText("Rain")
        ui.onNodeWithContentDescription("Opções da playlist").performClick()
        waitText("Adicionar à fila")
        ui.onNodeWithText("Adicionar à fila").performClick()
        ui.runOnIdle { assertEquals(1, player.mediaItemCount) }
        ui.onNodeWithContentDescription("Pesquisar na playlist").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("missing")
        waitText("Nenhum resultado.")
    }

    private fun waitText(text: String) {
        ui.waitUntil(10000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @After fun close() {
        if (::player.isInitialized) ui.runOnIdle { player.release() }
        server.shutdown()
    }

    @Test fun opensArtistAndAlbumAndReturns() {
        ui.onNodeWithText("Artistas").performScrollTo().performClick()
        waitText("Banda Azul")
        ui.onNodeWithText("Banda Azul").performClick()
        waitText("Maré")
        ui.onNodeWithText("Maré").performClick()
        waitText("Tocar")
        ui.onNodeWithText("Onda").assertIsDisplayed()
        ui.onNodeWithContentDescription("Voltar").performClick()
        ui.onNodeWithText("Maré").assertIsDisplayed()
    }

    @Test fun sameNetworkServerRecovery() {
        val app=RuntimeEnvironment.getApplication() as Aurral
        val owner=app.session!!
        unavailable=true
        kotlinx.coroutines.runBlocking { runCatching { app.api.verify(owner) } }
        fun advance(ms:Long) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(java.time.Duration.ofMillis(ms))
        }
        ui.waitUntil(10000) { advance(100); model.disconnected.value }
        unavailable=false
        advance(15500)
        ui.waitUntil(10000) { advance(100); !model.disconnected.value }
        assertEquals(false,app.api.assets?.offline)
        ui.runOnIdle { model.offlineMode(true) }
        advance(16000)
        assertEquals(true,model.disconnected.value)
    }

    @Test fun requestOneCatalogSong() {
        ui.onNodeWithText("Descobrir").performClick()
        waitText("Grupo Verde")
        ui.onNodeWithText("Grupo Verde").performClick()
        waitText("Jardim")
        ui.onNodeWithText("Ver músicas").performClick()
        waitText("Folha")
        ui.onAllNodesWithContentDescription("Solicitar música")[1].performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithContentDescription("Solicitada").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1,requests.get())
    }

    @Test fun discoverSearchAndConfirmAlbum() {
        ui.onNodeWithText("Descobrir").performClick()
        waitText("Grupo Verde")
        ui.onNodeWithText("Grupo Verde").performClick()
        waitText("Jardim")
        ui.onNodeWithText("Solicitar").performClick()
        ui.onNodeWithText("Cancelar").performClick()
        assertEquals(0, requests.get())
        ui.onNodeWithText("Solicitar").performClick()
        ui.onNode(hasText("Solicitar") and hasAnyAncestor(isDialog())).performClick()
        waitText("Solicitado")
        assertEquals(1, requests.get())
    }

    @Test fun togglesFavoriteAfterServerResponse() {
        ui.onNodeWithContentDescription("Favoritar").performClick()
        ui.waitUntil(5000) {
            ui.onAllNodesWithContentDescription("Remover das favoritas").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithContentDescription("Remover das favoritas").performClick()
        ui.waitUntil(5000) {
            ui.onAllNodesWithContentDescription("Favoritar").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun tapAndDragPositionOnPausedLocalTrack() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val file = java.io.File(app.cacheDir,"seek.wav")
        file.writeBytes(testWave().readByteArray())
        try {
            ui.runOnIdle {
                val song = Track(55,2,"Seek test","Lua").media(app.session!!.url)
                player.setMediaItem(song.buildUpon().setUri(android.net.Uri.fromFile(file)).build())
                player.prepare()
            }
            waitText("Seek test")
            ui.onNodeWithText("Seek test").performClick()
            waitText("Tocando agora")
            val slider = ui.onNodeWithContentDescription("Posição da música")
            ui.waitUntil(10_000) { ui.onAllNodes(hasContentDescription("Posição da música") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            slider.assertIsEnabled().performTouchInput { click(center) }
            ui.runOnIdle { Assert.assertTrue(player.currentPosition in 470L..530L) }
            slider.performTouchInput { swipe(center,centerRight) }
            ui.runOnIdle {
                Assert.assertTrue(player.currentPosition > 900L)
                Assert.assertFalse(player.playWhenReady)
            }
        } finally { file.delete() }
    }

    @Test fun expandsPlayerAndEditsQueue() {
        val session = (RuntimeEnvironment.getApplication() as Aurral).session!!
        ui.runOnIdle {
            player.setMediaItems(listOf(Track(1,2,"Início","Lua"), Track(2,2,"Fim","Lua")).map { it.media(session.url) })
        }
        waitText("Início")
        ui.onNodeWithText("Início").performClick()
        waitText("Tocando agora")
        ui.onNodeWithContentDescription("Opções da música atual").assertIsDisplayed()
        ui.onNodeWithContentDescription("Fila").performClick()
        waitText("Fim")
        ui.onNodeWithText("Iniciar Jam").assertDoesNotExist()
        ui.onNodeWithText("Entrar em uma Jam").assertDoesNotExist()
        ui.onNodeWithContentDescription("Remover da fila").performClick()
        ui.runOnIdle { assertEquals(1, player.mediaItemCount) }
        ui.onNodeWithText("Desfazer").performClick()
        ui.runOnIdle { assertEquals("Fim",player.getMediaItemAt(1).song().title) }
    }

    @Test fun fetchesCoversBeforeOpeningPlaylist() {
        ui.onNodeWithText("Playlists").performScrollTo().performClick()
        waitText("Meu Flow")
        ui.waitUntil(5000) { previewRequests.get() > 0 }
        ui.onNodeWithText("Meu Flow").assertIsDisplayed()
    }

    @Test fun missingArtistImageUsesNameLookup() {
        ui.onNodeWithText("Descobrir").performClick()
        waitText("Grupo Verde")
        ui.waitUntil(5000) { artistLookups.get() > 0 }
        ui.onNodeWithText("Grupo Verde").assertIsDisplayed()
    }

    @Test fun invalidAudioIsPreservedDuringCompression() {
        val file = java.io.File.createTempFile("unsupported",".audio")
        try {
            file.writeText("invalid audio")
            assertEquals(0L,kotlinx.coroutines.runBlocking { compactAudio(file) })
            assertEquals("invalid audio",file.readText())
        } finally { file.delete() }
    }

    @Test fun browsesFlowsAndDisablesPendingSongs() {
        ui.onNodeWithText("Playlists").performScrollTo().performClick()
        waitText("Meu Flow")
        ui.onNodeWithText("Meu Flow").performClick()
        waitText("Chuva")
        ui.onNodeWithText("Brisa").performScrollTo().assertExists().assertHasNoClickAction()
        ui.onNodeWithText("Tocar 1 faixa").performScrollTo()
        ui.onNodeWithText("Tocar 1 faixa").assertIsDisplayed()
        ui.onNodeWithContentDescription("Voltar").performClick()
        waitText("Azul")
    }

    @Test fun sendsLibraryTrackToPlaylist() {
        ui.onNodeWithContentDescription("Opções de Onda").performClick()
        ui.onNodeWithText("Adicionar à playlist").assertIsDisplayed()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitText("Nova playlist")
        waitText("Azul")
        ui.onNodeWithText("Meu Flow").assertDoesNotExist()
        ui.onNodeWithText("Azul").performClick()
        assertEquals(0,requests.get())
        ui.onNodeWithText("Pronto").performClick()
        waitText("Alterações salvas.")
        assertEquals(1, requests.get())
    }

    @Test fun createsPlaylistFromLibraryMenu() {
        ui.onNodeWithContentDescription("Opções de Onda").performClick()
        ui.onNodeWithText("Adicionar à playlist").assertIsDisplayed()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitText("Nova playlist")
        ui.onNodeWithText("Nova playlist").performClick()
        ui.onNodeWithText("Pronto").assertIsNotEnabled()
        ui.onNodeWithText("Nome da playlist").performTextInput("Favoritos")
        ui.onNodeWithText("Pronto").performClick()
        waitText("Alterações salvas.")
        assertEquals(1, requests.get())
    }

    @Test fun reviewAsksBeforeApprovalAndOpensPlayHistory() {
        ui.onNodeWithText("Atividade").performClick()
        ui.onNodeWithText("Revisão").performClick()
        waitText("Revisar")
        ui.onNodeWithText("Revisar").performClick()
        waitText("Ouvir prévia")
        ui.onNodeWithText("Voltar").performClick()
        assertEquals(0, requests.get())
        ui.onNodeWithText("Revisar").performClick()
        ui.onNodeWithText("Aprovar").performClick()
        waitText("Nenhuma música aguardando revisão.")
        assertEquals(1, requests.get())
        ui.onNodeWithText("Ouvidas").performScrollTo().performClick()
        waitText("Outra")
    }

    @Test fun swipeOnlyOnArtFace() {
        val url=(RuntimeEnvironment.getApplication() as Aurral).session!!.url
        ui.runOnIdle { player.setMediaItems(listOf(Track(1,2,"Início","Lua"),Track(2,2,"Fim","Lua")).map { it.media(url) }) }
        waitText("Início")
        ui.onNodeWithText("Início").performClick()
        ui.onNodeWithContentDescription("Mostrar letra").performTouchInput { swipeLeft() }
        ui.runOnIdle { assertEquals(1,player.currentMediaItemIndex) }
        ui.onNodeWithContentDescription("Mostrar letra").performClick()
        waitText("Um novo dia")
        ui.onNodeWithContentDescription("Mostrar capa").performTouchInput { swipeRight() }
        ui.runOnIdle { assertEquals(1,player.currentMediaItemIndex) }
        ui.onNodeWithContentDescription("Área da letra").performClick()
        ui.onNodeWithContentDescription("Mostrar letra").performTouchInput { swipeRight() }
        ui.runOnIdle { assertEquals(0,player.currentMediaItemIndex) }
    }

    @Test fun opensLyricsInPlayer() {
        val session = (RuntimeEnvironment.getApplication() as Aurral).session!!
        ui.runOnIdle { player.setMediaItem(Track(1,2,"Início","Lua").media(session.url)) }
        waitText("Início")
        ui.onNodeWithText("Início").performClick()
        ui.onNodeWithContentDescription("Mostrar letra").performClick()
        waitText("Um novo dia")
        ui.onNodeWithContentDescription("Voltar").performClick()
        waitText("Tocando agora")
    }

    @Test fun restoredQueueStartsPausedAndPreservesJobMetadata() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val song = Track(0,0,"Pausa","Lua", job = "x", recordHistory = false)
        val snapshot = SavedQueue(listOf(song, song), 1, 3456, 2, true, 1234, false)
        val prefs = app.getSharedPreferences("access", 0)
        prefs.edit().putString("queue", snapshot.encode(app.session!!)).commit()
        val journal = ui.runOnIdle { PlaybackJournal(app, player) }
        waitText("Pausa")
        ui.runOnIdle {
            assertEquals(2, player.mediaItemCount)
            assertEquals(1, player.currentMediaItemIndex)
            assertEquals(3456L, player.currentPosition)
            assertEquals(false, player.playWhenReady)
            assertEquals(song, player.currentMediaItem!!.song())
            assertEquals(2, player.repeatMode)
            assertEquals(true, player.shuffleModeEnabled)
            journal.close()
        }
    }

    @Test fun recoveryOnlyFetchesUnfinishedTracks() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val owner = app.session!!
        val files = Offline(app.noBackupFilesDir,owner,app)
        val existing = Track(8,2,"Onda","Lua")
        val missing = Track(0,0,"Chuva","Lua",job="j")
        val folder = java.io.File(app.noBackupFilesDir,"transfers/" + owner.ownerKey)
        val recovery = DownloadRecovery(app,owner)
        val result = ui.runOnIdle {
            app.transfers.scope.async {
                files.download(app.api,owner,existing)
                recovery.protect(listOf(existing,missing),null) {
                    // Preserve the exact plan left on disk by an interrupted process.
                    folder.listFiles()!!.single().copyTo(java.io.File(folder,"interrupted.json"))
                }
                recovery.resume()
            }
        }
        ui.waitUntil(15000) { ui.waitForIdle(); result.isCompleted }
        Assert.assertTrue(kotlinx.coroutines.runBlocking { result.await() })
        assertEquals(1,streamingRates.size)
        assertEquals(setOf(existing.key,missing.key),files.list().map { it.first.key }.toSet())
        assertEquals(0,folder.listFiles()!!.size)
    }

    @Test fun parallelAlbumContinuesWhenScreenScopeIsCancelled() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val entered = java.util.concurrent.CountDownLatch(2)
        val release = java.util.concurrent.CountDownLatch(1)
        val original = server.dispatcher
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.requestUrl!!.encodedPath.startsWith("/api/library/stream/3/")) {
                    entered.countDown()
                    release.await(20,java.util.concurrent.TimeUnit.SECONDS)
                    return MockResponse().setHeader("Content-Type","audio/mpeg").setBody("abcdef")
                }
                return original.dispatch(request)
            }
        }
        val songs = (31L..32L).map { Track(it,3,"Song $it","Artist") }
        try {
            ui.runOnIdle {
                model.downloadAll(Screen(session=app.session,parent=CardItem(3,"Album"),tracks=songs+songs))
            }
            ui.waitUntil(10000) { ui.waitForIdle(); entered.count == 0L }
            ui.runOnIdle {
                model.viewModelScope.cancel()
                Assert.assertTrue(app.transfers.busy)
                assertEquals(TransferProgress(0,2,0,false),app.center.progressSnapshot())
                val notification = app.transfers.notification()
                assertEquals(2,notification.extras.getInt(android.app.Notification.EXTRA_PROGRESS_MAX))
            }
        } finally { release.countDown() }
        ui.waitUntil(10000) { ui.waitForIdle(); !app.transfers.busy }
        ui.runOnIdle {
            assertEquals(TransferProgress(2,2,0,false),app.center.progressSnapshot())
            assertEquals(2,Offline(app.noBackupFilesDir,app.session!!,app).list().size)
        }
    }

    @Test fun saveAndRemoveOfflineCopy() {
        ui.onNodeWithContentDescription("Opções de Onda").performClick()
        ui.onNodeWithText("Salvar offline").performClick()
        waitText("Disponível offline · Onda")
        ui.onNodeWithContentDescription("Disponível neste aparelho").assertIsDisplayed()
        ui.onNodeWithText("Offline").assertIsDisplayed().performClick()
        waitText("Onda")
        ui.onNodeWithContentDescription("Opções de Onda").performClick()
        ui.onNodeWithText("Remover do aparelho").performClick()
        ui.onNodeWithText("Remover").performClick()
        waitText("Use o menu de uma faixa e toque em Salvar offline.")
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun media3ReadsLocalBytesAndSeeksWithoutStreamingAgain() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val session = app.session!!
        val track = Track(8,2,"Onda","Lua")
        val files = Offline(app.noBackupFilesDir,session)
        kotlinx.coroutines.runBlocking { files.download(app.api,session,track) }
        val source = app.audioSources().createDataSource()
        val spec = androidx.media3.datasource.DataSpec.Builder().setUri(track.stream(session.url).toString())
            .setPosition(2).build()
        try {
            val online = app.audioSources().createDataSource()
            try {
                online.open(spec)
                assertEquals("http",online.uri?.scheme)
            } finally { online.close() }
            val offline = app.audioSources().createDataSource()
            app.api.blocked = true
            try {
                assertEquals(4L,offline.open(spec))
                assertEquals("file",offline.uri?.scheme)
            } finally { offline.close(); app.api.blocked = false }
            app.streaming.edit().putBoolean("localFirst",true).apply()
            assertEquals(4L, source.open(spec))
            assertEquals("file", source.uri?.scheme)
            val bytes = ByteArray(4)
            assertEquals(4, source.read(bytes,0,4))
            assertEquals("cdef", String(bytes))
        } finally { source.close(); files.clear(); app.streaming.edit().remove("localFirst").apply() }
    }

    @Test fun onlineTrackShowsMetadataWhenTimelineIsUnknown() {
        val session = (RuntimeEnvironment.getApplication() as Aurral).session!!
        val track = Track(8,2,"Brighter","Artist",durationMs=213000)
        ui.runOnIdle {
            player.setMediaItem(track.media(session.url))
            assertEquals(213000L,player.trackDuration())
        }
        waitText("Brighter")
        ui.onNodeWithText("Brighter").performClick()
        waitText("3:33")
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun interruptedStreamReopensSavedCopyAtSamePosition() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val session = app.session!!
        val song = Track(8,2,"Onda","Lua")
        val uri = song.stream(session.url).toString()
        val files = Offline(app.noBackupFilesDir,session)
        kotlinx.coroutines.runBlocking { files.download(app.api,session,song) }
        try {
            ui.runOnIdle {
                app.playbackSource.attach(player)
                player.setMediaItem(song.media(session.url),12345L)
                app.playbackSource.record(uri,local=false,hasCopy=true)
                app.playbackSource.useSavedCopy()
                assertEquals(12345L,player.currentPosition)
                assertEquals(false,player.playWhenReady)
            }
            val source = app.audioSources().createDataSource()
            try {
                source.open(androidx.media3.datasource.DataSpec.Builder().setUri(uri).build())
                assertEquals("file",source.uri?.scheme)
            } finally { source.close() }
        } finally {
            ui.runOnIdle { app.playbackSource.attach(null) }
            files.clear()
        }
    }

    @Test fun transfersQueueAndReceivesControls() {
        val session = (RuntimeEnvironment.getApplication() as Aurral).session!!
        val songs = listOf(Track(8,2,"Onda","Vento"),Track(0,0,"Na fila","Lua",job = "library:21"))
        ui.runOnIdle {
            player.setMediaItems(songs.map { it.media(session.url) },1,3520)
            val snapshot = player.exportQueue(session)
            assertEquals(false,snapshot.toString().contains("token"))
            player.clearMediaItems()
            player.importQueue(session,snapshot)
            assertEquals(1,player.currentMediaItemIndex)
            assertEquals(3520L,player.currentPosition)
            assertEquals(songs[1],player.currentMediaItem?.song())
            val receiver = RemoteReceiver(session,player)
            receiver.respond(org.json.JSONObject("""{"command":{"type":"pause"}}"""))
            assertEquals(false,player.playWhenReady)
            receiver.respond(org.json.JSONObject("""{"command":{"type":"seek","position":5}}"""))
            assertEquals(5000L,player.currentPosition)
        }
    }

    @Suppress("DEPRECATION")
    private fun startPlaylistSync():PlaylistSync {
        val sync=(RuntimeEnvironment.getApplication() as Aurral).playlistSync
        waitText("Chuva")
        ui.runOnIdle {
            val context=RuntimeEnvironment.getApplication() as Aurral
            val net=context.getSystemService(android.net.ConnectivityManager::class.java)!!
            org.robolectric.Shadows.shadowOf(net).setActiveNetworkInfo(
                org.robolectric.shadows.ShadowNetworkInfo.newInstance(android.net.NetworkInfo.DetailedState.CONNECTED,
                    android.net.ConnectivityManager.TYPE_WIFI,0,true,true))
            sync.configure(true,128)
            Assert.assertNotNull(net.activeNetwork)
            Assert.assertTrue(context.noBackupFilesDir.usableSpace>128L*1024*1024)
        }
        ui.onNodeWithContentDescription("Baixar e manter atualizada").performClick()
        ui.waitUntil(10000) { ui.waitForIdle(); sync.changed.value>0 && !sync.busy }
        assertEquals(1,sync.selected.value.size)
        return sync
    }

    @Test fun savesPlaylistAndShowsGroup() {
        ui.onNodeWithText("Playlists").performScrollTo().performClick()
        waitText("Meu Flow")
        ui.onNodeWithText("Meu Flow").performClick()
        val sync=startPlaylistSync()
        ui.onNodeWithContentDescription("Manter baixada · desativar").performClick()
        ui.onNodeWithText("Não remover baixadas").performClick()
        ui.runOnIdle { assertEquals(0,sync.selected.value.size) }
        ui.onNodeWithContentDescription("Voltar").performClick()
        ui.onNodeWithText("Offline").assertIsDisplayed().performClick()
        waitText("Todas")
        ui.onNodeWithText("Meu Flow").performClick()
        waitText("Chuva")
    }

    @Test fun pinsLyricsAndCoverForLocalAudio() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val session = app.session!!
        val files = Offline(app.noBackupFilesDir,session)
        val song = Track(8,2,"Onda","Lua")
        val assets = app.api.assets!!
        try {
            kotlinx.coroutines.runBlocking {
                files.download(app.api,session,song)
                assets.pin(song)
                val before = server.requestCount
                assertEquals("Um novo dia",assets.lyrics(song,120000).single().value)
                assertEquals(before,server.requestCount)
            }
            val extras = java.io.File(app.noBackupFilesDir,"extras/" + session.ownerKey)
            assertEquals("cover",extras.listFiles()!!.first { it.extension == "image" }.readText())
        } finally { files.clear(); assets.clear() }
    }
    @Test fun exportPausesAndTransferHonorsPausedSnapshot() {
        val session = (RuntimeEnvironment.getApplication() as Aurral).session!!
        ui.runOnIdle {
            player.setMediaItem(Track(8,2,"Onda","Lua").media(session.url))
            player.playWhenReady = true
            val receiver = RemoteReceiver(session,player)
            receiver.respond(org.json.JSONObject("""{"command":{"type":"export_snapshot"}}"""))
            assertEquals(false,player.playWhenReady)
            val snapshot = player.exportQueue(session).put("autoplay",false)
            val handoff = Handoff()
            handoff.stage(snapshot,session)
            handoff.cancel()
            assertEquals(true,runCatching { handoff.commit(player,session) }.isFailure)
            handoff.stage(snapshot,session)
            handoff.commit(player,session)
            assertEquals(false,player.playWhenReady)
        }
    }

    @Test fun remoteQueueCommandsKeepCurrentItem() {
        val session = (RuntimeEnvironment.getApplication() as Aurral).session!!
        ui.runOnIdle {
            val receiver = RemoteReceiver(session,player)
            val route = RemoteRoute()
            route.submit = { receiver.respond(org.json.JSONObject().put("command",it)) }
            route.queue(session,listOf(Track(8,2,"A","Lua")),0,"play_queue")
            route.queue(session,listOf(Track(9,2,"B","Lua")),0,"add_to_queue")
            route.queue(session,listOf(Track(10,2,"C","Lua")),0,"queue_next")
            assertEquals("C",player.getMediaItemAt(1).song().title)
            receiver.respond(org.json.JSONObject("""{"command":{"type":"clear_upcoming"}}"""))
            assertEquals(1,player.mediaItemCount)
            assertEquals("A",player.currentMediaItem!!.song().title)
            val downloads = List(1200) { Track(it + 1L, 2, "Song $it", "Lua", job = "job-$it") }
            route.submit = {
                org.junit.Assert.assertTrue(it.toString().toByteArray().size <= 131072)
                org.junit.Assert.assertTrue(it.getJSONArray("tracks").length() <= 1000)
                receiver.respond(org.json.JSONObject().put("command",it))
            }
            route.queue(session, downloads, 1100, "play_queue")
            assertEquals(1101L, player.currentMediaItem!!.song().id)
            org.junit.Assert.assertNull(player.currentMediaItem!!.song().job)
        }
    }

    @Test fun playlistToggleAndPersistentMetadata() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val session = app.session!!
        ui.onNodeWithText("Playlists").performScrollTo().performClick()
        waitText("Meu Flow")
        ui.onNodeWithText("Meu Flow").performClick()
        val sync=startPlaylistSync()
        ui.onNodeWithContentDescription("Manter baixada · desativar").performClick()
        ui.onNodeWithText("Remover").performClick()
        ui.waitUntil(10000) { ui.waitForIdle(); sync.selected.value.isEmpty() && Offline(app.noBackupFilesDir,session).list().isEmpty() }
        assertEquals(0,Offline(app.noBackupFilesDir,session).list().size)
        val assets = app.api.assets!!
        assets.cache.deleteRecursively()
        assets.offline = true
        kotlinx.coroutines.runBlocking {
            val flow = app.api.lists(session).single { it.flow }
            assertEquals("Chuva",app.api.contents(session,flow).playable.single().title)
        }
    }

    @Test fun artworkCacheSurvivesReopeningAndSeparatesUsers() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val session = app.session!!
        fun fetch(w: Int): String {
            val request = okhttp3.Request.Builder().url(server.url("/api/library/albums/2/cover?w=$w&v=55")).build()
            return app.api.artworkClient(app.session!!).newCall(request).execute().use { it.body!!.string() }
        }
        assertEquals("cover",fetch(720))
        app.session = session
        app.api.assets!!.offline = true
        assertEquals("cover",fetch(128))
        app.session = Session(server.url("/"),"other","token2")
        app.api.assets!!.offline = true
        assertEquals(true,runCatching { fetch(720) }.exceptionOrNull() is java.io.IOException)
        app.session = session
    }

    @Test fun joinAndLeaveServerJamPreservesQueue() {
        val app=RuntimeEnvironment.getApplication() as Aurral
        val session=app.session!!
        ws=MockResponse().withWebSocketUpgrade(object:okhttp3.WebSocketListener() {
            override fun onOpen(socket:okhttp3.WebSocket,response:okhttp3.Response) {
                socket.send("""{"type":"connected","clientId":"phone"}""")
            }
        })
        ui.runOnIdle {
            player.setMediaItem(Track(8,2,"My song","Lua").media(session.url),5000)
            app.lounge.attach(player)
        }
        ui.onNodeWithText("Mais").performClick()
        ui.onNodeWithText("Dispositivos").performClick()
        ui.onNodeWithText("Iniciar Jam").assertIsDisplayed()
        ui.onNodeWithText("Entrar em uma Jam").performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText("Bob",substring=true).fetchSemanticsNodes().isNotEmpty() }
        waitText("Lia · Local")
        ui.onNode(hasText("Entrar") and hasAnyAncestor(isDialog())).performClick()
        ui.waitUntil(10000) { ui.waitForIdle(); player.currentMediaItem?.mediaId?.endsWith("/api/lounge/room1/stream/entry1")==true }
        ui.runOnIdle {
            assertEquals(3000L,player.currentPosition)
        }
        waitText("Jam · Bob")
        ui.onNode(hasText("Sair") and hasAnyAncestor(isDialog())).performClick()
        ui.runOnIdle {
            assertEquals("My song",player.currentMediaItem?.song()?.title)
            assertEquals(5000L,player.currentPosition)
            assertEquals(false,player.playWhenReady)
            app.lounge.attach(null)
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun lookAheadServesWholeTrackWhenDisconnected() {
        val app=RuntimeEnvironment.getApplication() as Aurral
        val session=app.session!!
        val track=Track(8,2,"Onda","Lua")
        val uri=track.stream(session.url).toString()
        val audio=object:androidx.media3.common.ForwardingPlayer(player) {
            override fun isPlaying()=true
        }
        try {
            app.streaming.edit().putBoolean("aheadMobile",true).putInt("mobile",96).putInt("wifi",96).apply()
            ui.runOnIdle {
                player.setMediaItems(listOf(Track(4,2,"Intro","Lua").media(session.url),track.media(session.url)))
                app.ahead.attach(audio)
            }
            ui.waitUntil(10000) { app.ahead.lookup(session,uri)!=null }
            app.api.blocked=true
            val source=app.audioSources().createDataSource()
            try {
                source.open(androidx.media3.datasource.DataSpec.Builder().setUri(uri).build())
                val bytes=ByteArray(6)
                assertEquals(6,source.read(bytes,0,6))
                assertEquals("abcdef",String(bytes))
            } finally { source.close() }
            assertEquals(listOf("96"),streamingRates.toList())
            assertEquals(0,Offline(app.noBackupFilesDir,session).list().size)
        } finally {
            ui.runOnIdle { app.ahead.attach(null) }
            app.api.blocked=false
            app.streaming.edit().clear().apply()
        }
    }

    @Test fun remoteScreenRoutesLibraryAndWaitsForPauseAck() {
        val session = (RuntimeEnvironment.getApplication() as Aurral).session!!
        val song = Track(8,2,"Remota","Lua")
        val snapshot = ui.runOnIdle {
            player.setMediaItem(song.media(session.url))
            val result = player.exportQueue(session)
            player.setMediaItem(Track(9,2,"Local","Lua").media(session.url))
            player.playWhenReady = true
            result
        }
        val commands = java.util.concurrent.CopyOnWriteArrayList<String>()
        val pauseAck = java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(null)
        ws = MockResponse().withWebSocketUpgrade(object : okhttp3.WebSocketListener() {
            override fun onMessage(socket: okhttp3.WebSocket, text: String) {
                val msg = org.json.JSONObject(text)
                fun reply(data: org.json.JSONObject) { socket.send(data.put("channel","player-connect").put("fromClientId",msg.text("targetClientId").ifBlank { "desk" }).toString()) }
                when (msg.text("type")) {
                    "player_hello" -> reply(org.json.JSONObject("""{"type":"player_roster","devices":[{"clientId":"desk","name":"PC","kind":"desktop"},{"clientId":"second","name":"Sala","kind":"desktop"}]}"""))
                    "player_attach" -> if (msg.text("targetClientId") in listOf("desk","second")) reply(org.json.JSONObject().put("type","player_state")
                        .put("state",org.json.JSONObject(snapshot.toString()).put("currentTrack",snapshot.getJSONArray("queue").get(0))
                            .put("queueIncluded",true).put("isPlaying",true).put("duration",60)))
                    "player_command" -> {
                        val type = msg.getJSONObject("command").text("type")
                        commands.add(type)
                        val result = org.json.JSONObject().put("type","player_command_result").put("ok",true).put("requestId",msg.text("requestId"))
                        if (type == "export_snapshot") result.put("snapshot",snapshot)
                        if (type == "pause") pauseAck.set { reply(result) } else reply(result)
                    }
                }
            }
        })
        ui.onNodeWithContentDescription("Controle remoto").performClick()
        waitText("PC")
        ui.waitForIdle()
        ui.onNodeWithText("PC").performClick()
        waitText("Controlando PC")
        ui.runOnIdle { assertEquals(false,player.playWhenReady) }
        ui.onNodeWithContentDescription("Opções da música atual").assertIsDisplayed()
        ui.onNodeWithContentDescription("Fila").performClick()
        waitText("Sem próximas faixas disponíveis.")
        ui.onNodeWithContentDescription("Voltar").performClick()
        ui.onNodeWithContentDescription("Voltar").performClick()
        ui.onNodeWithText("Onda").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("Onda").fetchSemanticsNodes(); "play_queue" in commands }
        ui.runOnIdle { assertEquals(false,player.playWhenReady) }
        ui.onNodeWithContentDescription("Dispositivos").performClick()
        waitText("Mover reprodução para Sala")
        ui.onNodeWithText("Mover reprodução para Sala").performScrollTo().performClick()
        ui.onNodeWithText("Mover").performClick()
        ui.waitUntil(5000) { ui.waitForIdle(); pauseAck.get() != null }
        assertEquals(false,"transfer_in" in commands)
        pauseAck.getAndSet(null)!!.invoke()
        waitText("Controlando Sala")
        ui.waitUntil(5000) { ui.waitForIdle(); "transfer_in" in commands }
        ui.runOnIdle { assertEquals(false,player.playWhenReady) }
        ui.onNodeWithContentDescription("Voltar").performClick()
        ui.onNodeWithContentDescription("Dispositivos").performClick()
        waitText("Trazer reprodução para cá")
        ui.onNodeWithText("Trazer reprodução para cá").performScrollTo().performClick()
        ui.onNodeWithText("Mover").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("Este dispositivo").fetchSemanticsNodes(); pauseAck.get() != null }
        ui.runOnIdle {
            assertEquals(false,player.playWhenReady)
            assertEquals("Local",player.currentMediaItem!!.song().title)
        }
        pauseAck.get()!!.invoke()
        ui.waitUntil(5000) { ui.waitForIdle(); player.currentMediaItem?.song()?.title == "Remota" }
        ui.runOnIdle { assertEquals("Remota",player.currentMediaItem!!.song().title) }
        ui.runOnIdle { assertEquals(true,player.playWhenReady) }
    }
    @Test fun sessionCoverHandlesValidLargeAndInvalidImages() {
        for (width in listOf(480,1280)) {
            val source = android.graphics.Bitmap.createBitmap(width,width,android.graphics.Bitmap.Config.ARGB_8888)
            val out = java.io.ByteArrayOutputStream()
            source.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out)
            assertEquals(minOf(width,640),decodeSessionCover(out.toByteArray())?.width)
        }
        assertEquals(null,decodeSessionCover(byteArrayOf(1,2,3)))
    }

    @Test fun filtersScanCurrentQueueAndNewAdditions() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val base = app.session!!.url
        val original = Track(88,2,"Moon","Lua")
        ui.runOnIdle {
            app.filters.attach(player)
            player.setMediaItems(listOf(original.media(base),original.copy(id=89,title="Moon (Instrumental)").media(base)))
            app.filters.configure(false,true)
        }
        ui.waitUntil(5000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(150,java.util.concurrent.TimeUnit.MILLISECONDS); player.getMediaItemAt(1).mediaId == "88" }
        ui.runOnIdle {
            app.api.assets!!.offline = true
            player.addMediaItem(original.copy(id=90,title="Moon - Instrumental").media(base))
        }
        ui.waitUntil(5000) { org.robolectric.shadows.ShadowLooper.idleMainLooper(150,java.util.concurrent.TimeUnit.MILLISECONDS); player.mediaItemCount == 2 }
        ui.runOnIdle {
            app.filters.configure(false,false)
            app.filters.attach(null)
        }
    }

    @Test fun jumpyRequiresPermissionAndRepeatAndCanDrawTheSameSong() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        ui.runOnIdle {
            val jumpy = JumpyShuffle(app) { 1 }
            val controller = jumpy.attach(player)
            try {
                player.setMediaItems((1L..3L).map { Track(it,2,"Song $it","Lua").media(app.session!!.url) })
                player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
                jumpy.allow(false)
                repeat(5) { jumpy.tap(controller) }
                assertEquals(false,jumpy.active)
                jumpy.allow(true)
                assertEquals(false,jumpy.active)
                player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
                repeat(5) { jumpy.tap(controller) }
                assertEquals(false,jumpy.active)
                player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
                repeat(4) { jumpy.tap(controller) }
                assertEquals(false,jumpy.active)
                jumpy.tap(controller)
                assertEquals(true,jumpy.active)
                controller.seekToNextMediaItem()
                assertEquals(1,player.currentMediaItemIndex)
                player.seekTo(5000)
                jumpy.onPlayWhenReadyChanged(false,androidx.media3.common.Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM)
                assertEquals(1,player.currentMediaItemIndex)
                assertEquals(0L,player.currentPosition)
                player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
                assertEquals(false,jumpy.active)
                player.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
                repeat(5) { jumpy.tap(controller) }
                assertEquals(true,jumpy.active)
                jumpy.allow(false)
                assertEquals(false,jumpy.active)
            } finally { jumpy.detach() }
        }
    }

    @Test fun eachShuffleActivationBuildsANewOrder() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        ui.runOnIdle {
            val audio = app.audioPlayer()
            try {
                audio.setMediaItems((1L..20L).map { Track(it,2,"Song $it","Lua").media(app.session!!.url) },5,0)
                val orders = List(4) {
                    audio.shuffleModeEnabled = false
                    audio.shuffleModeEnabled = true
                    audio.playbackIndices()
                }
                assertEquals(true,orders.distinct().size > 1)
                assertEquals(true,orders.all { it.first() == 5 && it.sorted() == (0..19).toList() })
            } finally { audio.release() }
        }
    }

    @Test fun shuffledQueueExportPreservesUpcomingOrderAndCurrentSong() {
        val session = (RuntimeEnvironment.getApplication() as Aurral).session!!
        ui.runOnIdle {
            player.setMediaItems((1L..8L).map { Track(it,2,"Song $it","Lua").media(session.url) },3,5020L)
            player.shuffleModeEnabled = true
            val order = player.playbackIndices()
            val snapshot = player.exportQueue(session).put("autoplay",false)
            assertEquals(3,order[snapshot.getInt("currentIndex")])
            player.importQueue(session,snapshot)
            assertEquals("Song 4",player.currentMediaItem!!.song().title)
            assertEquals(order.map { it+1L },(0 until 8).map { player.getMediaItemAt(it).song().id })
            assertEquals(false,player.playWhenReady)
        }
    }
    @Test fun languageSwitchKeepsSessionAndPersistsChoice() {
        ui.onNodeWithContentDescription("Conta").performClick()
        ui.onNodeWithText("Português").performClick()
        ui.onNodeWithText("English").performClick()
        waitText("Appearance")
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("appearance", 0)
        assertEquals(true, prefs.getBoolean("english", false))
        ui.onNodeWithContentDescription("Close").performClick()
        waitText("Your library")
        ui.onNodeWithContentDescription("Account").performClick()
        ui.onNodeWithText("English").performClick()
        ui.onNodeWithText("Português").performClick()
        waitText("Armazenamento")
        assertEquals(false, prefs.getBoolean("english", true))
    }

    @Test fun flowEditorSavesSourceCountsOnlyAfterConfirmation() {
        ui.onNodeWithText("Mais").performClick()
        waitText("Flows")
        ui.onNodeWithText("Flows").performClick()
        waitText("Meu Flow")
        ui.onNodeWithText("Meu Flow").performClick()
        waitText("Mix · 30 faixas")
        ui.onNodeWithContentDescription("Mais faixas de Descobrir").performClick()
        waitText("Mix · 35 faixas")
        assertEquals(0,requests.get())
        ui.onNodeWithText("Salvar").performClick()
        ui.waitUntil(5000) { requests.get() == 1 }
    }

    @Test fun editorShowsPendingTracksAndConfirmsRemoval() {
        ui.onNodeWithText("Playlists").performScrollTo().performClick()
        waitText("Azul")
        ui.onNodeWithText("Azul").performClick()
        waitText("Rain")
        ui.onNodeWithContentDescription("Editar playlist").performScrollTo().assertIsDisplayed().performClick()
        waitText("Sun")
        ui.onAllNodes(isToggleable())[0].performClick()
        ui.onNodeWithText("Remover").performClick()
        assertEquals(0, requests.get())
        ui.onNodeWithText("Confirmar").performClick()
        ui.waitUntil(5000) { requests.get() == 1 }
    }

    @Test fun setsDownloadQualityFromAccount() {
        ui.onNodeWithContentDescription("Conta").performClick()
        ui.onNodeWithText("Armazenamento").performClick()
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("storage",0)
        for (rate in listOf(64,128,192,224,256,320,384,448,512,96)) {
            ui.onNodeWithText("$rate kbps").performScrollTo().performClick()
            ui.runOnIdle { assertEquals(rate,prefs.getInt("kbps",0)) }
        }
    }

    @Test fun selectsPlayerStyleFromAccount() {
        ui.onNodeWithContentDescription("Conta").performClick()
        ui.onNodeWithText("Personalização").performClick()
        waitText("Fundo da tela de reprodução")
        ui.onNodeWithText("Claro").assertExists()
        ui.onNodeWithText("Escuro").assertExists()
        for (style in PlayerStyle.entries) {
            ui.onNodeWithText(style.label).performScrollTo().performClick()
            ui.onNodeWithText(style.label).assertIsSelected()
        }
        ui.onNodeWithContentDescription("Voltar").performClick()
        val app = RuntimeEnvironment.getApplication() as Aurral
        assertEquals("BLACK",app.getSharedPreferences("appearance",0).getString("style",null))
    }

    @Test fun browsesOfflineAcrossGridAndList() {
        ui.onNodeWithContentDescription("Opções de Onda").performClick()
        ui.onNodeWithText("Salvar offline").performClick()
        waitText("Disponível offline · Onda")
        ui.onNodeWithContentDescription("Disponível neste aparelho").assertIsDisplayed()
        ui.onNodeWithText("Offline").assertIsDisplayed().performClick()
        waitText("Downloads")
        val app = RuntimeEnvironment.getApplication() as Aurral
        val wasEnabled = app.mixing.enabled
        ui.onNodeWithText("Mixagem").performClick()
        ui.runOnIdle {
            assertEquals(!wasEnabled,app.mixing.enabled)
            app.mixing.enable(wasEnabled)
        }
        ui.onNodeWithContentDescription("Exibir lista").performClick()
        ui.onNodeWithText("Playlists").performClick()
        waitText("Nenhum resultado neste filtro.")
        ui.onNodeWithText("Faixas").performScrollTo().performClick()
        waitText("Onda")
        ui.onNodeWithContentDescription("Exibir grade").performClick()
        ui.onNodeWithText("Onda").assertExists()
    }
    @Test fun startsRadioFromDownloadsMenuInOfflineMode() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val session = app.session!!
        val files = Offline(app.noBackupFilesDir,session)
        val song = Track(8,2,"Onda","Lua")
        val second = Track(0,0,"Local","Lua",job="j")
        try {
            kotlinx.coroutines.runBlocking {
                files.download(app.api,session,song)
                files.download(app.api,session,second)
            }
            ui.runOnIdle {
                app.validated = session to files.list()
                model.offlineMode(true)
            }
            waitText("Downloads")
            ui.onNodeWithText("Faixas").performScrollTo().performClick()
            waitText("Local")
            ui.onNodeWithContentDescription("Opções de Onda").performClick()
            ui.onNodeWithText("Iniciar rádio").performScrollTo().performClick()
            ui.waitUntil(5000) { ui.waitForIdle(); player.mediaItemCount == 2 }
            ui.runOnIdle {
                assertEquals(song.key,player.getMediaItemAt(0).mediaId)
                assertEquals(second.key,player.getMediaItemAt(1).mediaId)
            }
        } finally {
            ui.runOnIdle { player.stop(); app.api.blocked=false }
            files.clear()
        }
    }

    @Test fun offlineAutoplayUsesLocalJobAndPreservesManualTracks() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val session = app.session!!
        val files = Offline(app.noBackupFilesDir,session)
        val local = Track(0,0,"Local","Lua",job="j")
        kotlinx.coroutines.runBlocking { files.download(app.api,session,local) }
        val engine = ui.runOnIdle {
            app.validated = null
            app.api.blocked = true
            player.setMediaItem(Track(8,2,"Onda","Lua").media(session.url))
            RadioEngine(app,player).also { it.toggle(true) }
        }
        try {
            ui.waitUntil(5000) { ui.waitForIdle(); player.mediaItemCount == 2 }
            ui.runOnIdle {
                assertEquals(local.key,player.getMediaItemAt(1).mediaId)
                assertEquals(true,player.getMediaItemAt(1).automatic)
                player.addMediaItem(1,Track(5,3,"Manual","Lua").media(session.url))
                engine.toggle(false)
                assertEquals(2,player.mediaItemCount)
                assertEquals("Manual",player.getMediaItemAt(1).song().title)
            }
        } finally {
            ui.runOnIdle { engine.close(); app.api.blocked=false }
            files.clear()
        }
    }

    @Test fun togglesAutoplayAndPreservesManualQueue() {
        val app=RuntimeEnvironment.getApplication() as Aurral
        val session=app.session!!
        val engine=ui.runOnIdle {
            player.setMediaItem(Track(8,2,"Onda","Lua").media(session.url))
            RadioEngine(app,player).also { it.toggle(true) }
        }
        try {
            ui.waitUntil(5000) { ui.waitForIdle(); player.mediaItemCount == 2 }
            ui.runOnIdle {
                assertEquals(true,player.getMediaItemAt(1).automatic)
                player.addMediaItem(1,Track(5,3,"Manual","Lua").media(session.url))
                engine.toggle(false)
                assertEquals(2,player.mediaItemCount)
                assertEquals("Manual",player.getMediaItemAt(1).song().title)
                engine.start()
            }
            ui.waitUntil(5000) { ui.waitForIdle(); player.getMediaItemAt(1).song().title == "Farol" }
            ui.runOnIdle { assertEquals(false,player.getMediaItemAt(1).automatic) }
        } finally { ui.runOnIdle { engine.close() } }
    }

    @Test fun switchesFullscreenStylesAndQueue() {
        val app=RuntimeEnvironment.getApplication() as Aurral
        ui.runOnIdle { player.setMediaItem(Track(8,2,"Faixa teste","Lua").media(app.session!!.url)) }
        waitText("Faixa teste")
        ui.onNodeWithText("Faixa teste").performClick()
        ui.onNodeWithContentDescription("Tela cheia").performClick()
        waitText("Letras")
        ui.onNodeWithText("Fila").performClick()
        waitText("Autoplay")
        ui.onNodeWithContentDescription("Estilo e visualizador").performClick()
        ui.onNodeWithText("Beat").performClick()
        ui.onNodeWithText("Minimal").performClick()
        ui.onNodeWithText("Sem visualizador").performClick()
        val prefs=app.getSharedPreferences("appearance",0)
        assertEquals(true,prefs.getBoolean("minimal",false))
        assertEquals(2,prefs.getInt("visualizer",0))
        ui.onNodeWithText("Tabbed").performClick()
        ui.onNodeWithText("Chill").performClick()
        ui.onNodeWithText("Tela sempre ativa").performClick()
        ui.onNode(hasText("Faixa teste") and hasAnyAncestor(isDialog())).performClick()
        waitText("Autoplay")
    }

    @Test fun persistsOledAndAccent() {
        val prefs=RuntimeEnvironment.getApplication().getSharedPreferences("appearance",0)
        ui.onNodeWithContentDescription("Conta").performClick()
        ui.onNodeWithText("Personalização").performClick()
        ui.onNodeWithText("OLED").performClick()
        ui.onNodeWithContentDescription("Destaque e ícones · Verde").performClick()
        assertEquals(true,prefs.getBoolean("oled",false))
        assertEquals(1,prefs.getInt("accent",0))
    }

    @Test fun libraryGridRetainsMenusAndSearch() {
        ui.onNodeWithContentDescription("Exibir grade").performClick()
        ui.onNodeWithContentDescription("Opções de Onda").assertExists()
        ui.onNodeWithContentDescription("Pesquisar biblioteca").performClick()
        ui.onNodeWithText("Filtrar biblioteca").assertExists()
        ui.onNodeWithText("Álbuns").performScrollTo().performClick()
        waitText("Maré")
        ui.onNodeWithContentDescription("Exibir lista").performClick()
        ui.onNodeWithText("Maré").assertExists()
    }
    @Test fun settingsSeparateStreamingLimitsAndAbout() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        ui.onNodeWithText("Mais").performClick()
        ui.onNodeWithText("Configurações").performClick()
        ui.onNodeWithText("Qualidade do streaming").performClick()
        ui.onNodeWithText("Wi-Fi").performClick()
        ui.onNodeWithText("256 kbps").performClick()
        ui.onNodeWithText("Dados móveis").performClick()
        ui.onNodeWithText("64 kbps").performClick()
        ui.runOnIdle {
            assertEquals(256,app.streamRate(StreamNetwork.WIFI))
            assertEquals(64,app.streamRate(StreamNetwork.MOBILE))
        }
        ui.onNodeWithContentDescription("Voltar").performClick()
        ui.onNodeWithText("Sobre").performScrollTo().performClick()
        ui.onNodeWithText("Aurral Android no GitHub").assertExists()
        ui.onNodeWithText("Aurral no GitHub").assertExists()
        ui.onNodeWithText("Verificar atualizações").performScrollTo().assertIsDisplayed()
    }

    @Test fun expandedPlayerArtistChooserOpensArtistWithoutReplacingQueue() {
        val session = (RuntimeEnvironment.getApplication() as Aurral).session!!
        ui.runOnIdle { player.setMediaItem(Track(8,2,"Teste","Banda Azul feat. Lua","Maré").media(session.url)) }
        waitText("Teste")
        ui.onNodeWithText("Teste").performClick()
        waitText("Tocando agora")
        ui.onNode(hasText("Banda Azul feat. Lua") and hasAnyAncestor(isDialog()) and hasClickAction()).performClick()
        waitText("Escolha o artista")
        ui.onNodeWithText("Lua").assertExists()
        ui.onNode(hasText("Banda Azul") and hasAnyAncestor(isDialog())).performClick()
        waitText("Maré")
        ui.waitUntil(5000) { ui.onAllNodesWithText("Tocando agora").fetchSemanticsNodes().isEmpty() }
        ui.onAllNodesWithText("Banda Azul").onFirst().assertIsDisplayed()
        ui.runOnIdle { assertEquals(8L,player.currentMediaItem!!.song().id) }
    }

    @Test fun expandedTitleOpensAlbum() {
        val session = (RuntimeEnvironment.getApplication() as Aurral).session!!
        ui.runOnIdle { player.setMediaItem(Track(8,2,"Teste","Banda Azul","Maré").media(session.url)) }
        waitText("Teste")
        ui.onNodeWithText("Teste").performClick()
        waitText("Tocando agora")
        ui.onNode(hasText("Teste") and hasAnyAncestor(isDialog()) and hasClickAction()).performClick()
        waitText("Tocar")
        ui.onNodeWithText("Onda").assertIsDisplayed()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun playerPinsQualityForSeeksAndDownloadStillUsesOriginal() {
        val app = RuntimeEnvironment.getApplication() as Aurral
        val session = app.session!!
        val track = Track(8,2,"Onda","Lua")
        val files = Offline(app.noBackupFilesDir,session)
        val prefs = app.getSharedPreferences("streaming",0)
        val factory = app.audioSources()
        val spec = androidx.media3.datasource.DataSpec.Builder().setUri(track.stream(session.url).toString()).build()
        try {
            prefs.edit().putInt("mobile",96).putInt("wifi",96).apply()
            val source = factory.createDataSource()
            try { source.open(spec) } finally { source.close() }
            prefs.edit().putInt("mobile",192).putInt("wifi",192).apply()
            try { source.open(spec.subrange(1)) } finally { source.close() }
            val next = factory.createDataSource()
            try { next.open(spec) } finally { next.close() }
            kotlinx.coroutines.runBlocking { files.download(app.api,session,track) }
            assertEquals(listOf("96","96","192","raw"),streamingRates.toList())
        } finally { files.clear(); prefs.edit().clear().apply() }
    }
}
