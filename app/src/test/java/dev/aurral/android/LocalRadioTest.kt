package dev.aurral.android

import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class LocalRadioTest {
    private val seed = Track(1,1,"Original","Sol",credits=listOf("Sol","Lua"))
    private val similar = Track(2,2,"Other","Lúa")
    private val unrelated = Track(3,3,"Distant","Mars")

    @Test fun playlistAndSharedCreditsInfluenceRanking() {
        val group = SavedGroup("p","Friends",listOf(seed,similar),"Playlist",0)
        val songs = listOf(seed,unrelated,similar)
        repeat(10) {
            val result = localRadio(songs,listOf(group),seed,seed,listOf(seed),random=Random(it))
            assertEquals(listOf(similar,unrelated),result)
        }
    }

    @Test fun excludesAliasesAndChecksPlayableCopies() {
        val alias = similar.copy(job="playlist")
        val songs = listOf(seed.copy(job="seed"),similar,alias,unrelated)
        assertEquals(listOf(alias),localRadio(songs,emptyList(),seed,seed,listOf(seed)) { it==alias })
        assertEquals(2,localRadio(songs,emptyList(),seed,seed,listOf(seed)).size)
    }

    @Test fun recyclesOnlyAfterExhaustingFreshTracks() {
        val history = listOf(similar,seed)
        assertEquals(listOf(unrelated),localRadio(history+unrelated,emptyList(),seed,seed,history))
        assertEquals(listOf(similar),localRadio(history,emptyList(),seed,seed,history))
        assertTrue(localRadio(listOf(seed),emptyList(),seed,seed,history).isEmpty())
    }

    @Test fun variesAndBoundsLargeBatches() {
        val songs = (2L..500L).map { Track(it,it,"Track $it","Artist $it") }
        val batches = List(3) { localRadio(songs,emptyList(),seed,seed,listOf(seed),random=Random(it)) }
        assertEquals(3,batches.distinct().size)
        assertTrue(batches.all { it.distinct().size==20 })
    }
}
