package dev.aurral.android

import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LoungeCatalogTest {
    @Test fun pagesKeepPlaylistOrderAndHideServerReferences() = runBlocking {
        val songs = List(200) {
            LoungeTrack("alice", UUID.randomUUID().toString(),
                Track(it + 1L, 42, "Song $it", "Artist", job = "private-job", artwork = "private-url"))
        }
        val catalog = LoungeCatalog(songs, listOf(LoungeGroup("alice", "Mix", true, songs.reversed()),
            LoungeGroup("alice", "Album", false, songs.take(10))))
        val pages = catalog.pages()
        assertTrue(pages.size > 1)
        assertFalse(pages.toString().contains("private-"))
        val result = LanWire { _, _, request ->
            JSONObject().put("ok", true).put("count", pages.size).put("version", catalog.version)
                .put("rows", pages[request.getInt("page")]) to null
        }.use { owner ->
            val endpoint = LanEndpoint("127.0.0.1", owner.port, owner.id)
            LanWire { _, _, _ -> error("Unexpected request") }.use { guest ->
                requireNotNull(LoungeCatalog.fetch(owner.id, null) { page ->
                    guest.call(endpoint, JSONObject().put("page", page))
                })
            }
        }
        assertEquals(songs.reversed().map { it.token }, result.groups.first().songs.map { it.token })
        assertEquals(10, result.groups.last().songs.size)
        assertEquals(0L, result.songs.first().track.id)
        assertSame(result, LoungeCatalog.fetch("alice", result) { JSONObject().put("ok", true).put("version", result.version) })
        assertNull(LoungeCatalog.fetch("alice", result) { JSONObject().put("ok", false) })
    }

    @Test fun alternateCopiesRespectDurationAndVersion() {
        val song = LoungeTrack("alice", "test", Track(1, 2, "Céu", "Ana", durationMs = 180000))
        val queued = LanSong("other", "Ceu · Ana", "bob", false, 181000)
        assertTrue(song.matches(queued))
        assertFalse(song.matches(queued.copy(duration = 190000)))
        assertFalse(song.matches(queued.copy(title = "Ceu (Live) · Ana")))
    }
}
