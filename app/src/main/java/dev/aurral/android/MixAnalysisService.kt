package dev.aurral.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import kotlinx.coroutines.*
import java.util.concurrent.TimeUnit

class MixAnalysisService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var task: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as Aurral
        task = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val owner = app.session ?: SessionStore(app).read() ?: return@withContext
                    val store = Offline(app.noBackupFilesDir,owner,app)
                    for ((song, _) in store.list()) {
                        ensureActive()
                        if (!app.mixing.enabled || app.session?.ownerKey?.let { it != owner.ownerKey } == true) break
                        app.analysis(owner,song,background=true)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Retry at the next scheduled run. */ }
            jobFinished(params,false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ID = 48122
        fun enabled(app:Aurral) = app.getSystemService(JobScheduler::class.java).getPendingJob(ID) != null
        fun configure(app:Aurral, enabled:Boolean) {
            val jobs = app.getSystemService(JobScheduler::class.java)
            if (!enabled) jobs.cancel(ID)
            else jobs.schedule(JobInfo.Builder(ID,ComponentName(app,MixAnalysisService::class.java))
                .setRequiresCharging(true).setRequiresStorageNotLow(true).setPersisted(true)
                .setPeriodic(TimeUnit.DAYS.toMillis(1)).build())
        }
    }
}
