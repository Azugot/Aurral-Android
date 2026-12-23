package dev.aurral.android

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.net.ConnectivityManager
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject

internal const val RECOVER_DOWNLOADS = 1903

// A completed file is the checkpoint for a song. Keep an immutable plan until the
// batch exits normally or is explicitly cancelled. A killed process cannot run finally.
internal class DownloadRecovery(private val app: Aurral, private val owner: Session) {
    private val folder = File(app.noBackupFilesDir,"transfers/" + owner.ownerKey)
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)
    private fun plans() = folder.listFiles().orEmpty().filter { it.extension == "json" }

    fun schedulePending() {
        if (plans().isNotEmpty()) try { schedule() } catch (_: IllegalStateException) { /* Job quota reached. */ }
    }

    private fun schedule() {
        val jobs = scheduler ?: return
        if (jobs.getPendingJob(RECOVER_DOWNLOADS) != null) return
        jobs.schedule(JobInfo.Builder(RECOVER_DOWNLOADS,ComponentName(app,PlaylistSyncService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setRequiresStorageNotLow(true)
            .setMinimumLatency(30_000L)
            .build())
    }

    suspend fun protect(songs: List<Track>, rate: Int?, single: Boolean = false,
        playlist: String? = null, kept: Boolean = false, work: suspend () -> Unit) {
        if (songs.isEmpty()) return work()
        val plan = File(folder,"${java.util.UUID.randomUUID()}.json")
        try {
            withContext(Dispatchers.IO) {
                val data = JSONObject(SavedQueue(songs,0,0,0,false,0,false).encode(owner))
                    .put("rate",rate).put("single",single).put("playlist",playlist).put("kept",kept)
                    .put("metered",app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true)
                folder.mkdirs()
                val temp = File(folder,plan.name + ".tmp")
                try {
                    temp.writeText(data.toString())
                    check(temp.renameTo(plan))
                } finally { temp.delete() }
            }
            // A scheduler quota must not abort an already running foreground download.
            try { schedule() } catch (_: IllegalStateException) { /* Retry on session restore. */ }
            work()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { plan.delete() }
            if (!app.transfers.recovering && plans().isEmpty()) scheduler?.cancel(RECOVER_DOWNLOADS)
        }
    }

    fun clear() {
        scheduler?.cancel(RECOVER_DOWNLOADS)
        folder.deleteRecursively()
    }

    // Called by JobScheduler, never by a second worker alongside a live batch.
    suspend fun resume(): Boolean {
        val sync = app.playlistSync
        if (app.transfers.busy || sync.busy || sync.foregroundBusy?.invoke() == true) return false
        val pending = plans()
        if (pending.isEmpty()) return true
        val center = app.center
        app.transfers.recovering = true
        try {
            app.transfers.watch(currentCoroutineContext().job,foreground=false)
            if (app.api.blocked || app.api.routes?.verify() != true) return false
            center.clear()
            center.fromSync = true
            val files = Offline(app.noBackupFilesDir,owner,app)
            var complete = true
            for (plan in pending) {
                val data = withContext(Dispatchers.IO) { JSONObject(plan.readText()) }
                val key = data.text("playlist")
                fun removed() = data.optBoolean("kept") && key !in sync.selected.value
                fun allowed(): Boolean {
                    if (app.session !== owner || app.api.blocked || removed()) return false
                    if (key.isNotEmpty()) return sync.permitted(owner)
                    return data.optBoolean("metered") ||
                        app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false
                }
                if (removed()) { plan.delete(); continue }
                if (!allowed()) { complete = false; continue }
                val rate = data.optInt("rate").takeIf { it in downloadRates }
                val single = data.optBoolean("single")
                val missing = withContext(Dispatchers.IO) {
                    val tracks = requireNotNull(SavedQueue.decode(data.toString(),owner)).songs
                    val copies = LocalCopies(files.list().map { it.first })
                    tracks.filter { song ->
                        val copy = copies.find(song)
                        if (single && copy != null) files.keepSingle(copy)
                        copy == null
                    }
                }
                missing.forEach { center.set(it,Stage.Pending) }
                var remaining = missing.size
                val pipeline = DownloadPipeline(app.getSharedPreferences("storage",0),rate != null)
                pipeline.run(missing,::allowed) { song ->
                    try {
                        var nextCheck = 0L
                        center.save(pipeline,files,app,owner,song,rate) {
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now >= nextCheck) {
                                nextCheck = now + 500
                                check(allowed())
                            }
                        }
                        if (single) withContext(Dispatchers.IO) { files.keepSingle(song) }
                        app.downloaded.value += files.index(listOf(song))
                        center.set(song,Stage.Done)
                        remaining--
                        app.api.assets?.pin(song)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { center.set(song,Stage.Failed) }
                }
                // Do not retry permanent server errors forever. Failed rows stay in the manager.
                if (remaining == 0 || removed() || allowed()) plan.delete() else complete = false
            }
            return complete
        } finally {
            app.transfers.recovering = false
            if (owner === app.session) {
                center.finish()
                sync.changed.value++
            }
        }
    }
}
