package dev.aurral.android

import android.media.MediaMetadataRetriever as Tags
import android.text.format.Formatter
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import org.json.JSONObject

private data class AudioInfo(
    val format: String, val duration: Long, val bytes: Long, val bitrate: Long,
    val rate: Long, val bits: Long
)

private fun Aurral.localInfo(track: Track, owner: Session): AudioInfo? {
    val uri = track.stream(owner.url).toString()
    val file = indexedAudio(uri) ?: downloaded.value[track.key] ?: Offline(noBackupFilesDir,owner).resolve(uri) ?: return null
    val reader = Tags()
    try {
        val source = file.mediaUri()
        reader.setDataSource(this,source)
        fun number(key: Int) = reader.extractMetadata(key)?.toLongOrNull() ?: 0L
        val bytes = contentResolver.openFileDescriptor(source,"r")?.use { it.statSize } ?: 0L
        val modern = android.os.Build.VERSION.SDK_INT >= 31
        return AudioInfo(reader.extractMetadata(Tags.METADATA_KEY_MIMETYPE).orEmpty().substringAfter('/'),
            number(Tags.METADATA_KEY_DURATION),bytes,number(Tags.METADATA_KEY_BITRATE)/1000,
            if (modern) number(Tags.METADATA_KEY_SAMPLERATE) else 0,
            if (modern) number(Tags.METADATA_KEY_BITS_PER_SAMPLE) else 0)
    } finally { reader.release() }
}

private fun JSONObject.serverInfo(album: Long): AudioInfo? {
    val files = objects("files").filter { it.optBoolean("available",true) }
    val file = files.firstOrNull { it.optLong("albumId") == album } ?: files.singleOrNull() ?: return null
    val quality = file.optJSONObject("quality") ?: JSONObject()
    val rate = quality.optLong("bitrate")
    return AudioInfo(file.text("format").ifBlank { quality.text("codec") },file.optLong("durationMs"),
        file.optLong("size"),if (rate > 10000) rate/1000 else rate,
        quality.optLong("sampleRate"),quality.optLong("bitsPerSample"))
}

@Composable
internal fun AudioDetails(track: Track) {
    val app = LocalContext.current.applicationContext as Aurral
    val owner = app.session ?: return
    val details by produceState<List<Pair<String,AudioInfo>>?>(null,track,owner) {
        value = withContext(Dispatchers.IO) {
            val local = runCatching { app.localInfo(track,owner) }.getOrNull()
            val server = if (app.api.blocked || app.api.assets?.offline == true) null else try {
                app.libraryMetadata(owner,track)?.serverInfo(track.albumId)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            listOfNotNull(local?.let { tr("Neste aparelho","On device") to it },
                server?.let { tr("Servidor","Server") to it })
        }
    }
    if (details == null) LinearProgressIndicator()
    if (details?.isEmpty() == true) Text(if (track.durationMs > 0) timeLabel(track.durationMs)
        else tr("Dados de áudio indisponíveis.","Audio details unavailable."))
    details.orEmpty().forEach { (name,audio) ->
        HorizontalDivider()
        Text(name,style=MaterialTheme.typography.titleSmall)
        Text(buildList {
            if (audio.format.isNotBlank()) add(audio.format.uppercase())
            if (audio.bitrate > 0) add("${audio.bitrate} kbps")
            if (audio.rate > 0) add("${audio.rate} Hz")
            if (audio.bits > 0) add("${audio.bits} bit")
            if (audio.duration > 0) add(timeLabel(audio.duration))
            if (audio.bytes > 0) add(Formatter.formatFileSize(app,audio.bytes))
        }.joinToString(" · ").ifEmpty { "—" })
    }
}
