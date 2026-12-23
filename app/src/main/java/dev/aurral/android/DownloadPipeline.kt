package dev.aurral.android

import android.content.SharedPreferences
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock

internal const val MAX_DOWNLOADS = 16

// Snapshot the limits once per batch. All transfers share one encoder.
internal class DownloadPipeline(parallelism: Int, waiting: Int?) {
    constructor(prefs: SharedPreferences, compact: Boolean) : this(
        if (prefs.getBoolean("parallelDownloads",true)) prefs.getInt("downloadLimit",3) else 1,
        when {
            !compact -> null
            !prefs.getBoolean("parallel",true) -> 0
            else -> prefs.getInt("waiting",3).coerceIn(1,16)
        }
    )

    private val limit = parallelism.coerceIn(1,MAX_DOWNLOADS)
    // Reserve temporary space before starting a download, including one encoder slot.
    private val capacity = if (waiting == null) limit else 1 + waiting.coerceIn(0,16)
    private val slots = Semaphore(capacity)
    private val network = Semaphore(limit)
    private val converter = Mutex()

    // Recheck local copies after a concurrent request for the same recording completes.
    private val recordings = Array(64) { Mutex() }
    private val lookups = Semaphore(limit)
    suspend fun forSong(song: Track, save: suspend () -> Unit) {
        val key = musicKey(song.title) to musicKey(song.artist)
        recordings[key.hashCode().and(63)].withLock { lookups.withPermit { save() } }
    }

    suspend fun transfer(save: suspend (beginConversion: suspend () -> Unit) -> Unit) = slots.withPermit {
        val owner = Any()
        network.acquire()
        var fetching = true
        try {
            save {
                fetching = false
                network.release()
                converter.lock(owner)
            }
        } finally {
            if (fetching) network.release()
            if (converter.holdsLock(owner)) converter.unlock(owner)
        }
    }

    // A bounded number of workers consume the plan in order on the caller's main dispatcher.
    suspend fun run(songs: List<Track>, canStart: () -> Boolean = { true }, save: suspend (Track) -> Unit) = coroutineScope {
        val pending = songs.iterator()
        repeat(minOf(capacity,songs.size)) {
            launch {
                while (pending.hasNext() && canStart()) {
                    ensureActive()
                    save(pending.next())
                }
            }
        }
    }
}
