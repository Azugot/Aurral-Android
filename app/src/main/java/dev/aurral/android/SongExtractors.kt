package dev.aurral.android

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.*
import androidx.media3.extractor.mp3.Mp3Extractor

@androidx.annotation.OptIn(UnstableApi::class)
internal fun Aurral.songSources() = DefaultMediaSourceFactory(audioSources(),SongExtractors())

// The server can transcode a finite track without sending Content-Length or a seek table.
@androidx.annotation.OptIn(UnstableApi::class)
private class SongExtractors : ExtractorsFactory {
    private val normal = DefaultExtractorsFactory()
    private val streaming = DefaultExtractorsFactory()
        .setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)

    override fun createExtractors(): Array<Extractor> = normal.createExtractors()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String,List<String>>): Array<Extractor> {
        val http = uri.scheme == "http" || uri.scheme == "https"
        val chunked = http && responseHeaders.keys.none { it.equals("Content-Length",ignoreCase=true) }
        val factory = if (chunked) streaming else normal
        val extractors = factory.createExtractors(uri,responseHeaders)
        return Array(extractors.size) { SongExtractor(extractors[it]) }
    }
}

// Keep native seek maps intact. For an unindexed song Media3 can seek inside its
// buffer, or reopen from byte zero and discard samples preceding the requested time.
// Reset the extractor's timestamps too, otherwise it could label the intro as the target.
@androidx.annotation.OptIn(UnstableApi::class)
private class SongExtractor(delegate: Extractor) : ForwardingExtractor(delegate) {
    private var fromStart = false

    override fun init(output: ExtractorOutput) {
        super.init(object : ForwardingExtractorOutput(output) {
            override fun seekMap(map: SeekMap) {
                fromStart = !map.isSeekable
                if (!fromStart) return super.seekMap(map)
                super.seekMap(object : SeekMap {
                    override fun isSeekable() = true
                    override fun getDurationUs() = map.durationUs
                    override fun getSeekPoints(timeUs: Long) = SeekMap.SeekPoints(SeekPoint.START)
                })
            }
        })
    }

    override fun seek(position: Long, timeUs: Long) {
        if (fromStart) super.seek(0L,0L) else super.seek(position,timeUs)
    }
}
