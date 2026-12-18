package dev.aurral.android

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LanWireTest {
    @Test fun transfersAudioDirectlyToTwoPeersAndRevokesAccess() = runBlocking {
        val source = java.io.File(requireNotNull(javaClass.getResource("/cd.flac")).toURI())
        val allowed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val received = java.io.File.createTempFile("received", ".flac")
        try {
            LanWire { peer, _, _ -> JSONObject() to source.takeIf { peer in allowed } }.use { owner ->
                val target = LanEndpoint("127.0.0.1", owner.port, owner.id)
                LanWire { _, _, _ -> error("host must not relay") }.use { host ->
                    LanWire { _, _, _ -> error("unexpected request") }.use { listener ->
                        for (peer in listOf(host, listener)) {
                            allowed.add(peer.id)
                            peer.call(target, JSONObject(), received)
                            assertArrayEquals(source.readBytes(), received.readBytes())
                        }
                        allowed.remove(listener.id)
                        try {
                            listener.call(target, JSONObject(), received)
                            fail("Unexpected transfer after revocation")
                        } catch (_: IllegalArgumentException) { assertFalse(received.exists()) }
                    }
                }
            }
        } finally { received.delete() }
    }

    @Test fun authenticatesAndTransfers() = runBlocking {
        val server = LanWire { peer, _, request -> JSONObject().put("peer", peer).put("value", request.getString("value")) to null }
        val client = LanWire { _, _, _ -> JSONObject() to null }
        try {
            val response = client.call(LanEndpoint("127.0.0.1", server.port, server.id), JSONObject().put("value", "hello"))
            assertEquals(client.id, response.getString("peer"))
            assertEquals("hello", response.getString("value"))
            try {
                client.call(LanEndpoint("127.0.0.1", server.port, "0".repeat(64)), JSONObject())
                fail("Expected identity mismatch")
            } catch (_: IllegalArgumentException) { }
        } finally { client.close(); server.close() }
    }
}
