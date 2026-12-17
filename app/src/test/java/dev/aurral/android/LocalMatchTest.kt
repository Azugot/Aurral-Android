package dev.aurral.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LocalMatchTest {
    private val song = Track(7,2,"Céu azul","Lúa","Ao vivo")
    private val file = Recording("CEU-azul","Lua","Ao Vivo",120000,99000)
    private val track = Candidate(song,120300,99000)

    @Test fun combinedSearchMatchesAccentsAndAllTermsAcrossFields() {
        assertTrue(MusicQuery("lua CEU").matches(song))
        assertTrue(MusicQuery("vivo  azul lúA").matches(song))
        assertFalse(MusicQuery("lua studio").matches(song))
        assertTrue(MusicQuery("").matches(song))
    }

    @Test fun metadataAndSizeResolveVersions() {
        val alternate = Candidate(song.copy(id=8,album="Demo"),120200,44000)
        assertEquals(song,file.match(listOf(alternate,track)))
        assertEquals(song,file.copy(artist="",album="").match(listOf(track)))
        assertNull(file.copy(artist="Outra").match(listOf(track)))
        assertNull(file.copy(duration=132000).match(listOf(track)))
        assertNull(file.match(listOf(track,track.copy(track=song.copy(id=12)))))
        assertNull(file.copy(artist="",album="",bytes=0).match(listOf(track)))
    }

    @Test fun fractionalFlowMixKeepsExactTotal() {
        val config=JSONObject("""{"size":31,"mix":{"discover":33.33,"mix":33.33,"trending":33.34}}""")
        assertEquals(listOf(10,10,11,0,0),flowCounts(config))
    }
}
