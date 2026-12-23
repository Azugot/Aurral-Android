package dev.aurral.android

import android.media.*
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.*

internal val downloadRates = listOf(64, 96, 128, 192, 224, 256, 320, 384, 448, 512)
private const val EOS = MediaCodec.BUFFER_FLAG_END_OF_STREAM
private const val AAC = MediaFormat.MIMETYPE_AUDIO_AAC

// Keep the original path valid until the complete replacement has been decoded.
internal enum class Skip(private val translate: () -> String) {
    SMALL({ tr("já compactadas", "already compressed") }), SPACE({ tr("sem espaço", "out of space") }), CODEC({ tr("formato ou codec", "format or codec") }), CHECK({ tr("verificação", "verification") });
    val label get() = translate()
}

internal suspend fun compactAudio(file: File, kbps: Int = 96, song: Track? = null, cover: ()->ByteArray? = { null }, skipped: (Skip) -> Unit = {}): Long = withContext(Dispatchers.IO) {
    require(kbps in downloadRates)
    val bitrate = kbps * 1000
    val original = file.length()
    val temp = File(file.parentFile, ".compact-${java.util.UUID.randomUUID()}.m4a")
    val stamp = file.lastModified()
    var writer: AacWriter? = null
    var reason = Skip.CODEC
    suspend fun feed(rate: Int, channels: Int, pcm: ByteBuffer) {
        val encoder = writer ?: AacWriter(temp,bitrate).also {
            writer = it
            it.start(rate,channels)
        }
        encoder.write(pcm)
    }
    try {
        val flac = file.inputStream().use { java.io.DataInputStream(it).readInt() == 0x664c6143 }
        val flacLength = if (flac) try {
            flacPcm(file,::feed)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            writer?.close()
            writer = null
            temp.delete()
            null
        } else null
        val length = flacLength ?: decode(file, original,bitrate) { format, pcm ->
            feed(format.getInteger(MediaFormat.KEY_SAMPLE_RATE),format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),pcm)
        }
        if (length <= 0L) {
            skipped(if (length == 0L) Skip.SMALL else Skip.SPACE)
            return@withContext 0L
        }
        requireNotNull(writer).finish()
        writer?.close()
        writer = null
        if(song!=null) copyTags(file,temp,song,cover)
        val saved = original - temp.length()
        if (saved <= 0) {
            skipped(Skip.SMALL)
            return@withContext 0L
        }
        reason = Skip.CHECK
        check(temp.length() > 0L)
        val verified = decode(temp, null,bitrate) { _, _ -> }
        check(length > 0 && kotlin.math.abs(verified - length) < 150_000L)
        ensureActive()
        temp.setLastModified(stamp)
        check(temp.renameTo(file))
        saved
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        skipped(if (file.usableSpace < 1048576) Skip.SPACE else reason)
        0L
    } finally {
        writer?.close()
        temp.delete()
    }
}

internal suspend fun decode(file: File, sourceSize: Long?, bitrate: Int, context: android.content.Context? = null, consume: suspend (MediaFormat, ByteBuffer) -> Unit): Long {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    try {
        if (context == null) extractor.setDataSource(file.path) else extractor.setDataSource(context, file.mediaUri(), null)
        val index = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        }
        extractor.selectTrack(index)
        val format = extractor.getTrackFormat(index)
        val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
        if (sourceSize == null) require(duration > 0)
        if (sourceSize != null) {
            val estimate = duration * bitrate / 8_000_000L
            if (estimate * 1.06 >= sourceSize) return 0
            if (file.usableSpace < estimate + 1_048_576) return -1
            format.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT)
        }
        val codec = MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
        decoder = codec
        codec.configure(format,null,null,0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var ended = false
        var bytes = 0L
        var frameRate = 0
        var deadline = SystemClock.elapsedRealtime() + 10000
        while (true) {
            currentCoroutineContext().ensureActive()
            check(SystemClock.elapsedRealtime() < deadline)
            val input = if (ended) -1 else codec.dequeueInputBuffer(1000)
            if (input >= 0) {
                val size = extractor.readSampleData(requireNotNull(codec.getInputBuffer(input)),0)
                ended = size < 0
                codec.queueInputBuffer(input,0,size.coerceAtLeast(0),extractor.sampleTime.coerceAtLeast(0),if (ended) EOS else 0)
                if (!ended) extractor.advance()
            }
            val output = codec.dequeueOutputBuffer(info,if (input >= 0) 0L else 5000L)
            if (output < 0) continue
            deadline = SystemClock.elapsedRealtime() + 10000
            if (info.size > 0) {
                val pcm = codec.getOutputFormat(output)
                val channels = pcm.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                val rate = pcm.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                require(channels in 1..2 && rate in 8000..48000)
                require(!pcm.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                    pcm.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
                require(frameRate == 0 || frameRate == rate * channels * 2)
                frameRate = rate * channels * 2
                bytes += info.size
                consume(pcm,requireNotNull(codec.getOutputBuffer(output)))
            }
            codec.releaseOutputBuffer(output,false)
            if (info.flags and EOS != 0) break
        }
        val decoded = bytes * 1_000_000L / frameRate
        check(decoded >= duration - 250_000L)
        return decoded
    } finally {
        decoder?.release()
        extractor.release()
    }
}

// AAC-LC allows 6144 bits per channel in each 1024-sample frame.
internal fun fitsAacFrame(bitrate: Int, rate: Int, channels: Int) =
    bitrate > 0 && channels in 1..2 && bitrate <= 6L * rate * channels

private class AacWriter(private val file: File, private val bitrate: Int) {
    private lateinit var codec: MediaCodec
    private var muxer: MediaMuxer? = null
    private val info = MediaCodec.BufferInfo()
    private var firstTime: Long? = null
    private var track = -1
    private var bytes = 0L
    private var bytesPerSecond = 0
    private var frameSize = 0

    fun start(rate: Int, channels: Int) {
        frameSize = channels * 2
        bytesPerSecond = rate * frameSize
        val format = MediaFormat.createAudioFormat(AAC,rate,channels).apply {
            setInteger(MediaFormat.KEY_BIT_RATE,bitrate)
            setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        }
        // A default encoder may cap the requested bitrate even when another AAC encoder supports it.
        codec = if (bitrate > 192_000) {
            require(fitsAacFrame(bitrate,rate,channels))
            val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format)
            MediaCodec.createByCodecName(requireNotNull(name))
        } else MediaCodec.createEncoderByType(AAC)
        codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        muxer = MediaMuxer(file.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    private fun drain(wait: Long): Boolean {
        val sink = requireNotNull(muxer)
        val index = codec.dequeueOutputBuffer(info,wait)
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            track = sink.addTrack(codec.outputFormat)
            sink.start()
        } else if (index >= 0) {
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val origin = firstTime ?: info.presentationTimeUs.also { firstTime = it }
                info.presentationTimeUs -= origin
                sink.writeSampleData(track,requireNotNull(codec.getOutputBuffer(index)),info)
            }
            codec.releaseOutputBuffer(index,false)
            return info.flags and EOS != 0
        }
        return false
    }

    suspend fun write(data: ByteBuffer?) {
        val deadline = SystemClock.elapsedRealtime() + 10000
        do {
            currentCoroutineContext().ensureActive()
            check(SystemClock.elapsedRealtime() < deadline)
            drain(0)
            val index = codec.dequeueInputBuffer(3000)
            if (index < 0) continue
            val input = requireNotNull(codec.getInputBuffer(index))
            var size = 0
            if (data != null) {
                size = minOf(input.remaining(),data.remaining()) / frameSize * frameSize
                require(size > 0)
                val limit = data.limit()
                data.limit(data.position()+size)
                input.put(data)
                data.limit(limit)
            }
            codec.queueInputBuffer(index,0,size,bytes*1_000_000L/bytesPerSecond,if (data == null) EOS else 0)
            bytes += size
            if (data == null || !data.hasRemaining()) break
        } while (true)
    }

    suspend fun finish() {
        write(null)
        val deadline = SystemClock.elapsedRealtime()+10000
        while (!drain(5000)) {
            currentCoroutineContext().ensureActive()
            check(SystemClock.elapsedRealtime() < deadline)
        }
        requireNotNull(muxer).stop()
    }

    fun close() {
        if (::codec.isInitialized) runCatching { codec.release() }
        runCatching { muxer?.release() }
    }
}
