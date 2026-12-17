package dev.aurral.android

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class QueueFiltersTest {
    private val original = Track(1,2,"Moon","Lua")
    private val vocals = original.copy(id=2,title="Moon (A Cappella)",automatic=true)
    private val instrumental = original.copy(id=3,title="Moon - Instrumental")
    private val queue = listOf(vocals,instrumental,original,original.copy(title="Instrumental"),
        original.copy(title="Acapella Dreams"),original.copy(title="Moon (Live)"))

    @Test fun offlineRequiresActualDownloadEvenWithOriginalInQueue() = runBlocking {
        val missing = versionEdits(queue,listOf(original.copy(artist="Other")),true,true,false) { error("network") }
        assertEquals(mapOf(0 to null,1 to null),missing)
        val found = versionEdits(queue,listOf(original),true,true,false) { error("network") }
        assertEquals(mapOf(0 to original.copy(automatic=true),1 to original),found)
    }

    @Test fun switchesAreIndependentAndReuseQueuedOriginal() = runBlocking {
        assertTrue(versionEdits(listOf(vocals),emptyList(),true,false,true) { null }.isEmpty())
        assertTrue(versionEdits(queue,emptyList(),false,false,true) { error("network") }.isEmpty())
        assertEquals(setOf(0),versionEdits(queue,emptyList(),true,false,true) { error("network") }.keys)
        assertEquals(mapOf(1 to original),versionEdits(queue,emptyList(),false,true,true) { error("network") })
    }

    @Test fun looksUpOnceAndRejectsUnrelatedTracks() = runBlocking {
        var calls = 0
        val edits = versionEdits(listOf(vocals.copy(title="Moon [Acapella Version]"),instrumental,
            instrumental.copy(title="Moon – Instrumental Mix")),emptyList(),true,true,true) {
            assertEquals("Moon",it)
            calls++
            listOf(original.copy(title="Moon (Remix)"), original.copy(artist="Other"), original.copy(title="Moon (Original Mix)"))
        }
        assertEquals(1,calls)
        assertEquals(listOf("Moon (Original Mix)","Moon (Original Mix)","Moon (Original Mix)"),edits.values.map { it?.title })
    }
}
