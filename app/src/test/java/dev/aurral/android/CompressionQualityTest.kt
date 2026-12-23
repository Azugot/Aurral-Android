package dev.aurral.android

import org.junit.Assert.*
import org.junit.Test

class CompressionQualityTest {
    @Test fun highRatesFitCdStereoWithoutChangingStreamingLimits() {
        for (kbps in listOf(224, 256, 320, 384, 448, 512)) {
            assertTrue(kbps in downloadRates)
            assertTrue(fitsAacFrame(kbps * 1000, 44100, 2))
        }
        assertEquals(320, streamRates.max())
    }

    @Test fun highTargetsCanExceedTheFrameLimitForMonoOrLowSampleRates() {
        assertTrue(fitsAacFrame(256000, 44100, 1))
        assertFalse(fitsAacFrame(320000, 44100, 1))
        assertTrue(fitsAacFrame(384000, 32000, 2))
        assertFalse(fitsAacFrame(448000, 32000, 2))
    }
}
