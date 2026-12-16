package dev.aurral.android

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StreamingTest {
    @Test fun networkTransportTakesPriorityOverMetering() {
        assertEquals(StreamNetwork.WIFI, streamNetwork(false, true, true))
        assertEquals(StreamNetwork.MOBILE, streamNetwork(true, false, false))
        assertEquals(StreamNetwork.MOBILE, streamNetwork(false, false, true))
        assertEquals(StreamNetwork.WIFI, streamNetwork(false, false, false))
    }

    @Test fun streamingLimitIsSeparateFromDownloadAndDoesNotChangeTheOriginalUrl() {
        MockWebServer().use { server ->
            val session = Session(server.url("/music/"), "ana", "test")
            val api = AurralApi()
            for (song in listOf(Track(5,2,"A","B"), Track(0,0,"A","B",job="library:5"))) {
                val source = song.stream(session.url)
                for (rate in listOf(96, 320, 0)) {
                    server.enqueue(MockResponse().setBody("track"))
                    api.streamCall(session, Request.Builder().url(source.forPlayback(rate)).build()).execute().close()
                    val request = server.takeRequest()
                    assertEquals("Bearer test", request.getHeader("Authorization"))
                    assertEquals(rate.takeIf { it > 0 }?.toString(), request.requestUrl!!.queryParameter("maxBitRate"))
                    assertEquals(source.encodedPath, request.requestUrl!!.encodedPath)
                }
                assertNull(source.query)
            }
        }
    }

    @Test fun githubReleaseOrderAndChannel() {
        val versions = JSONArray("""[{"tag_name":"v0.14.0-dev"},{"tag_name":"v0.9.0"},
            {"tag_name":"v0.14.0"},{"tag_name":"v0.15.0-dev","prerelease":true},
            {"tag_name":"v1.0.0","draft":true},{"tag_name":"v2.0.0/path"}]""")
        assertEquals("v0.15.0-dev", newerTag("0.14.0-dev", versions))
        assertEquals("v0.14.0", newerTag("0.9.0", versions))
        assertNull(newerTag("0.14.0",versions))
        assertNull(newerTag("0.15.0-dev",versions))
    }

    @Test fun listedCreditsPreserveBandNamesAndDeduplicate() {
        val names = JSONObject("""{"artists":[{"name":"A & B"},"Sol","sol"]}""").credits()
        assertEquals(listOf("A & B","Sol"), Track(1,2,"Rain","A & B feat. Sol",credits=names).artistNames())
        assertEquals(listOf("Ana","Sol","Bia"), Track(1,2,"Rain","Ana feat. Sol, Bia").artistNames())
    }
}
