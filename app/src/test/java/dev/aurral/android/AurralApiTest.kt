package dev.aurral.android

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class AurralApiTest {
    private val server = MockWebServer()
    private val base = server.url("/musica/")
    private val api = AurralApi()
    private val session = Session(base, "ana", "abc")
    private val auth = """{"user":{"id":42,"username":"ana"},"token":"abc","expiresAt":123456789}"""
    private fun reply(body: String, status: Int = 200) {
        server.enqueue(MockResponse().setResponseCode(status).setBody(body))
    }

    @After fun stop() = server.shutdown()

    @Test fun normalizesSubdirectoryAndForbidsInsecureUrls() {
        assertEquals("https://music.test:4430/path/", serverUrl(" music.test:4430/path ").toString())
        for (value in listOf("http://music.test", "https://u:p@music.test", "music.test?token=t", "music.test#frag", " ")) {
            assertThrows(java.io.IOException::class.java) { serverUrl(value) }
        }
    }

    @Test fun bootstrapReadsCapabilitiesIndependentlyOfBuild() = runBlocking {
        reply("""{"api":{"version":2,"features":["pairing","newFeature"]},"appVersion":"3.4.0","oidcOnly":true}""")
        val result = api.bootstrap(base)
        assertEquals("/musica/api/health/bootstrap", server.takeRequest().path)
        assertTrue(result.pairing)
        assertFalse(result.password)
        assertEquals("3.4.0", result.version)
    }

    @Test fun rejectsUnsupportedApiBeforeLogin() {
        reply("""{"api":{"version":3}}""")
        assertThrows(Incompatible::class.java) { runBlocking { api.bootstrap(base) } }
        assertEquals(1, server.requestCount)
    }

    @Test fun passwordLoginAndRestoration() = runBlocking {
        reply(auth)
        val response = api.login(Server(base, "3.4.0", false, true), " ana ", " p&ss ")
        assertEquals("abc", response.token)
        val login = server.takeRequest()
        assertEquals("POST", login.method)
        assertEquals("/musica/api/auth/login", login.path)
        val sent = JSONObject(login.body.readUtf8())
        assertEquals("ana", sent.getString("username"))
        assertEquals(" p&ss ", sent.getString("password"))
        reply("""{"user":{"username":"ana"}}""")
        api.verify(response)
        val me = server.takeRequest()
        assertEquals("Bearer abc", me.getHeader("Authorization"))
        assertEquals("/musica/api/auth/me", me.path)
    }

    @Test fun pairingNormalizesCode() = runBlocking {
        reply(auth)
        val response = api.pair(Server(base, "3.4.0", true, false), "abcde-12345")
        val request = server.takeRequest()
        assertEquals("/musica/api/auth/pair", request.path)
        assertEquals("ABCDE12345", JSONObject(request.body.readUtf8()).getString("code"))
        assertEquals("ana", response.username)
    }

    @Test fun blocksInvalidCodeLocally() {
        assertThrows(InvalidCode::class.java) {
            runBlocking { api.pair(Server(base, "", true, true), "abc") }
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun searchUsesPlayableFileAndPagedCompactResult() = runBlocking {
        reply("""{"page":2,"hasMore":true,"artists":[{"id":3,"name":"Banda"}],
            "albums":[{"id":7,"artistId":3}],"tracks":[
            {"id":1,"available":false,"files":[]},
            {"id":2,"title":"Faixa","artistName":null,"available":true,"albums":[{"albumId":6}],
             "files":[{"albumId":6,"available":false,"durationMs":1000},{"albumId":7,"available":true,"durationMs":213000}]}
        ]}""")
        val result = api.library(session, "A & B", 2, favorites = true)
        assertEquals(2, result.number)
        assertTrue(result.hasMore)
        assertEquals(Track(2, 7, "Faixa", "Banda", durationMs=213000), result.tracks.single())
        assertEquals("/musica/api/library/stream/7/2", result.tracks.single().stream(base).encodedPath)
        val request = server.takeRequest()
        assertEquals("Bearer abc", request.getHeader("Authorization"))
        val url = request.requestUrl!!
        assertEquals("/musica/api/library", url.encodedPath)
        assertEquals("A & B", url.queryParameter("query"))
        assertEquals("2", url.queryParameter("page"))
        assertEquals("true", url.queryParameter("favorite"))
        assertEquals("true", url.queryParameter("compact"))
        assertEquals("40", url.queryParameter("pageSize"))
    }

    @Test fun reportsExpiredSession() {
        reply("{}", 401)
        val error = assertThrows(HttpError::class.java) { runBlocking { api.verify(session) } }
        assertEquals(401, error.status)
    }

    @Test fun refusesCredentialRedirects() {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", server.url("/redirect")))
        reply(auth)
        val error = assertThrows(HttpError::class.java) {
            runBlocking { api.login(Server(base, "", false, true), "ana", "secret") }
        }
        assertEquals(307, error.status)
        assertEquals(1, server.requestCount)
    }

    @Test fun logoutUsesSessionHeader() = runBlocking {
        reply("""{"success":true}""")
        api.logout(session)
        val request = server.takeRequest()
        assertEquals("/musica/api/auth/logout", request.path)
        assertEquals("POST", request.method)
        assertEquals("Bearer abc", request.getHeader("Authorization"))
    }
}
