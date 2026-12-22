package dev.aurral.android

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class MixSpectrumTest {
    @Test fun silenceAndMajorChord() {
        val spectrum = MixSpectrum(48000)
        repeat(96000) { spectrum.sample(0.0) }
        assertEquals(Cues(), spectrum.cues())
        repeat(144000) {
            val x = 2*PI*it/48000
            spectrum.sample(.4*sin(261.63*x)+.25*sin(329.63*x)+.3*sin(392*x))
        }
        assertEquals("8B",spectrum.cues().camelot)
    }

    @Test fun vocalEstimateRequiresSustainedHarmonics() {
        val spectrum = MixSpectrum(12000)
        repeat(12000) { spectrum.sample(0.0) }
        repeat(18000) {
            val phase = 2*PI*187.5*it/12000
            spectrum.sample(.15*(sin(phase)+sin(2*phase)+sin(3*phase)+sin(4*phase)))
        }
        assertEquals(1000,spectrum.cues().voiceMs)
    }

    @Test fun sustainedBassAfterBreak() {
        val spectrum = MixSpectrum(12000)
        repeat(36000) { spectrum.sample(0.0) }
        repeat(18000) { spectrum.sample(.5*sin(2*PI*90*it/12000)) }
        assertEquals(3000,spectrum.cues().dropMs)
    }

    @Test fun threeBandsAndOldPresets() {
        val mix = Transition(7,tone=Tone.THREE_BAND,bands=listOf(10,70,50))
        assertEquals(mix,Transition.read(mix.encode()))
        assertEquals(listOf(25,50,75),Transition.read("4,SMOOTH,FLAT,0,100,1,0,NONE").bands)
        for (center in mix.bands) {
            assertEquals(0f,bandFade(0f,center),.001f)
            assertEquals(.5f,bandFade(center/100f,center),.001f)
            assertEquals(1f,bandFade(1f,center),.001f)
        }
    }
}
