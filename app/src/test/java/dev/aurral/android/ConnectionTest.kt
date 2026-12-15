package dev.aurral.android

import java.net.UnknownHostException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test

class ConnectionTest {
    @Test fun acceptsExplicitHomeIpAndKeepsPort() {
        val url = serverUrl(" http://192.168.1.134:3001/ ")
        assertEquals("http://192.168.1.134:3001/api/health/bootstrap",
            url.resolve("api/health/bootstrap").toString())
        assertEquals("http://192.168.1.134:3001/api/library/stream/12/3",
            Track(3,12,"a","b").stream(url).toString())
        assertTrue(serverUrl("192.168.1.134:3001").isHttps)
    }

    @Test fun boundsOfPrivateRangesAreChecked() {
        for (host in listOf("10.0.1.1", "172.16.0.1", "172.31.255.254", "192.168.0.1",
            "100.64.0.1", "100.127.0.5", "127.0.0.1")) {
            assertFalse(serverUrl("http://$host").isHttps)
        }
        for (host in listOf("192.169.0.1", "172.15.1.1", "172.32.0.1", "100.63.0.1",
            "100.128.1.2", "10.9.300.1", "192.168.1.2.example.org", "10.0.0.001", "1.1.1.1")) {
            assertThrows(PublicHttp::class.java) { serverUrl("http://$host") }
        }
    }

    @Test fun refusesPrivateIpAsUserInfo() {
        assertThrows(InvalidAddress::class.java) { serverUrl("http://192.168.1.1@example.org") }
    }

    @Test fun privateDnsIsExplicitAndRestricted() {
        val client = OkHttpClient()
        val base = serverUrl("https://music.internal.test")
        val routed = client.forDestination(base, "100.66.3.13")
        assertEquals("100.66.3.13", routed.dns.lookup(base.host).single().hostAddress)
        assertThrows(UnknownHostException::class.java) { routed.dns.lookup("other.test") }
        for (ip in listOf("music.test", "1.1.1.1", "192.168.0.1:443", "192.168.0.1000")) {
            assertThrows(InvalidRoute::class.java) { client.forDestination(base, ip) }
        }
        assertThrows(InvalidRoute::class.java) { client.forDestination(serverUrl("http://10.0.1.1"), "10.0.1.2") }
        assertSame(client, client.forDestination(base, null))
    }

    private val bootstrap = """{"api":{"version":2,"features":["pairing"]},"user":{"username":"local"}}"""

    @Test fun lanAccessAndStreamWithoutBearer() = runBlocking {
        MockWebServer().use { server ->
            val api = AurralApi()
            val url = serverUrl("http://127.0.0.1:${server.port}/")
            server.enqueue(MockResponse().setBody(bootstrap))
            server.enqueue(MockResponse().setBody("""{"user":{"username":"local"}}"""))
            server.enqueue(MockResponse().setBody("audio"))
            val target = api.bootstrap(url)
            val session = Session(url, target.localUsername!!, null)
            api.verify(session)
            val song = Track(42,7,"Faixa","Banda")
            api.streamCall(session, Request.Builder().url(song.stream(url)).build()).execute().use {
                assertEquals("audio", it.body!!.string())
            }
            api.logout(session)
            assertEquals(3, server.requestCount)
            for (path in listOf("/api/health/bootstrap", "/api/auth/me", "/api/library/stream/7/42")) {
                val req = server.takeRequest()
                assertEquals(path, req.path)
                assertNull(req.getHeader("Authorization"))
            }
        }
    }

    @Test fun tlsResolvesManualIpWithoutChangingHostOrTrustRules() {
        val host = "music.internal.test"
        val cert = HeldCertificate.Builder().addSubjectAlternativeName(host).build()
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        val api = AurralApi(client)
        MockWebServer().use { server ->
            server.useHttps(tls.sslSocketFactory(), false)
            server.enqueue(MockResponse().setBody(bootstrap))
            server.enqueue(MockResponse().setBody("""{"token":"xyz","user":{"username":"ana"}}"""))
            server.enqueue(MockResponse().setBody("""{"tracks":[],"page":1,"hasMore":false}"""))
            server.enqueue(MockResponse().setBody("audio"))
            val base = serverUrl("https://$host:${server.port}/aurral/")
            val session = runBlocking {
                val target = api.bootstrap(base, "127.0.0.1")
                val session = api.pair(target, "ABCDE12345")
                assertFalse(api.library(session, "").hasMore)
                session
            }
            val url = Track(2,1,"","").stream(base)
            api.streamCall(session, Request.Builder().url(url).build()).execute().use {
                assertEquals("audio", it.body!!.string())
            }
            repeat(4) { i ->
                val request = server.takeRequest()
                assertEquals("$host:${server.port}", request.getHeader("Host") ?: request.getHeader(":authority"))
                assertTrue(request.path!!.startsWith("/aurral/api/"))
                if (i >= 2) assertEquals("Bearer xyz", request.getHeader("Authorization"))
            }
            assertThrows(SSLPeerUnverifiedException::class.java) {
                runBlocking {
                    api.bootstrap(serverUrl("https://wrong.test:${server.port}/"), "127.0.0.1")
                }
            }
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun streamRejectsDifferentOrigin() {
        val session = Session(serverUrl("https://music.test"), "ana", "secret")
        val request = Request.Builder().url("https://other.test/api/library/stream/1/2").build()
        assertThrows(java.io.IOException::class.java) { AurralApi().streamCall(session, request) }
    }
}
