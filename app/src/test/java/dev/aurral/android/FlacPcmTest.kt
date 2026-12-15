package dev.aurral.android

import java.io.File
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FlacPcmTest {
    @Test fun convertsLosslessToCompleteStereoPcm() = runBlocking {
        for ((name,hz) in listOf("cd" to 44100,"high" to 48000)) {
            val file = File(requireNotNull(javaClass.getResource("/$name.flac")).toURI())
            var total = 0
            var peaks = 0
            val duration = flacPcm(file) { rate,channels,data ->
                assertEquals(hz,rate)
                assertEquals(2,channels)
                total += data.remaining()
                val samples = data.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                while (samples.hasRemaining()) {
                    val left = samples.get()
                    assertEquals(left,samples.get())
                    if (left > 1000) peaks++
                }
            }
            assertEquals(hz,total)
            assertTrue(peaks > 1000)
            assertEquals(250000L,duration)
        }
    }
}
