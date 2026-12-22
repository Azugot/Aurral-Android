package dev.aurral.android

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

internal class BassEnvelope {
    private var low = 0f
    private var average = .02f
    private var sum = 0f
    private var n = 0
    var strength = 0f
        private set
    fun sample(input: Float, rate: Int) {
        low += (input-low)*(950f/rate).coerceAtMost(1f)
        sum += abs(low)
        if (++n >= rate/60) {
            val energy = sum/n
            val transient = ((energy-average*1.25f)/(average+.025f)).coerceIn(0f,1f)
            average += (energy-average)*.08f
            strength = max(strength*.85f,transient)
            n = 0
            sum = 0f
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class BeatRenderers(context: Context,private val app: Aurral, private val mix: MixProcessor? = null, private val visualize: Boolean = true): DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
        val tap = TeeAudioProcessor(object: TeeAudioProcessor.AudioBufferSink {
            private var rate = 0
            private var channels = 0
            private var envelope = BassEnvelope()
            override fun flush(sampleRateHz: Int,channelCount: Int,encoding: Int) {
                rate = if (encoding == C.ENCODING_PCM_16BIT) sampleRateHz else 0
                channels = channelCount
                envelope = BassEnvelope()
                app.beat = 0f
            }
            override fun handleBuffer(buffer: ByteBuffer) {
                if (!app.listenForBeat || rate <= 0 || channels <= 0) return
                buffer.order(ByteOrder.nativeOrder())
                while (buffer.remaining() >= channels*2) {
                    var value = 0
                    repeat(channels) { value += buffer.short.toInt() }
                    envelope.sample(value/(channels*32768f),rate)
                }
                app.beat = envelope.strength
            }
        })
        return DefaultAudioSink.Builder(context).setAudioProcessors(listOfNotNull(mix, tap.takeIf { visualize }).toTypedArray()).build()
    }
}
