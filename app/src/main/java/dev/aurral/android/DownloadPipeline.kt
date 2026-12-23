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

internal const val MAX_ENCODERS = 4
internal fun SharedPreferences.encoderCount() = getInt("encoderLimit",2).coerceIn(1,MAX_ENCODERS)

// Snapshot limits once per batch. Each conversion owns its decoder, encoder and muxer.
internal class DownloadPipeline(parallelism: Int, waiting: Int?, encoders: Int = 1) {
    constructor(prefs: SharedPreferences, compact: Boolean) : this(
        if (prefs.getBoolean("parallelDownloads",true)) prefs.getInt("downloadLimit",3) else 1,
        when {
            !compact -> null
            !prefs.getBoolean("parallel",true) -> 0
            else -> prefs.getInt("waiting",3).coerceIn(1,16)
        },
        prefs.encoderCount()
    )

    private val limit = parallelism.coerceIn(1,MAX_DOWNLOADS)
    private val encoderLimit = if (waiting == 0) 1 else encoders.coerceIn(1,MAX_ENCODERS)
    // Downloading tracks reserve space in the queue before creating temporary files.
    private val capacity = if (waiting == null) limit else encoderLimit + waiting.coerceIn(0,16)
    private val slots = Semaphore(capacity)
    private val network = Semaphore(limit)
    private val converter = Semaphore(encoderLimit)

    // Recheck local copies after a concurrent request for the same recording completes.
    private val recordings = Array(64) { Mutex() }
    private val lookups = Semaphore(capacity)
    suspend fun forSong(song: Track, save: suspend () -> Unit) {
        val key = musicKey(song.title) to musicKey(song.artist)
        recordings[key.hashCode().and(63)].withLock { lookups.withPermit { save() } }
    }

    suspend fun transfer(save: suspend (beginConversion: suspend () -> Unit) -> Unit) = slots.withPermit {
        var converting = false
        network.acquire()
        var fetching = true
        try {
            save {
                check(fetching)
                fetching = false
                network.release()
                converter.acquire()
                converting = true
            }
        } finally {
            if (fetching) network.release()
            if (converting) converter.release()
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
