package dev.aurral.android

import kotlin.math.*

internal data class Cues(val camelot: String = "", val voiceMs: Int = -1, val dropMs: Int = -1)

// Sample one window every half second. Memory stays bounded even for long recordings.
internal class MixSpectrum(rate: Int) {
    private val stride = max(1, rate / 6000)
    private val hz = rate.toDouble() / stride / 2048
    private val real = DoubleArray(2048)
    private val imag = DoubleArray(2048)
    private val chroma = DoubleArray(12)
    private var count = 0
    private var sum = 0.0
    private var bin = 0
    private val interval = max(2048, rate / stride / 2)
    private var windows = 0
    private var voiceRun = 0
    private var voice = -1
    private var drop = -1
    private var bestRise = 0.0
    private var bass = 0.0
    private var prior = 0.0
    private var previousRise = 0.0

    fun sample(value: Double) {
        sum += value
        if (++count < stride) return
        if (bin < 2048) real[bin] = sum / stride * window[bin]
        count = 0
        sum = 0.0
        if (++bin == 2048) analyze()
        if (bin >= interval) bin = 0
    }

    private fun analyze() {
        imag.fill(0.0)
        for (i in real.indices) {
            val j = Integer.reverse(i) ushr 21
            if (j > i) { val tmp = real[i]; real[i] = real[j]; real[j] = tmp }
        }
        var step = 1
        while (step < 2048) {
            for (base in real.indices step (step * 2)) for (i in 0 until step) {
                val a = base + i
                val b = a + step
                val k = i * 1024 / step
                val r = real[b]*cosine[k] - imag[b]*sine[k]
                val v = real[b]*sine[k] + imag[b]*cosine[k]
                real[b] = real[a]-r
                imag[b] = imag[a]-v
                real[a] += r
                imag[a] += v
            }
            step *= 2
        }
        var total = 0.0
        var low = 0.0
        var middle = 0.0
        for (i in 1..1023) {
            val power = real[i]*real[i]+imag[i]*imag[i]
            real[i] = sqrt(power)
            total += power
            if (i*hz < 150) low += power
            if (i*hz in 250.0..2600.0) middle += power
        }
        var voiced = false
        for (i in 2..1022) {
            val f = i*hz
            if (f !in 80.0..1600.0 || real[i] < .4 || real[i] <= max(real[i-1],real[i+1])) continue
            val note = (69+12*log2(f/440)).roundToInt()
            chroma[note % 12] += real[i]
            if (f in 95.0..380.0 && real[i] > sqrt(total)*.09 &&
                (2..6).count { n -> (i*n-2..i*n+2).any { it < 1024 && real[it] > sqrt(total)*.05 } } >= 3) voiced = true
        }
        voiceRun = if (voiced && middle > total*.42) voiceRun+1 else 0
        if (voiceRun == 3 && voice < 0) voice = (windows-2)*500
        val rise = if (windows >= 4 && total > 80 && low > 40 && total > prior*1.5)
            low / (bass+20) else 0.0
        if (previousRise > max(3.0,bestRise) && low > bass) {
            bestRise = previousRise
            drop = (windows-1)*500
        }
        previousRise = rise
        bass += (low-bass)*.24
        prior += (total-prior)*.24
        windows++
    }

    fun cues(): Cues {
        val mean = chroma.average()
        val spread = sqrt(chroma.sumOf { (it-mean).pow(2) })
        if (windows < 4 || spread < 1) return Cues("",voice,drop)
        val scores = (0..23).map { index ->
            val profile = profiles[index/12]
            val center = profile.average()
            val score = profile.indices.sumOf { (profile[it]-center)*(chroma[(index+it)%12]-mean) }
            index to score / (spread * sqrt(profile.sumOf { (it-center).pow(2) }))
        }.sortedByDescending { it.second }
        val (index, score) = scores.first()
        return Cues(if (score > .55 && score-scores[1].second > .04) names[index] else "",voice,drop)
    }

    companion object {
        private val window = DoubleArray(2048) { .5-.5*cos(2*PI*it/2047) }
        private val cosine = DoubleArray(1024) { cos(PI*it/1024) }
        private val sine = DoubleArray(1024) { -sin(PI*it/1024) }
        private val names = "8B 3B 10B 5B 12B 7B 2B 9B 4B 11B 6B 1B 5A 12A 7A 2A 9A 4A 11A 6A 1A 8A 3A 10A".split(" ")
        private val profiles = listOf(
            doubleArrayOf(6.35,2.23,3.48,2.33,4.38,4.09,2.52,5.19,2.39,3.66,2.29,2.88),
            doubleArrayOf(6.33,2.68,3.52,5.38,2.60,3.53,2.54,4.75,3.98,2.69,3.34,3.17))
    }
}
