package dev.aurral.android

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jflac.FLACDecoder

// Stream lossless samples in blocks, including files above Android's usual 48 kHz limit.
internal suspend fun flacPcm(file: File, consume: suspend (Int, Int, ByteBuffer) -> Unit): Long =
    file.inputStream().buffered().use { input ->
        val decoder = FLACDecoder(input)
        val info = decoder.readStreamInfo()
        val channels = info.channels
        val rate = info.sampleRate
        require(channels in 1..2 && info.bitsPerSample in 8..24 && rate in 8000..192000)
        require(info.totalSamples > 0 && info.maxBlockSize in 1..65535)
        decoder.readMetadata(info)
        val divisor = when (rate) {
            176400,192000 -> 4
            88200,96000 -> 2
            else -> 1
        }
        require(rate / divisor <= 48000)
        val buffer = ByteBuffer.allocate(info.maxBlockSize * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        val sum = LongArray(channels)
        var samples = 0L
        while (samples < info.totalSamples) {
            currentCoroutineContext().ensureActive()
            val frame = requireNotNull(decoder.readNextFrame())
            check(decoder.badFrames == 0 && frame.header.channels == channels && frame.header.sampleRate == rate)
            val data = decoder.channelData
            buffer.clear()
            for (i in 0 until frame.header.blockSize) {
                for (c in 0 until channels) sum[c] += data[c].output[i].toLong()
                samples++
                if (samples % divisor == 0L) {
                    for (c in 0 until channels) {
                        val sample = ((sum[c] / divisor) shl 8) shr (info.bitsPerSample - 8)
                        buffer.putShort(sample.coerceIn(-32768,32767).toShort())
                        sum[c] = 0
                    }
                }
            }
            buffer.flip()
            if (buffer.hasRemaining()) consume(rate / divisor,channels,buffer)
        }
        check(samples == info.totalSamples)
        samples * 1_000_000L / rate
    }
