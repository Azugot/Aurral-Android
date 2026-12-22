package dev.aurral.android

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

// Independent state for each channel and deck. Keep filter coefficients smooth across buffers.
@androidx.annotation.OptIn(UnstableApi::class)
internal class MixProcessor : BaseAudioProcessor() {
    @Volatile var tail = Tail.NONE
    private var delayLine = FloatArray(0)
    private var write = 0
    private var history = 0
    @Volatile var tone = Tone.FLAT
    @Volatile var amount = 0f
    @Volatile var normalize = false
    @Volatile var bands = listOf(25,50,75)
    @Volatile var incoming = false
    private var mid = FloatArray(0)
    private var low = FloatArray(0)
    private var depth = 0f
    private var rms = .01f
    private var gain = 1f

    override fun onConfigure(input: AudioFormat): AudioFormat =
        if (input.encoding == C.ENCODING_PCM_16BIT) input else AudioFormat.NOT_SET

    override fun onFlush() {
        low = FloatArray(inputAudioFormat.channelCount.coerceAtLeast(0))
        mid = FloatArray(low.size)
        delayLine = FloatArray(inputAudioFormat.sampleRate.coerceIn(0,192000) / 3 * low.size)
        write = 0
        history = 0
        depth = 0f
        gain = 1f
        rms = .01f
    }

    override fun queueInput(input: ByteBuffer) {
        // Media3 polls with EMPTY_BUFFER before the first frame. It also backs our initial output.
        if (!input.hasRemaining()) return
        val output = replaceOutputBuffer(input.remaining()).order(ByteOrder.nativeOrder())
        val effect = tail
        if (effect == Tail.NONE) history = 0
        val mode = tone
        val level = normalize
        val target = if (mode == Tone.FLAT) 0f else amount
        if (effect == Tail.NONE && !level && target == 0f && depth < .001f && abs(gain - 1) < .001f) {
            output.put(input).flip()
            return
        }
        input.order(ByteOrder.nativeOrder())
        val rate = inputAudioFormat.sampleRate.toFloat()
        val cutoff = if (mode == Tone.LOW_PASS) 950 else 180
        val coefficient = 1f - exp(-2f * PI.toFloat() * cutoff / rate)
        val upper = 1f - exp(-2f * PI.toFloat() * 2600 / rate)
        val centers = bands
        val entry = incoming
        val lag = (rate * (if (effect == Tail.ECHO) .29f else .067f)).roundToInt() * low.size
        val feedback = if (effect == Tail.ECHO) .42f else .68f
        val wet = amount * .55f
        while (input.remaining() >= low.size * 2 && low.isNotEmpty()) {
            depth += (target - depth) * .005f
            var power = 0f
            for (channel in low.indices) {
                val sample = input.short / 32768f
                power += sample * sample
                low[channel] += coefficient * (sample - low[channel])
                val removed = if (mode == Tone.LOW_PASS) sample - low[channel] else low[channel]
                var result = if (mode == Tone.THREE_BAND) {
                    mid[channel] += upper * (sample - mid[channel])
                    val t = if (entry) 1f-depth else depth
                    val attenuation = low[channel]*bandFade(t,centers[0]) +
                        (mid[channel]-low[channel])*bandFade(t,centers[1]) +
                        (sample-mid[channel])*bandFade(t,centers[2])
                    (if (entry) attenuation else sample-attenuation)*gain
                } else (sample - removed * depth) * gain
                if (effect != Tail.NONE && lag in 1 until delayLine.size) {
                    val previous = if (history < lag) 0f else delayLine[(write + delayLine.size - lag) % delayLine.size]
                    delayLine[write] = result * (1 - feedback) + previous * feedback
                    write = (write + 1) % delayLine.size
                    if (history < delayLine.size) history++
                    result += (previous - result) * wet
                }
                output.putShort((result * 32768).toInt().coerceIn(-32768,32767).toShort())
            }
            rms += (power / low.size - rms) / rate
            val goal = if (level) (.12f / sqrt(max(.001f,rms))).coerceIn(.35f,1.25f) else 1f
            gain += (goal - gain) / (rate * .2f)
        }
        output.flip()
    }
}

internal fun bandFade(time: Float, center: Int) = ((time-center/100f)*5f+.5f).coerceIn(0f,1f)
