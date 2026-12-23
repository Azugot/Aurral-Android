package dev.aurral.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.net.ConnectivityManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal val syncIntervals = listOf(1, 3, 6, 12, 24)
private const val PERIODIC = 1901
private const val IMMEDIATE = 1902

internal class PlaylistSync(private val app: Aurral) {
    private val settings = app.getSharedPreferences("storage",0)
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)
    private fun selections(owner: Session) = app.getSharedPreferences("kept-" + owner.ownerKey,0)
    val selected = MutableStateFlow<Map<String,String>>(emptyMap())
    val progress = MutableStateFlow("")
    val changed = MutableStateFlow(0L)
    var foregroundBusy: (() -> Boolean)? = null
    private var running: Job? = null
    val busy get() = running != null
    var mobile by mutableStateOf(settings.getBoolean("syncMobile",false))
        private set
    var reserve by mutableIntStateOf(settings.getInt("syncReserve",512).coerceIn(128,4096))
        private set

    var hours by mutableIntStateOf(settings.getInt("syncHours",6).takeIf { it in syncIntervals } ?: 6)
        private set

    fun configure(allowMobile: Boolean, freeMb: Int, interval: Int = hours) {
        require(interval in syncIntervals)
        hours = interval
        mobile = allowMobile
        reserve = freeMb.coerceIn(128,4096)
        settings.edit().putBoolean("syncMobile",mobile).putInt("syncReserve",reserve).putInt("syncHours",hours).apply()
        schedule()
    }

    fun bind(owner: Session?) {
        running?.cancel()
        selected.value = if (owner == null) emptyMap() else selections(owner).all.mapValues {
            JSONObject(it.value as String).getString("name")
        }
        if (owner == null || selected.value.isEmpty() || scheduler?.getPendingJob(PERIODIC) == null) schedule()
    }

    fun keep(owner: Session, list: MusicList) {
        val entry = JSONObject().put("id",list.id).put("name",list.name).put("flow",list.flow)
            .put("browse",list.browse).put("history",list.history)
        val key = digest("list:" + list.id)
        selections(owner).edit().putString(key,entry.toString()).apply()
        selected.value += key to list.name
        val immediate=permitted(owner) && !busy && foregroundBusy?.invoke()!=true
        schedule(startNow=!immediate)
        if(immediate) request(owner,list,automatic=true)
    }

    fun forget(owner: Session, key: String) {
        if (key !in selected.value) return
        selections(owner).edit().remove(key).apply()
        selected.value -= key
        schedule()
    }

    fun schedule() = schedule(startNow=true)

    private fun schedule(startNow:Boolean) {
        val jobs = scheduler ?: return
        if (selected.value.isEmpty() || app.api.blocked) {
            jobs.cancel(PERIODIC)
            jobs.cancel(IMMEDIATE)
            return
        }
        fun builder(id: Int) = JobInfo.Builder(id,ComponentName(app,PlaylistSyncService::class.java))
            .setRequiredNetworkType(if (mobile) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_UNMETERED)
            .setRequiresStorageNotLow(true)
        jobs.schedule(builder(PERIODIC).setPeriodic(TimeUnit.HOURS.toMillis(hours.toLong())).setPersisted(true).build())
        if(startNow) jobs.schedule(builder(IMMEDIATE).setMinimumLatency(1000L).build())
    }

    internal fun permitted(owner: Session): Boolean {
        val net = app.getSystemService(ConnectivityManager::class.java) ?: return false
        return app.session === owner && !app.api.blocked && net.activeNetwork != null &&
            (mobile || (!net.isActiveNetworkMetered && app.streamNetwork() == StreamNetwork.WIFI)) &&
            app.noBackupFilesDir.usableSpace > reserve * 1024L * 1024
    }

    // All writers enter on the main thread. Manual downloads and automatic jobs
    // share the same exclusion rule, including when Android wakes a cold process.
    private val manualScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun request(owner: Session, list: MusicList, automatic:Boolean=false) {
        manualScope.launch {
            val result = when {
                busy || foregroundBusy?.invoke() == true -> tr("Já existe uma operação em andamento.","Another operation is in progress.")
                !permitted(owner) -> tr("Confira a conexão, o modo offline e o espaço livre.","Check your network, offline mode and free space.")
                else -> try {
                    if (sync(owner,list,automatic)) tr("Playlist sincronizada.","Playlist synced.")
                    else tr("Sincronização incompleta.","Sync incomplete.")
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { message(e) }
            }
            if (app.session === owner) android.widget.Toast.makeText(app,result,android.widget.Toast.LENGTH_LONG).show()
        }
    }

    suspend fun sync(owner: Session, single: MusicList? = null, automatic:Boolean=false): Boolean {
        if (busy || app.transfers.busy || foregroundBusy?.invoke() == true || !permitted(owner)) return false
        val task = currentCoroutineContext().job
        running = task
        var complete = true
        try {
            val center = app.center
            center.clear()
            center.fromSync = true
            app.transfers.watch(task,foreground=single != null)
            if (app.api.routes?.verify() != true) return false
            val files = Offline(app.noBackupFilesDir,owner,app)
            val targets = single?.let { mapOf(digest("list:" + it.id) to it.name) } ?: selected.value
            for ((key,name) in targets) {
                if (!permitted(owner)) return false
                val list = single ?: selections(owner).getString(key,null)?.let {
                    val data = JSONObject(it)
                    MusicList(data.getString("id"),name,data.getBoolean("flow"),null,false,
                        data.getBoolean("history"),browse=data.getString("browse"))
                } ?: continue
                fun removed() = (single == null || automatic) && key !in selected.value
                try {
                    progress.value = tr("Sincronizando","Syncing") + " · " + name
                    val contents = app.api.contents(owner,list)
                    if (removed()) continue
                    val missing = withContext(Dispatchers.IO) {
                        files.rememberCollection(Screen(mix=list,tracks=contents.playable,entries=contents.entries))
                        files.planGroup("list:" + list.id,name,contents.playable)
                    }
                    center.existing.intValue += (contents.playable.distinctBy { it.key }.size - missing.size).coerceAtLeast(0)
                    missing.forEach { center.set(it,Stage.Pending) }
                    val rate = settings.getInt("kbps",96).takeIf { settings.getBoolean("compact",false) && it in downloadRates }
                    val pipeline = DownloadPipeline(settings,rate != null)
                    var finished = 0
                    progress.value = "$name · 0/${missing.size}"
                    DownloadRecovery(app,owner).protect(missing,rate,playlist=key,kept=single == null || automatic) {
                        pipeline.run(missing,canStart={ !removed() && permitted(owner) }) { song ->
                            var checkAt = 0L
                            try {
                                center.save(pipeline,files,app,owner,song,rate) {
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (now >= checkAt) {
                                        checkAt = now + 500
                                        if (removed() || !permitted(owner)) throw java.io.IOException()
                                    }
                                }
                                val index = withContext(Dispatchers.IO) { files.index(listOf(song)) }
                                if (owner === app.session) {
                                    app.downloaded.value += index
                                    center.set(song,Stage.Done)
                                    app.api.assets?.pin(song)
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) {
                                if (!removed() && owner === app.session) {
                                    center.set(song,Stage.Failed)
                                    complete = false
                                }
                            } finally {
                                progress.value = "$name · ${++finished}/${missing.size}"
                            }
                        }
                    }
                    if (!removed() && finished < missing.size) return false
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { complete = false }
            }
            return complete
        } finally {
            if (app.session === owner) app.center.finish()
            progress.value = ""
            running = null
            changed.value++
        }
    }
}

class PlaylistSyncService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val tasks = mutableMapOf<Int,Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as Aurral
        tasks[params.jobId] = scope.launch {
            val retry = try {
                val owner = app.session ?: withContext(Dispatchers.IO) { SessionStore(app).read() }
                if (owner == null || app.api.blocked) false else {
                    if (app.session == null) app.session = owner
                    if (params.jobId == RECOVER_DOWNLOADS) !DownloadRecovery(app,owner).resume()
                    else !app.playlistSync.sync(owner)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { true }
            tasks.remove(params.jobId)
            jobFinished(params,retry && params.jobId != PERIODIC)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        tasks.remove(params.jobId)?.cancel()
        return params.jobId != PERIODIC
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

@Composable
internal fun SyncSettings(sync: PlaylistSync, owner: Session) {
    val selected by sync.selected.collectAsState()
    Text(tr("Playlists offline","Offline playlists"),style=MaterialTheme.typography.titleMedium)
    var expanded by remember { mutableStateOf(false) }
    ListItem(headlineContent = { Text(tr("Frequência de sincronização","Sync frequency")) },
        supportingContent = { Text(tr("O Android pode adiar a sincronização para economizar bateria.",
            "Android may defer sync to save battery.")) },
        trailingContent = {
            Box {
                OutlinedButton({ expanded = true }) { Text("${sync.hours} h ▾") }
                DropdownMenu(expanded,{ expanded = false }) {
                    syncIntervals.forEach { h ->
                        DropdownMenuItem(text = { Text("$h h") },onClick = {
                            expanded = false
                            sync.configure(sync.mobile,sync.reserve,h)
                        })
                    }
                }
            }
        })
    ListItem(headlineContent={ Text(tr("Permitir dados móveis","Allow mobile data")) },
        supportingContent={ Text(tr("Desative para baixar apenas em Wi-Fi sem franquia.",
            "Turn off to download only on unmetered Wi-Fi.")) },
        trailingContent={ Switch(sync.mobile,{ sync.configure(it,sync.reserve) }) })
    var free by remember { mutableFloatStateOf(sync.reserve.toFloat()) }
    Text(tr("Espaço livre mínimo","Minimum free space") + " · ${free.toInt()} MB")
    Text(tr("Os downloads automáticos pausam quando o espaço livre no aparelho chega a esse limite.",
        "Automatic downloads pause when free device storage reaches this limit."),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Slider(free,{ free=it },valueRange=128f..4096f,steps=30,
        onValueChangeFinished={ sync.configure(sync.mobile,free.toInt()) })
    if (selected.isEmpty()) Text(tr("Use o ícone de download na playlist desejada.",
        "Use the download icon on a playlist."))
    for ((key,name) in selected) {
        ListItem(headlineContent={ Text(name) },trailingContent={
            TextButton({ sync.forget(owner,key) }) { Text(tr("Desativar","Disable")) }
        })
    }
    if (selected.isNotEmpty()) OutlinedButton(sync::schedule) { Text(tr("Sincronizar agora","Sync now")) }
}
