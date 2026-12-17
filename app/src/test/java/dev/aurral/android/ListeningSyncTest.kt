package dev.aurral.android

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Aurral::class)
class ListeningSyncTest {
    @Test fun switchesAddressesWithoutChangingAccountOrPaths() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as Aurral
        MockWebServer().use { remote ->
            MockWebServer().use { local ->
                val session = Session(remote.url("/base/"),"ana","token")
                app.session = session
                val routes = app.api.routes!!
                routes.save(local.url("/home/").toString(),session.url.toString())
                val me = """{"user":{"username":"ana"}}"""
                local.enqueue(MockResponse().setResponseCode(503))
                remote.enqueue(MockResponse().setBody(me))
                assertTrue(routes.verify())
                assertEquals(session.url,routes.active.value)
                local.enqueue(MockResponse().setBody(me))
                assertTrue(routes.verify())
                local.enqueue(MockResponse().setBody("{}"))
                app.api.request(session.url.resolve("api/test?q=1")!!,session.token)
                assertEquals("/home/api/auth/me",local.takeRequest().path)
                assertEquals("/home/api/auth/me",local.takeRequest().path)
                assertEquals("/home/api/test?q=1",local.takeRequest().path)
                assertSame(session,app.session)
            }
        }
    }

    @Test fun reconcilesLostResponseAndKeepsDistinctPlays() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as Aurral
        MockWebServer().use { server ->
            val session = Session(server.url("/"),"ana","token")
            app.session = session
            val song = Track(9,2,"A","B",favoriteKey="song:9")
            val time = 1734000000000L
            app.api.blocked = true
            app.listening.favorite(session,song,true)
            app.listening.favorite(session,song,false)
            app.listening.play(session,song,60000,time)
            app.listening.play(session,song,60000,time+60000)
            assertEquals(0,server.requestCount)
            server.enqueue(MockResponse().setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(502))
            server.enqueue(MockResponse().setBody("""{"events":[{"trackId":"9","playedAt":1734000000000}]}"""))
            server.enqueue(MockResponse().setBody("{}"))
            app.api.blocked = false
            val sync = ListeningSync(app)
            sync.flush(session)
            withTimeout(5000) { while (server.requestCount < 2) delay(10) }
            sync.flush(session)
            withTimeout(5000) { while (sync.pending(session)) delay(10) }
            assertEquals(4,server.requestCount)
            assertTrue(server.takeRequest().body.readUtf8().contains("\"starred\":false"))
            assertEquals("POST",server.takeRequest().method)
            assertEquals("GET",server.takeRequest().method)
            assertTrue(server.takeRequest().body.readUtf8().contains("1734000060000"))
        }
    }
}
