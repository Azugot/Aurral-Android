package dev.aurral.android

import android.Manifest
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

private const val CHANNEL = "offline-downloads"
private const val NOTIFICATION = 4031

internal data class TransferProgress(val saved: Int, val total: Int, val failed: Int, val paused: Boolean)

internal fun DownloadCenter.progressSnapshot(): TransferProgress {
    var saved = 0
    var total = 0
    var failed = 0
    for ((_, stage) in rows.values) {
        if (stage.active || stage == Stage.Done || stage == Stage.Failed) total++
        if (stage == Stage.Done) saved++
        if (stage == Stage.Failed) failed++
    }
    return TransferProgress(saved,total,failed,paused.value)
}

// User starts are protected by a dataSync service. Scheduled work already runs in a
// JobService and only needs a notification, since background service starts are restricted.
internal class BackgroundDownloads(private val app: Aurral) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableSetOf<Job>()
    var recovering = false
    val busy get() = jobs.isNotEmpty()
    val askPermission = MutableStateFlow(false)
    private val manager get() = app.getSystemService(NotificationManager::class.java)!!
    private val handler = Handler(Looper.getMainLooper())
    private var updates: Job? = null
    private var foreground = false
    private val serviceIntent by lazy { Intent(app,DownloadService::class.java) }

    fun watch(job: Job, foreground: Boolean = true) {
        jobs.add(job)
        job.invokeOnCompletion {
            handler.post {
                jobs.remove(job)
                if (!busy) {
                    updates?.cancel()
                    updates = null
                    if (this.foreground) app.stopService(serviceIntent)
                    this.foreground = false
                    manager.cancel(NOTIFICATION)
                    askPermission.value = false
                }
            }
        }
        if (jobs.size > 1) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Downloads",
            NotificationManager.IMPORTANCE_LOW))
        if (foreground) {
            askPermission.value = !allowed()
            this.foreground = try {
                app.startForegroundService(serviceIntent) != null
            } catch (_: IllegalStateException) { false }
              catch (_: SecurityException) { false }
        }
        updates = scope.launch {
            var last: TransferProgress? = null
            while (busy) {
                delay(750)
                val progress = app.center.progressSnapshot()
                if (progress != last && allowed()) {
                    try {
                        manager.notify(NOTIFICATION,notification(progress))
                        last = progress
                    } catch (_: SecurityException) {
                        // Notification permission can be revoked between checking and posting.
                        last = null
                    }
                }
            }
        }
    }

    private fun allowed() = Build.VERSION.SDK_INT < 33 ||
        app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun cancel() = jobs.toList().forEach { it.cancel() }

    fun notification(progress: TransferProgress = app.center.progressSnapshot()): Notification {
        val (saved,total,failed,paused) = progress
        val text = if (total == 0) tr("Preparando downloads…","Preparing downloads…")
            else tr("$saved de $total músicas baixadas","$saved of $total songs downloaded") +
                if (failed > 0) tr(" · $failed falhas"," · $failed failed") else ""
        val open = Intent(app,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        fun button(action:String,label:String):Notification.Action {
            val intent = Intent(app,DownloadActionReceiver::class.java).setAction(action)
            val pending = PendingIntent.getBroadcast(app,0,intent,PendingIntent.FLAG_IMMUTABLE)
            return Notification.Action.Builder(null,label,pending).build()
        }
        return Notification.Builder(app,CHANNEL)
            .addAction(if(paused) button("resume",tr("Retomar","Resume")) else button("pause",tr("Pausar","Pause")))
            .addAction(button("cancel",tr("Cancelar","Cancel")))
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(if (paused) tr("Downloads pausados","Downloads paused") else "Aurral · Downloads")
            .setContentText(text)
            .setContentIntent(PendingIntent.getActivity(app,0,open,PendingIntent.FLAG_IMMUTABLE))
            .setProgress(total,saved,total == 0)
            .setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
            .setCategory(Notification.CATEGORY_PROGRESS).build()
    }
}

class DownloadService : Service() {
    private val monitor = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock by lazy {
        getSystemService(android.os.PowerManager::class.java)!!.newWakeLock(
            android.os.PowerManager.PARTIAL_WAKE_LOCK,"Aurral:downloads").apply { setReferenceCounted(false) }
    }

    override fun onCreate() {
        super.onCreate()
        monitor.launch {
            val center = (application as Aurral).center
            center.paused.collect { paused ->
                if (paused) {
                    if (lock.isHeld) lock.release()
                } else {
                    lock.acquire(10 * 60_000L)
                }
            }
        }
        monitor.launch {
            while (isActive) {
                delay(8 * 60_000L)
                if (!(application as Aurral).center.paused.value) lock.acquire(10 * 60_000L)
            }
        }
    }

    override fun onDestroy() {
        monitor.cancel()
        if (lock.isHeld) lock.release()
        super.onDestroy()
    }

    private val downloads get() = (application as Aurral).transfers
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIFICATION,downloads.notification())
            if (!downloads.busy) stopSelf(startId)
        } catch (_: IllegalStateException) {
            stopSelf(startId)
        } catch (_: SecurityException) {
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        downloads.cancel()
        stopSelf()
    }
}

class DownloadActionReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context:android.content.Context,intent:Intent) {
        val app = context.applicationContext as Aurral
        if (!app.transfers.busy) return
        when(intent.action) {
            "pause" -> app.center.paused.value=true
            "resume" -> app.center.paused.value=false
            "cancel" -> app.transfers.cancel()
        }
    }
}
