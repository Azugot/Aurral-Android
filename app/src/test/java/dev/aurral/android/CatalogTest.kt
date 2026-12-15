package dev.aurral.android

import androidx.media3.common.Player
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    private val server = MockWebServer()
    private val base = server.url("/music/")
    private val api = AurralApi()
    private val session = Session(base, "ana", "abc")
    private val release = Release("Uma edição", "Banda", "album-mbid", "artist-mbid")
    private fun reply(body: String, status: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(status).setBody(body))
    }
    @After fun close() = server.shutdown()

    @Test fun libraryArtistToAlbumToTrack() = runBlocking {
        val groups = """"artists":[{"id":4,"name":"Quarteto"}],"albums":[{"id":6,"title":"Ao vivo","artistId":4}]"""
        reply("""{"page":1,"hasMore":false,$groups}""")
        val artist = api.library(session, "", kind = "artists").cards.single()
        assertEquals(CardItem(4,"Quarteto",artist=true), artist)
        assertEquals("artists", server.takeRequest().requestUrl!!.queryParameter("kind"))
        reply("""{"page":1,"hasMore":false,$groups}""")
        val album = api.library(session, "", kind = "albums", parent = artist).cards.single()
        assertEquals(CardItem(6,"Ao vivo","Quarteto"), album)
        assertEquals("4", server.takeRequest().requestUrl!!.queryParameter("artistId"))
        reply("""{"page":1,"hasMore":false,$groups,"tracks":[
            {"id":8,"title":"Luar","identityKey":"abc","userFavorite":true,"available":true,
             "files":[{"available":true,"albumId":12},{"available":true,"albumId":6}]}]}""")
        val song = api.library(session, "", parent = album).tracks.single()
        assertEquals(Track(8,6,"Luar","Quarteto","Ao vivo","song:abc",true), song)
        val url = server.takeRequest().requestUrl!!
        assertEquals("album", url.queryParameter("sort"))
        assertEquals("6", url.queryParameter("albumId"))
    }

    @Test fun homeFollowsServerOrderingAndSkipsMissingAlbums() = runBlocking {
        reply("""{"rails":{"newest":[7,3,5,7],"plays":[5],"random":[]},
            "albums":[{"id":5,"title":"A"},{"id":7,"title":"B"}]}""")
        val shelves = api.home(session)
        assertEquals(2, shelves.size)
        assertEquals(listOf("B","A"), shelves.first().albums.map { it.title })
        assertEquals("/music/api/library/home?limit=12", server.takeRequest().path)
    }

    @Test fun personalizedArtistsFallBackToGlobal() = runBlocking {
        reply("""{"recommendations":[],"globalTop":[{"name":"Sol","image":null,"tags":["rock"]}]}""")
        assertEquals(Suggestion("Sol","rock",""), api.discovery(session).single())
        assertEquals("/music/api/discover?limit=16", server.takeRequest().path)
        reply("""{"recommendations":[{"name":"Norte","sourceArtist":"Sul"}]}""")
        assertEquals("Por ouvir Sul",api.discovery(session).single().reason)
    }

    @Test fun searchKeepsOnlyPlayableLocalTracks() = runBlocking {
        reply("""{"artists":[{"name":"Lua","libraryId":"4"}],"albums":[{"title":"Luar","libraryId":"7"}],
            "tracks":[{"id":"9","libraryAlbumId":"7","title":"Lua","streamPath":"/library/stream/7/9"},
            {"id":"11","libraryAlbumId":"7","streamPath":null}]}""")
        val results = api.searchResults(session, "Lúa & A", true)
        assertEquals(9L, results.tracks.single().id)
        assertEquals(4L, results.artists.single().id)
        assertEquals(7L, results.albums.single().id)
        val url = server.takeRequest().requestUrl!!
        assertEquals("/music/api/search/library", url.encodedPath)
        assertEquals("Lúa & A", url.queryParameter("q"))
    }

    @Test fun unifiedSearchDeduplicatesAlbumAndExcludesUnknownTrackIds() = runBlocking {
        reply("""{"status":"ok","albums":[
            {"title":"A","id":"x","artistName":"N","artistMbid":"a"},
            {"title":"B","id":"y","artistName":"N","artistMbid":"a","inLibrary":true}],
            "tracks":[{"albumMbid":"x","albumTitle":"A","artistName":"N","artistMbid":"a"},
            {"id":"recording-mbid","title":"T","libraryAlbumId":"7","libraryTrackId":"8","streamPath":"/library/stream/7/8"}]}""")
        val results = api.searchResults(session,"N",false)
        assertEquals("/music/api/search/unified", server.takeRequest().requestUrl!!.encodedPath)
        assertEquals(8L,results.tracks.single().id)
        assertEquals(2,results.releases.size)
        assertTrue(results.releases.first().requestable)
        assertFalse(results.releases.last().requestable)
    }

    @Test fun onlySendFavoritesToAuthenticatedServer() = runBlocking {
        for (enabled in listOf(true,false)) {
            reply("""{"changedIds":["song:mbid:a"]}""")
            api.favorite(session,"song:mbid:a",enabled)
            val request = server.takeRequest()
            assertEquals("POST",request.method)
            assertEquals("/music/api/library/favorites", request.path)
            assertEquals("Bearer abc",request.getHeader("Authorization"))
            val body = JSONObject(request.body.readUtf8())
            assertEquals(enabled,body.getBoolean("starred"))
            assertEquals("song:mbid:a",body.getJSONArray("ids").getString(0))
        }
    }

    @Test fun albumRequestUsesMbidsAndDistinguishesQueueFromSave() = runBlocking {
        for (queued in listOf(true,false)) {
            reply("""{"success":true,"queued":$queued}""",201)
            assertEquals(queued,api.requestAlbum(session,release))
            val request = server.takeRequest()
            assertEquals("/music/api/library/albums/request",request.path)
            assertEquals("POST",request.method)
            val data = JSONObject(request.body.readUtf8())
            assertEquals(release.mbid,data.getString("albumMbid"))
            assertEquals(release.artistMbid,data.getString("artistMbid"))
            assertEquals(release.title,data.getString("albumName"))
            assertEquals(release.artist,data.getString("artistName"))
        }
    }

    @Test fun blocksInvalidOrOwnedReleasesAndRespectsServerPermissions() {
        for (bad in listOf(release.copy(owned = true),release.copy(artistMbid = ""))) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { api.requestAlbum(session,bad) } }
        }
        assertEquals(0,server.requestCount)
        reply("{}",403)
        val err = assertThrows(HttpError::class.java) { runBlocking { api.requestAlbum(session,release) } }
        assertEquals(403,err.status)
    }

    @Test fun artStaysOnOriginalServerIncludingSubpath() {
        val path = artworkUrl(base,"/api/image-proxy/xyz.jpg")!!
        assertEquals("/music/api/image-proxy/xyz.jpg",path.encodedPath)
        assertNotNull(artworkUrl(base,"/api/artists/release-group/album-1/cover/image?artist=A&title=B"))
        assertNull(artworkUrl(base,"https://external.test/image.jpg"))
        assertNull(artworkUrl(base,"/api/auth/me"))
        val client = api.artworkClient(session)
        reply("image")
        client.newCall(Request.Builder().url(artworkUrl(base,albumImage(33))!!).build()).execute().use {
            assertTrue(it.isSuccessful)
        }
        val request = server.takeRequest()
        assertEquals("/music/api/library/albums/33/cover?w=128",request.path)
        assertEquals("Bearer abc",request.getHeader("Authorization"))
        assertThrows(IOException::class.java) {
            client.newCall(Request.Builder().url(server.url("/api/auth/me")).build()).execute().close()
        }
        assertEquals(1,server.requestCount)
    }

    @Test fun playbackDisplayAndRepeatModes() {
        assertEquals("0:00",timeLabel(-1L))
        assertEquals("3:05",timeLabel(185999L))
        assertEquals(Player.REPEAT_MODE_ALL,nextRepeat(Player.REPEAT_MODE_OFF))
        assertEquals(Player.REPEAT_MODE_ONE,nextRepeat(Player.REPEAT_MODE_ALL))
        assertEquals(Player.REPEAT_MODE_OFF,nextRepeat(Player.REPEAT_MODE_ONE))
    }
    @Test fun offlineTilesAvoidDuplicatesAndRespectSearchAndSort() {
        val a = Track(1,2,"Zeta","Sol")
        val b = Track(2,3,"Brisa","Mar")
        val screen = Screen(tracks = listOf(a,b),groups = listOf(
            SavedGroup("a","Ilha",listOf(a),"Single",30),
            SavedGroup("b","Azul",listOf(a,a),"Playlist",40)),savedDates = mapOf(b.key to 50L))
        assertEquals(listOf("Brisa","Azul","Ilha"),screen.tiles(0,false).map { it.title })
        assertEquals(listOf("Azul","Brisa","Ilha"),screen.tiles(0,true).map { it.title })
        assertEquals(2,screen.tiles(1,false).single().songs.size)
        assertEquals("Single",screen.tiles(2,false).single().kind)
        assertEquals(2,screen.tiles(3,false).size)
        assertEquals("Azul",screen.copy(query = "zul",tracks = emptyList()).tiles(0,false).single().title)
    }

    @Test fun releaseLabelsPreferExplicitMetadata() {
        assertEquals("Álbum",releaseKind("Album",1,false))
        assertEquals("Single",releaseKind("single",4,false))
        assertEquals("EP",releaseKind("EP",7,false))
        assertEquals("Playlist",releaseKind("",1,true))
        assertEquals("EP",releaseKind("",5,false))
    }
}
