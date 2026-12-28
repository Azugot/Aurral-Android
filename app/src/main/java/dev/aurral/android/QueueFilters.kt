package dev.aurral.android

import androidx.compose.runtime.*
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import kotlinx.coroutines.*

private val suffix = Regex(
    """(?:\s*[\[(]|\s+[-–—:])\s*(?:(?:versão|version)\s+)?(a[\s-]?cap{1,2}el{1,2}a|instrumental)(?:\s+(?:version|mix|edit|versão))?\s*[\])]?\s*$""",
    RegexOption.IGNORE_CASE
)
private val originalLabel = Regex("""(?:\s*[\[(]|\s+[-–—:])\s*(?:original(?: mix| version)?|versão original)\s*[\])]?\s*$""",RegexOption.IGNORE_CASE)

internal fun Track.excludedVersion(vocals:Boolean, instruments:Boolean):Boolean {
    if (!vocals && !instruments) return false
    val marker = suffix.find(title) ?: return false
    return if (marker.groupValues[1].startsWith("i",true)) instruments else vocals
}

internal suspend fun versionEdits(
    queue: List<Track>, local: List<Track>, vocals: Boolean, instruments: Boolean,
    online: Boolean, search: suspend (String) -> List<Track>?
): Map<Int,Track?> {
    val available = if (online) local + queue else local
    val results = mutableMapOf<String,List<Track>?>()
    val edits = mutableMapOf<Int,Track?>()
    for ((index,song) in queue.withIndex()) {
        val marker = suffix.find(song.title) ?: continue
        if (!(if (marker.groupValues[1].startsWith("i",true)) instruments else vocals)) continue
        val title = song.title.take(marker.range.first).trim()
        if (title.isEmpty() || suffix.containsMatchIn(title)) continue
        fun match(pool: List<Track>) = pool.filter {
            it.key != song.key && song.artist.isNotBlank() && it.artist.trim().equals(song.artist.trim(),true) &&
                it.title.replace(originalLabel,"").trim().equals(title,true)
        }.maxByOrNull { if (song.albumId > 0 && it.albumId == song.albumId) 1 else 0 }
        var original = match(available)
        if (original == null && online) {
            // A failed lookup is not evidence that the song is missing.
            if (title !in results) results[title] = search(title)
            original = match(results[title] ?: continue)
        }
        edits[index] = original?.copy(automatic=song.automatic,recordHistory=song.recordHistory)
    }
    return edits
}

internal class QueueFilters(private val app: Aurral) : Player.Listener {
    private val prefs = app.getSharedPreferences("playback",0)
    var nocapella by mutableStateOf(prefs.getBoolean("nocapella",false))
        private set
    var nostrumental by mutableStateOf(prefs.getBoolean("nostrumental",false))
        private set
    private var player: Player? = null
    private var task: Job? = null
    private var applying = false

    fun configure(vocals: Boolean, instruments: Boolean) {
        nocapella = vocals
        nostrumental = instruments
        prefs.edit().putBoolean("nocapella",vocals).putBoolean("nostrumental",instruments).apply()
        scan()
    }

    fun attach(audio: Player?) {
        player?.removeListener(this)
        player = audio
        audio?.addListener(this)
        scan()
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (!applying && reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) scan()
    }

    private fun scan() {
        if(app.lounge.guest.active) return
        task?.cancel()
        if (!nocapella && !nostrumental) return
        val audio = player ?: return
        val session = app.session ?: return
        val vocals = nocapella
        val instruments = nostrumental
        task = CoroutineScope(Dispatchers.Main).launch {
            // Coalesce edits such as drag/reorder and album insertion.
            delay(100)
            val queue = List(audio.mediaItemCount) { audio.getMediaItemAt(it).song() }
            val edits = withContext(Dispatchers.IO) {
                if (queue.none { suffix.containsMatchIn(it.title) }) return@withContext emptyMap()
                val offline = app.api.assets?.offline == true || !app.connected(session)
                val local = Offline(app.noBackupFilesDir,session,app).list().map { it.first }
                versionEdits(queue,local,vocals,instruments,!offline) { title ->
                    try { app.api.library(session,title,pageSize=100).tracks }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                }
            }
            if (app.session !== session || audio.mediaItemCount != queue.size) return@launch
            applying = true
            try {
                // Apply backwards so removing an entry never shifts a pending edit.
                for ((index,replacement) in edits.entries.sortedByDescending { it.key }) {
                    if (audio.getMediaItemAt(index).song() != queue[index]) continue
                    if (replacement == null) audio.removeMediaItem(index)
                    else audio.replaceMediaItem(index,replacement.media(session.url))
                }
            } finally { applying = false }
        }
    }
}
