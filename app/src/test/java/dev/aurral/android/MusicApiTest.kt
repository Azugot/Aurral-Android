package dev.aurral.android

import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*

class MusicApiTest {
    private val server = MockWebServer()
    private val session = Session(server.url("/music/"), "ana", "secret")
    private val api = AurralApi()
    private val song = Track(8, 2, "Ilha & mar", "Lua", "Noite")
    private fun reply(body: String) = server.enqueue(MockResponse().setBody(body))
    @After fun stop() = server.shutdown()

    @Test fun discoverMixKeepsUnownedRowsOutOfQueue() = runBlocking {
        reply("""{"mixes":[{"provider":"mix","id":"daily:1","name":"Daily Mix","trackCount":2,
            "artworkUrl":"/api/discover/playlists/mix/daily:1/cover"}]}""")
        val mix = api.browseLists(session,true).single()
        assertEquals("/music/api/discover/playlists/made-for-you",server.takeRequest().path)
        assertNotNull(artworkUrl(session.url,mix.art))
        reply("""{"tracks":[{"trackName":"Rain","owned":null},
            {"trackName":"Sun","owned":{"libraryTrackId":8,"libraryAlbumId":2}}]}""")
        val data = api.contents(session,mix)
        assertEquals("/music/api/discover/playlists/mix/daily:1",server.takeRequest().path)
        assertEquals(listOf(false,true),data.entries.map { it.ready })
        assertEquals("Sun",data.playable.single().title)
        assertEquals(1,data.unavailable)
    }

    @Test fun playlistJobsKeepOrderDuplicatesAndHistoryPolicy() = runBlocking {
        reply("""{"staticPlaylists":[{"name":"Mix","id":"m","importSource":{"syncEnabled":true}}],
            "flows":[{"id":"f","name":"Noite","recordHistory":false}]}""")
        val lists = api.lists(session)
        assertTrue(lists.first().synced)
        assertTrue(lists.last().flow)
        assertEquals("/music/api/playlists/status", server.takeRequest().path)
        reply("""[{"id":"library:8","trackName":"Sol","status":"done"},{"id":"4","status":"pending"},
            {"id":"library:8","trackName":"Sol","status":"done"},{"id":"j","trackName":"Mar","status":"done"}]""")
        val content = api.contents(session, lists.last())
        assertEquals("/music/api/playlists/jobs/f", server.takeRequest().path)
        assertEquals(1, content.unavailable)
        assertEquals(listOf("Sol","Sol","Mar"), content.playable.map { it.title })
        val first = content.playable.first()
        assertFalse(first.recordHistory)
        assertEquals("/music/api/playlists/stream/library:8", first.stream(session.url).encodedPath)
        api.record(session, first, 90000, 123456)
        assertEquals(2, server.requestCount)
    }

    @Test fun createsPlaylistAndAddsOnlyToEditableLists() = runBlocking {
        reply("""{"success":true}""")
        api.addTrack(session, song, null, "  Festa  ")
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("Bearer secret", req.getHeader("Authorization"))
        val json = JSONObject(req.body.readUtf8())
        assertEquals("Festa", json.getString("name"))
        assertFalse(json.getBoolean("downloadMissing"))
        assertEquals(8, json.getJSONArray("tracks").getJSONObject(0).getInt("libraryTrackId"))
        val list = MusicList("a b", "Mix", false, null, false, true)
        reply("""{"success":true}""")
        api.addTrack(session, song, list)
        assertEquals("/music/api/playlists/static-playlists/a%20b/tracks", server.takeRequest().path)
        for (blocked in listOf(list.copy(synced = true), list.copy(flow = true))) {
            assertTrue(runCatching { api.addTrack(session, song, blocked) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun reviewUsesJobPermissionsAndCorrectEndpoints() = runBlocking {
        reply("""{"items":[{"children":[{"status":"blocked","jobId":"z","canReview":true,"trackName":"A"},
            {"status":"blocked","jobId":"w","canReview":false},{"status":"completed"}]}],"matching":2,"paused":true}""")
        val page = api.activity(session, Feed.REVIEW, 0, true)
        assertEquals("review", server.takeRequest().requestUrl!!.queryParameter("status"))
        assertTrue(page.paused && page.hasNext)
        assertEquals(2, page.rows.size)
        val row = page.rows[0]
        assertTrue(row.canReview)
        assertTrue(runCatching { api.decide(session, page.rows[1], Decision.APPROVE) }.isFailure)
        assertTrue(runCatching { api.decide(session, row, Decision.CANCEL) }.isFailure)
        for (action in listOf(Decision.APPROVE, Decision.DENY)) {
            reply("""{"success":true}""")
            api.decide(session, row, action)
            assertEquals("/music/api/playlists/jobs/z/" + action.path, server.takeRequest().path)
        }
    }

    @Test fun stagingStreamStaysOnServer() {
        fun call(path: String) = api.streamCall(session, Request.Builder().url(session.url.resolve(path)!!).build())
        assertEquals("Bearer secret", call("api/playlists/staging-stream/42").request().header("Authorization"))
        assertThrows(IOException::class.java) { call("https://example.org/music/api/playlists/stream/42") }
        assertThrows(IOException::class.java) { call("/api/playlists/stream/42") }
        assertThrows(IllegalArgumentException::class.java) { session.url.withId("../logout") }
    }

    @Test fun handlesTimedPlainAndMissingLyrics() = runBlocking {
        reply("""{"lyrics":{"synced":true,"lines":[{"start":500,"value":"Oi"},{"start":3000,"value":"Fim"}]}}""")
        val lines = api.lyrics(session, song, 90000)
        val url = server.takeRequest().requestUrl!!
        assertEquals(song.title, url.queryParameter("title"))
        assertEquals("8", url.queryParameter("libraryTrackId"))
        assertEquals(-1, lines.lineAt(499))
        assertEquals(0, lines.lineAt(500))
        assertEquals(1, lines.lineAt(3001))
        reply("""{"lyrics":{"synced":false,"lines":[{"start":0,"value":"Texto"}]}}""")
        assertEquals(Verse(null,"Texto"), api.lyrics(session, song, 0).single())
        reply("""{"lyrics":null}""")
        assertTrue(api.lyrics(session, song, 0).isEmpty())
    }

    @Test fun savesQueueWithoutTokensAndIsolatesAccountAndServer() {
        val state = SavedQueue(listOf(song, song.copy(job="e",recordHistory=false,automatic=true)), 1, 13242, 2, true, 2300, false)
        val json = state.encode(session)
        assertFalse(json.contains("secret"))
        assertFalse(json.contains(session.url.toString()))
        val latest = state.copy(position = 19222, index = 0)
        val data = state.encode(session, "v1")
        assertEquals(latest, SavedQueue.decode(data, session, latest.progress("v1")))
        assertEquals(state, SavedQueue.decode(data, session, latest.progress("old")))
        assertEquals(state, SavedQueue.decode(json, session))
        assertNull(SavedQueue.decode(json, Session(session.url, "bia", "secret")))
        assertNull(SavedQueue.decode(json, Session(server.url("/other/"), "ana", null)))
        assertNull(SavedQueue.decode("{}", session))
        assertNull(SavedQueue.decode(state.copy(index=2).encode(session), session))
    }

    @Test fun subscribesOnlyToActivityChannels() = runBlocking {
        val subscribed = java.util.concurrent.atomic.AtomicReference<String>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : okhttp3.WebSocketListener() {
            override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                subscribed.set(text)
                webSocket.send("""{"channel":"downloads"}""")
            }
        }))
        withTimeout(5000) { api.activityEvents(session).first() }
        assertEquals("/music/ws?token=secret", server.takeRequest().path)
        assertEquals("subscribe", JSONObject(subscribed.get()).getString("type"))
        assertEquals("""["downloads","library"]""", JSONObject(subscribed.get()).getJSONArray("channels").toString())
    }

    @Test fun historyThresholdAndPagination() = runBlocking {
        assertFalse(qualifies(30000, 30000))
        assertFalse(qualifies(60000, 29999))
        assertTrue(qualifies(60000, 30000))
        assertTrue(qualifies(900000, 240000))
        reply("""{"event":{}}""")
        api.record(session, song, 60000, 1734000000000)
        val sent = JSONObject(server.takeRequest().body.readUtf8())
        assertEquals("android", sent.getString("source"))
        assertEquals(song.title, sent.getString("title"))
        reply("""{"events":[{"title":"Lua","artist":"Banda","playedAt":1734000000000}]}""")
        assertEquals(Listen("Lua", "Banda", 1734000000000), api.plays(session, 25).single())
        assertEquals("25", server.takeRequest().requestUrl!!.queryParameter("offset"))
    }

    @Test fun artistImageFormats() = runBlocking {
        val id = "01234567-89ab-4def-8012-3456789abcde"
        val cache = "a".repeat(64) + ".jpg"
        reply("""{"recommendations":[{"id":"$id","name":"Vento","imageUrl":"$cache"}]}""")
        val row = api.discovery(session).single()
        assertEquals("/music/api/image-proxy/$cache", artworkUrl(session.url,row.image)!!.encodedPath)
        assertEquals("/music/api/artists/$id/image", artworkUrl(session.url,row.alternate)!!.encodedPath)
        assertNull(artworkUrl(session.url,"https://other.example/api/artists/$id/image"))
        reply("""{"recommendations":[{"navigateTo":"$id","name":"Vento"}]}""")
        assertEquals(row.alternate,api.discovery(session).single().alternate)
    }

    @Test fun offlineCopiesAreScopedAndIncompleteResponsesAreRejected() = runBlocking {
        val root = java.nio.file.Files.createTempDirectory("offline").toFile()
        val files = Offline(root,session)
        try {
            server.enqueue(MockResponse().setHeader("Content-Type","text/html").setBody("<html>login</html>"))
            assertTrue(runCatching { files.download(api,session,song) }.isFailure)
            assertTrue(files.list().isEmpty())
            server.enqueue(MockResponse().setHeader("Content-Type","audio/flac").setBody("fLaC"))
            files.download(api,session,song)
            files.download(api,session,song)
            assertEquals(2,server.requestCount)
            assertEquals(song to 4L,files.list().single())
            assertTrue(Offline(root,Session(session.url,"bia","key")).list().isEmpty())
            assertNull(files.resolve(session.url.resolve("api/playlists/staging-stream/2/8")!!.toString()))
            files.remove(song)
            assertTrue(files.list().isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun controlsSelectedDeviceOverWebSocket() = runBlocking {
        val requests = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : okhttp3.WebSocketListener() {
            override fun onMessage(webSocket: okhttp3.WebSocket, text: String) {
                val msg = JSONObject(text)
                requests.add(msg)
                when (msg.text("type")) {
                    "player_hello" -> webSocket.send("""{"channel":"player-connect","type":"player_roster","devices":[{"clientId":"desk"}]}""")
                    "player_command" -> webSocket.send("""{"channel":"player-connect","type":"player_command_result","ok":true,"requestId":"req"}""")
                }
            }
        }))
        lateinit var socket: okhttp3.WebSocket
        val result = withTimeout(5000) {
            api.connectPlayer(session,"mobile") { socket = it }.first {
                if (it.text("type") == "player_roster") {
                    socket.send(remoteCommand(it.objects("devices").single().text("clientId"),"req","seek",31.5))
                }
                it.text("type") == "player_command_result"
            }
        }
        assertTrue(result.getBoolean("ok"))
        assertEquals("player-connect",requests[0].getJSONArray("channels").getString(0))
        assertEquals(1,requests[1].getInt("version"))
        assertEquals("desk",requests.last().text("targetClientId"))
        assertEquals(31.5,requests.last().getJSONObject("command").getDouble("position"),0.0)
    }

    @Test fun offlinePlaylistPreservesOrderAndDuplicates() = runBlocking {
        val root = java.nio.file.Files.createTempDirectory("groups").toFile()
        try {
            val files = Offline(root,session)
            val other = Track(0,0,"Livre","Vento",job = "library:98",recordHistory = false)
            val songs = listOf(other,song,other)
            for (track in songs.distinct()) {
                server.enqueue(MockResponse().setHeader("Content-Type","audio/mpeg").setBody("data"))
                files.download(api,session,track)
            }
            files.saveGroup("list:x","Mix",songs)
            val all = files.list().map { it.first }
            assertEquals(songs,files.collections(all).single().second)
            assertEquals("data",files.resolve(other.stream(session.url).toString())?.readText())
            assertNull(files.resolve(session.url.resolve("api/playlists/staging-stream/library:98")!!.toString()))
            files.remove(other)
            assertEquals(listOf(song),files.collections(files.list().map { it.first }).single().second)
        } finally { root.deleteRecursively() }
    }
    @Test fun playlistReusesFortyOfFiftySevenLocalTracks() = runBlocking {
        val root = java.nio.file.Files.createTempDirectory("reuse").toFile()
        try {
            val files = Offline(root,session)
            val tracks = (1L..57L).map { song.copy(id=it,title="Song $it") }
            for (track in tracks.take(40)) {
                server.enqueue(MockResponse().setHeader("Content-Type","audio/mpeg").setBody("music"))
                files.download(api,session,track)
                files.keepSingle(track)
            }
            val jobs = tracks.map { it.copy(job="entry-${it.id}") }
            val missing = files.planGroup("list:test","Road trip",jobs)
            assertEquals(jobs.drop(40),missing)
            for (track in missing) {
                server.enqueue(MockResponse().setHeader("Content-Type","audio/mpeg").setBody("music"))
                files.download(api,session,track)
            }
            assertEquals(57,server.requestCount)
            assertTrue(files.planGroup("list:test","Road trip",jobs).isEmpty())
            val all = files.list().map { it.first }
            assertEquals(57,files.localGroups(all).single().tracks.size)
            assertEquals(57,files.cachedGroups(all,false).single { it.title=="Noite" }.tracks.size)
            files.removeGroup(digest("list:test"))
            assertEquals(40,files.list().size)
        } finally { root.deleteRecursively() }
    }

    @Test fun removingCollectionKeepsOtherGroupsAndSingles() = runBlocking {
        val root = java.nio.file.Files.createTempDirectory("toggle").toFile()
        try {
            val files = Offline(root,session)
            val shared = song.copy(id = 9)
            val single = song.copy(id = 10)
            files.saveGroup("album:2","Noite",listOf(song,shared,single))
            files.saveGroup("list:p","Lua",listOf(shared,shared))
            for (track in listOf(song,shared,single)) {
                server.enqueue(MockResponse().setHeader("Content-Type","audio/mpeg").setBody("music"))
                files.download(api,session,track)
            }
            files.keepSingle(single)
            val restored = Offline(root,session)
            assertEquals(2,restored.savedGroups().count { it.value })
            assertEquals(restored.savedGroups(),restored.savedGroups(listOf(song,shared,single)))
            assertEquals(false,restored.savedGroups(listOf(song,single)).getValue(digest("list:p")))
            assertEquals(listOf(song),restored.removeGroup(digest("album:2")))
            assertEquals(listOf(shared,shared),restored.collections(restored.list().map { it.first }).single().second)
            assertEquals(listOf(shared),restored.removeGroup(digest("list:p")))
            assertEquals(single,restored.list().single().first)
        } finally { root.deleteRecursively() }
    }
    @Test fun radioRespectsAurralSeedAndDeduplicates() = runBlocking {
        reply("""{"tracks":[{"id":"8","libraryAlbumId":2},{"libraryTrackId":13,"libraryAlbumId":6,"title":"Maré","artist":"Lua"},
            {"id":"13","libraryAlbumId":6},{"id":"77","streamPath":"https://invalid/"}]}""")
        val tracks=api.radio(session,song.seed(),listOf("8","10"))
        assertEquals("Maré",tracks.single().title)
        assertEquals("/music/api/library/stream/6/13",tracks.single().stream(session.url).encodedPath)
        val request=server.takeRequest()
        assertEquals("/music/api/library/radio",request.path)
        assertEquals("POST",request.method)
        val body=JSONObject(request.body.readUtf8())
        assertEquals("8",body.getJSONArray("trackIds").getString(0))
        assertEquals("10",body.getJSONArray("exclude").getString(1))
    }

    @Test fun beatRespondsToBassAndDecaysWithoutAudio() {
        val bass=BassEnvelope()
        val treble=BassEnvelope()
        for(i in 0 until 800) {
            bass.sample(kotlin.math.sin(i*2*Math.PI*60/48000).toFloat(),48000)
            treble.sample(kotlin.math.sin(i*2*Math.PI*6000/48000).toFloat(),48000)
        }
        assertTrue(bass.strength > .8f)
        assertTrue(treble.strength < .3f)
        repeat(48000) { bass.sample(0f,48000) }
        assertTrue(bass.strength < .01f)
    }
}
