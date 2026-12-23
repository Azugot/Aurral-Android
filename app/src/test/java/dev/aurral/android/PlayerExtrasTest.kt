package dev.aurral.android

import org.junit.Assert.*
import org.junit.Test

class PlayerExtrasTest {
    private val songs = listOf(
        Track(1,1,"One","Água"),
        Track(2,1,"Two","Agua"),
        Track(1,1,"One","Água",job="copy"),
        Track(3,2,"Three","Sun"),
        Track(4,2,"Four","Moon")
    )

    @Test fun spacingPreservesCurrentAndEveryOccurrence() {
        val order = songs.indices.toList()
        assertSame(order,spacedShuffle(songs,order,0,0))
        assertEquals(listOf(0,3,1,4,2),spacedShuffle(songs,order,1,3))
        assertEquals(order,spacedShuffle(songs,order,10,30).sorted())
    }

    @Test fun retryOnlyTemporaryTransferFailures() {
        for (status in listOf(408,429,500,502,503,504)) assertTrue(retryTransfer(HttpError(status)))
        for (status in listOf(400,401,403,404,410)) assertFalse(retryTransfer(HttpError(status)))
        assertTrue(retryTransfer(java.net.SocketTimeoutException()))
        assertFalse(retryTransfer(java.io.IOException("No space")))
    }

    @Test fun legacyFileIdentifiersAreStable() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",digest("abc"))
    }
}
