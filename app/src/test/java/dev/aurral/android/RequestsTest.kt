package dev.aurral.android

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RequestsTest {
    @Test fun partialAlbumUsesCatalogAndOnlyRequestsMissingSongs() = runBlocking {
        MockWebServer().use { server ->
            val api = AurralApi()
            val session = Session(server.url("/music/"),"user","token")
            val album = CardItem(8,"Divisions","Starset",groupId="dz-123")
            val partial = Screen(parent=album, entries=listOf(
                PlaylistEntry("1","Manifest","Starset",true),
                PlaylistEntry("2","Echo","Starset",true)))
            server.enqueue(MockResponse().setBody("""[{"title":"MANIFEST"},{"title":"Echo"},
                {"title":"Where the Skies End"},{"title":"Where the Skies End"}]"""))
            val result = api.completeAlbum(session,partial)
            val lookup = server.takeRequest().requestUrl!!
            assertEquals("dz-123",lookup.queryParameter("releaseGroupMbid"))
            assertNull(lookup.queryParameter("albumId"))
            val row = result.missingTracks().single()
            assertEquals("Where the Skies End",row.title)
            server.enqueue(MockResponse().setResponseCode(202).setBody("""{"success":true}"""))
            assertTrue(api.requestOne(session,row,album.title,null).getBoolean("success"))
            val request = server.takeRequest()
            assertEquals("POST",request.method)
            assertEquals("/music/api/library/downloads/track",request.path)
            val body = JSONObject(request.body.readUtf8())
            assertFalse(body.has("libraryTrackId"))
            assertEquals("Divisions",body.getString("albumName"))
            assertEquals("Starset",body.getString("artistName"))
            assertEquals(row.title,body.getString("trackName"))
        }
    }

    @Test fun playlistIgnoresOwnedAndDuplicateSongsButKeepsDifferentArtists() {
        val row = PlaylistEntry("a","Echo","Starset",false)
        val other = row.copy(id="b",artist="Other")
        assertEquals(listOf(other),Screen(entries=listOf(row,row.copy(ready=true),other,other)).missingTracks())
    }

    @Test fun folderCannotEscapeRoot() {
        val song=Track(1,2,"Song","Artist","..")
        assertEquals("Singles",song.folderName())
        assertEquals("A_B",song.copy(album="A/B").folderName())
    }
}
