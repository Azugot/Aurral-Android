package dev.aurral.android

import org.junit.Assert.*
import org.junit.Test

class MixingTest {
    @Test fun curvesStayBoundedAndRespectControlPoints() {
        for (fade in Fade.entries) {
            val mix = Transition(6,fade,Tone.BASS,20,75)
            assertEquals(mix,Transition.read(mix.encode()))
            for (step in 0..100) {
                val x = step / 100f
                val a = mix.gain(x,false)
                val b = mix.gain(x,true)
                assertTrue(a in 0f..1f && b in 0f..1f)
                if (step <= 20) assertEquals(0f,b,0f)
                if (step >= 75) assertEquals(0f,a,0f)
                if (fade == Fade.SMOOTH) assertEquals(1f,a*a+b*b,.001f)
            }
        }
    }

    @Test fun shortOrUnknownDurationsLimitOverlap() {
        assertEquals(0L,overlapMs(12,-1,4000))
        assertEquals(2000L,overlapMs(12,4000,30000))
        assertEquals(3000L,overlapMs(12,20000,6000))
        assertEquals(0L,overlapMs(0,20000,20000))
        assertEquals(Transition(),Transition.read("broken"))
    }

    @Test fun tempoRequiresOnsetsAndLimitsSpeed() {
        val pulse = List(2000) { if (it % 50 == 5) 1f else 0f }
        val song = Analysis(pulse, estimateTempo(pulse), .3f, 20000)
        assertEquals(120,song.bpm)
        assertEquals(0, estimateTempo(List(2000) { .2f }))
        assertEquals(8,song.bars(4))
        assertEquals(50,song.beatPhase())
        assertEquals(1f,beatAligned(song,song.copy(bpm=80),Transition(6)).speed,0f)
        assertEquals(120f/118,beatAligned(song,song.copy(bpm=118),Transition(6)).speed,.0001f)
        for (mode in 1..4) {
            assertEquals(listOf(0,1,2,3),smartOrder(listOf(song,null,song,song),mode).sorted())
        }
    }
}
