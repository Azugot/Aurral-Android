package dev.aurral.android

import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlinx.coroutines.*
import kotlin.math.*

internal data class Analysis(val peaks: List<Float>, val bpm: Int, val energy: Float, val duration: Long, val cues: Cues = Cues()) {
    fun beatPhase(): Int {
        if (bpm <= 0) return 0
        val period = (6000.0 / bpm).roundToInt()
        val weights = FloatArray(period)
        for (i in 1 until peaks.size) weights[i % period] += max(0f, peaks[i] - peaks[i-1])
        return weights.indices.maxBy { weights[it] } * 10
    }

    fun bars(count: Int) = if (bpm > 0) (count * 240f / bpm).roundToInt().coerceIn(1,30) else 0
}

// Each envelope bin covers 10 ms. Use normalized onset autocorrelation and reject weak peaks.
internal fun estimateTempo(peaks: List<Float>): Int {
    if (peaks.size < 800) return 0
    val onsets = FloatArray(peaks.size)
    var power = 0.0
    for (i in 1 until peaks.size) {
        onsets[i] = max(0f, peaks[i] - peaks[i-1])
        power += onsets[i] * onsets[i]
    }
    if (power < .01) return 0
    var best = .18
    var tempo = 0
    for (lag in 33..100) {
        var score = 0.0
        for (i in lag until onsets.size) score += onsets[i] * onsets[i-lag]
        if (score / power > best) {
            best = score / power
            tempo = (6000.0 / lag).roundToInt()
        }
    }
    return tempo
}

internal suspend fun Aurral.analysis(session: Session, track: Track, background: Boolean = false): Analysis? = withContext(Dispatchers.IO) {
    val url = track.stream(session.url).toString()
    fun rememberTempo(result:Analysis):Analysis {
        getSharedPreferences("radio-tempo-"+session.ownerKey,0).edit().putInt(track.key,result.bpm).apply()
        return result
    }
    val stored = Offline(noBackupFilesDir,session).resolve(url)
    val file = stored ?: (if (background) null else indexedAudio(url) ?: ahead.lookup(session,url))
        ?: return@withContext null
    val root = File(cacheDir,"mix-peaks").apply { mkdirs() }
    val cache = File(root,digest("spec1" + session.ownerKey + url + file.lastModified() + ":" + file.length()))
    try {
        if (cache.isFile && cache.length() in 11..180013) {
            if (background) return@withContext null
            val input = java.io.DataInputStream(cache.readBytes().inputStream())
            val cues = Cues(input.readUTF(),input.readInt(),input.readInt())
            val peaks = input.readBytes().map { (it.toInt() and 255) / 255f }
            return@withContext rememberTempo(Analysis(peaks, estimateTempo(peaks), peaks.average().toFloat(), peaks.size * 10L,cues))
        }
        if (background && root.listFiles().orEmpty().size >= 256) return@withContext null
        val peaks = ArrayList<Float>()
        var spectrum: MixSpectrum? = null
        var samples = 0
        var peak = 0f
        decode(file,null,0,this@analysis) { format, pcm ->
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            require(rate >= 8000 && channels in 1..32)
            val analyzer = spectrum ?: MixSpectrum(rate).also { spectrum = it }
            val bin = rate / 100
            pcm.order(ByteOrder.nativeOrder())
            while (pcm.remaining() >= 2*channels) {
                var mono = 0
                repeat(channels) {
                    val sample = pcm.short.toInt()
                    mono += sample
                    peak = max(peak,abs(sample) / 32768f)
                }
                analyzer.sample(mono / (32768.0*channels))
                if (++samples == bin) {
                    require(peaks.size < 180000)
                    peaks.add(peak)
                    peak = 0f
                    samples = 0
                }
            }
        }
        if (peaks.isEmpty()) return@withContext null
        val cues = spectrum?.cues() ?: Cues()
        val temp = File.createTempFile("mix", ".part", root)
        try {
            java.io.DataOutputStream(temp.outputStream()).use { out ->
                out.writeUTF(cues.camelot)
                out.writeInt(cues.voiceMs)
                out.writeInt(cues.dropMs)
                out.write(ByteArray(peaks.size) { (peaks[it] * 255).roundToInt().toByte() })
            }
            temp.renameTo(cache)
        } finally { temp.delete() }
        root.listFiles().orEmpty().filterNot { it.name.endsWith(".part") }.sortedByDescending { it.lastModified() }
            .drop(256).forEach { it.delete() }
        rememberTempo(Analysis(peaks,estimateTempo(peaks),peaks.average().toFloat(),peaks.size * 10L,cues))
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { null }
}

internal fun automaticMix(a: Analysis?, b: Analysis?): Transition {
    if (a == null || b == null || a.bpm == 0 || b.bpm == 0) return Transition(4)
    val distance = abs(a.bpm - b.bpm).toFloat() / a.bpm
    return when {
        distance < .05 -> Transition(a.bars(4), Fade.SMOOTH, Tone.BASS)
        distance < .15 -> Transition(a.bars(2), Fade.LINEAR)
        else -> Transition(2, Fade.DIP)
    }
}

internal fun beatAligned(a: Analysis?, b: Analysis?, mix: Transition): Transition {
    if (a == null || b == null || a.bpm <= 0 || b.bpm <= 0 || mix.seconds <= 0) return mix
    val speed = a.bpm.toFloat() / b.bpm
    if (speed !in .95f..1.05f) return mix
    val period = 60000f / a.bpm
    val desired = a.duration - mix.seconds * 1000 - a.beatPhase() + b.beatPhase() / speed
    val offset = (desired - (desired / period).roundToInt() * period).roundToInt()
    return mix.copy(speed = speed, offset = offset)
}
