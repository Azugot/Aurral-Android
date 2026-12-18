package dev.aurral.android

import java.io.File
import java.net.InetAddress
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// Transport experiment only. Room membership, owner consent and certificate exchange
// are simulated in memory. Only the file owner listens for media requests.
class LocalJamP2pTest {
    @get:Rule val temp = TemporaryFolder()
    private val audio = requireNotNull(javaClass.getResource("/cd.flac")).readBytes()
    private val cover = File("src/main/res/drawable-nodpi/aurral.png").readBytes()

    private class Peer {
        val ticket = UUID.randomUUID().toString()
        private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false)

        fun connect(owner: MockWebServer, identity: HeldCertificate): (String, Int?) -> Pair<Int, ByteArray> {
            val trust = HandshakeCertificates.Builder().addTrustedCertificate(identity.certificate).build()
            val http = client.sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
            val base = "https://127.0.0.1:${owner.port}"
            return { path, offset ->
                val request = Request.Builder().url(base + path).header("Authorization", "Bearer $ticket")
                if (offset != null) request.header("Range", "bytes=$offset-")
                http.newCall(request.build()).execute().use { it.code to it.body!!.bytes() }
            }
        }
    }

    private class Share(val host: Peer, val guest: Peer) {
        val members = ConcurrentHashMap.newKeySet<String>().apply { add(host.ticket); add(guest.ticket) }
        @Volatile var authorized = false
        @Volatile var everyone = false
    }

    private fun serve(room: Share, block: (MockWebServer, HeldCertificate) -> Unit) {
        val identity = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(identity).build()
        MockWebServer().use { owner ->
            owner.useHttps(tls.sslSocketFactory(), false)
            owner.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val token = request.getHeader("Authorization")?.substringAfter("Bearer ")
                    if (!room.authorized || token == null || token !in room.members)
                        return MockResponse().setResponseCode(403)
                    if (request.path == "/cover")
                        return MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(cover))
                    if (request.path != "/audio") return MockResponse().setResponseCode(404)
                    if (!room.everyone && token != room.host.ticket) return MockResponse().setResponseCode(403)
                    val range = request.getHeader("Range")
                    val response = MockResponse().setHeader("Content-Type", "audio/flac")
                    if (range == null) return response.setBody(Buffer().write(audio))
                    val start = Regex("bytes=([0-9]+)-").matchEntire(range)?.groupValues?.get(1)?.toIntOrNull()
                    if (start == null || start !in audio.indices) return MockResponse().setResponseCode(416)
                    return response.setResponseCode(206)
                        .setHeader("Content-Range", "bytes $start-${audio.lastIndex}/${audio.size}")
                        .setBody(Buffer().write(audio, start, audio.size - start))
                }
            }
            owner.start(InetAddress.getByName("127.0.0.1"), 0)
            block(owner, identity)
        }
    }

    @Test fun ownerStreamsDirectlyToHostThenLateListener() {
        val room = Share(Peer(), Peer())
        serve(room) { owner, identity ->
            val host = room.host.connect(owner, identity)
            val guest = room.guest.connect(owner, identity)
            assertEquals(403, host("/audio", null).first)
            assertEquals(403, guest("/cover", null).first)
            room.authorized = true
            assertArrayEquals(audio, host("/audio", null).second)
            assertArrayEquals(cover, guest("/cover", null).second)
            assertEquals(403, guest("/audio", null).first)

            room.everyone = true
            val file = temp.newFile("received.flac")
            file.writeBytes(guest("/audio", null).second)
            assertArrayEquals(audio, file.readBytes())
            val durationUs = runBlocking { flacPcm(file) { _, _, _ -> } }
            assertEquals(250_000L, durationUs)
            // Host timestamps already translated to the listener's monotonic clock.
            assertEquals(130L, jamPosition(30, true, 1000, 1100, durationUs / 1000))
            assertEquals(30L, jamPosition(30, false, 1000, 1100, durationUs / 1000))
        }
    }

    @Test fun ownerChecksEachRangeEvenOnAnExistingConnection() {
        val room = Share(Peer(), Peer()).apply { authorized = true; everyone = true }
        serve(room) { owner, identity ->
            val guest = room.guest.connect(owner, identity)
            val stranger = Peer().connect(owner, identity)
            assertEquals(403, stranger("/audio", null).first)
            assertEquals(404, guest("/other", null).first)
            assertEquals(416, guest("/audio", audio.size).first)
            val (code, tail) = guest("/audio", 4096)
            assertEquals(206, code)
            assertArrayEquals(audio.copyOfRange(4096, audio.size), tail)
            room.members.remove(room.guest.ticket)
            assertEquals(403, guest("/audio", 4096).first)
            assertEquals(403, guest("/cover", null).first)
            val host = room.host.connect(owner, identity)
            assertEquals(200, host("/audio", null).first)
            room.authorized = false
            assertEquals(403, host("/audio", null).first)
        }
    }
}
