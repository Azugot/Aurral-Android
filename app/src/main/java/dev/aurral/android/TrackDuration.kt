package dev.aurral.android

import android.media.MediaMetadataRetriever
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Live transcoding can omit both the length header and the original seek table.
internal suspend fun Aurral.findDuration(song: Track): Long = withContext(Dispatchers.IO) {
    val owner = session ?: return@withContext 0L
    val uri = song.stream(owner.url).toString()
    val local = indexedAudio(uri) ?: Offline(noBackupFilesDir,owner).resolve(uri)
    if (local != null) {
        val duration = runCatching {
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(this@findDuration,local.mediaUri())
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } finally {
                reader.release()
            }
        }.getOrNull()
        if (duration != null && duration > 0) return@withContext duration
    }
    if (api.blocked || api.assets?.offline == true || session !== owner || song.title.isBlank()) return@withContext 0L
    try {
        val row = libraryMetadata(owner,song)
        row?.audioDuration(song.albumId) ?: 0L
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        0L
    }
}

internal suspend fun Aurral.libraryMetadata(owner: Session, song: Track): org.json.JSONObject? {
    val url = owner.url.resolve("api/library")!!.newBuilder()
        .addQueryParameter("kind","tracks")
        .addQueryParameter("query",song.title)
        .addQueryParameter("pageSize","100")
        .apply { if (song.albumId > 0) addQueryParameter("albumId",song.albumId.toString()) }
        .build()
    val rows = api.request(url,owner.token,routeIp=owner.routeIp).objects("tracks")
    return if (song.id > 0) rows.firstOrNull { it.optLong("id") == song.id }
        else rows.singleOrNull { musicKey(it.text("title")) == musicKey(song.title) &&
            musicKey(it.text("artistName")) == musicKey(song.artist) }
}
