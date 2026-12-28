package dev.aurral.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import org.json.JSONObject

// Only these stores are portable. In particular, access/session and storage/tree
// contain credentials and device-specific URI grants and must never be exported.
private val storesToCopy = mapOf(
    "appearance" to setOf("dark","english","style","minimal","visualizer","alphabetical","grid","shelves","sort","oled","syncColor","accent","base"),
    "streaming" to setOf("thermal","retries","remaining","artistGap","songGap","lyricShift","badges",
        "radioShortcut","lyricsShortcut","devicesShortcut","autoOffline","miniPrevious","miniNext","swipeQueue","swipeNext","ahead","aheadMobile","localFirst","wifi","mobile","offline"),
    "playback" to setOf("allowJumpy","nocapella","nostrumental","autoplay"),
    "storage" to setOf("parallelDownloads","downloadLimit","encoderLimit","parallel","waiting","compact","kbps","syncMobile","syncReserve","syncHours"),
    "updates" to setOf("automatic","autoInstall"),
    "discover" to setOf("layout"),
    "access" to setOf("queue"),
    "playback-position" to setOf("cursor")
)
private fun validSetting(key: String, value: Any): Boolean = when (key) {
    "queue","cursor" -> value is String
    "layout" -> value is String && value.split(',').let { entries ->
        val names = entries.map { it.removePrefix("-") }
        names.distinct().size == entries.size && names.all { it in defaultRails }
    }
    "style" -> value is String && PlayerStyle.entries.any { it.name == value }
    "artistGap" -> value is Int && value in 0..10
    "songGap" -> value is Int && value in 0..30
    "lyricShift" -> value is Int && value in -3000..3000
    "retries" -> value is Int && value in 0..5
    "ahead" -> value is Int && value in 0..8
    "wifi","mobile" -> value is Int && value in streamRates
    "kbps" -> value is Int && value in downloadRates
    "syncHours" -> value is Int && value in syncIntervals
    "syncReserve" -> value is Int && value in 128..4096
    "encoderLimit" -> value is Int && value in 1..MAX_ENCODERS
    "downloadLimit" -> value is Int && value in 1..MAX_DOWNLOADS
    "waiting" -> value is Int && value in 1..16
    "accent","base" -> value is Int && value in 0..7
    "visualizer","sort" -> value is Int && value in 0..2
    else -> value is Boolean
}

private val Context.pendingLinks get() = File(noBackupFilesDir, "restore-links-" +
    requireNotNull((applicationContext as Aurral).session).ownerKey + ".json")
private fun backupData(context: Context, owner: Session): String {
    val stores = JSONObject()
    for ((name,keys) in storesToCopy) {
        val data = JSONObject()
        for ((key, value) in context.getSharedPreferences(name, 0).all) {
            if (key !in keys) continue
            when (value) {
                is String, is Boolean, is Int, is Long, is Float -> data.put(key, value)
            }
        }
        stores.put(name, data)
    }
    val queue = stores.getJSONObject("access")
    val progress = stores.getJSONObject("playback-position")
    if (SavedQueue.decode(queue.optString("queue"),owner,progress.optString("cursor")) == null) {
        queue.remove("queue")
        progress.remove("cursor")
    }
    val links = exportLinks(context)
    check((context.applicationContext as Aurral).session === owner)
    return JSONObject().put("owner",owner.ownerKey).put("version",1)
        .put("preferences",stores).put("links",links).toString()
}
private fun restoreData(context: Context, owner: Session, text: String): SavedQueue? {
    require(text.length <= 5_000_000)
    val root = JSONObject(text)
    require(root.getInt("version") == 1 && root.getString("owner") == owner.ownerKey)
    val stores = root.getJSONObject("preferences")
    // Validate the entire document before changing any preference.
    val parsed = mutableMapOf<String, Map<String, Any>>()
    for ((name,keys) in storesToCopy) {
        val obj = stores.optJSONObject(name) ?: continue
        val values = mutableMapOf<String, Any>()
        for (key in obj.keys()) {
            if (key !in keys) continue
            val value = obj.get(key)
            require(validSetting(key,value))
            values[key] = value
        }
        parsed[name] = values
    }
    val links = root.optJSONArray("links") ?: JSONArray()
    require(links.length() <= 100000)
    val queue = (parsed["access"]?.get("queue") as? String)?.let { raw ->
        requireNotNull(SavedQueue.decode(raw,owner,parsed["playback-position"]?.get("cursor") as? String))
    }
    require((context.applicationContext as Aurral).session === owner)
    for ((name, values) in parsed) {
        val editor = context.getSharedPreferences(name, 0).edit()
        for ((key, value) in values) when (value) {
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Number -> editor.putFloat(key, value.toFloat())
        }
        check(editor.commit())
    }
    if (links.length() == 0) context.pendingLinks.delete() else context.pendingLinks.writeText(links.toString())
    return queue
}

@Composable
internal fun BackupControls() {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }

    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val app = context.applicationContext as Aurral
    val owner = app.session ?: return
    var pending by remember(owner) { mutableStateOf(context.pendingLinks.exists()) }
    fun runBackup(action: suspend () -> String) {
        if (working) return
        working = true
        scope.launch {
            try {
                message = action()
                pending = context.pendingLinks.exists()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) {
                message = tr("Confira o arquivo e a conta usada no backup.","Check the file and the account used for this backup.")
            } finally { working = false }
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val session = (context.applicationContext as Aurral).session
                if (session == null) message = tr("Entre na conta antes de recuperar os vínculos.", "Sign in before restoring links.")
                else {
                    working = true
                    scope.launch {
                        message = runCatching { withContext(Dispatchers.IO) { restoreLinks(context, session, uri) } }
                            .fold({ (count, remaining) -> tr("$count vínculos restaurados; $remaining pendentes.", "$count links restored; $remaining pending.") },
                                { tr("Não foi possível examinar a pasta.", "Could not scan the folder.") })
                        pending = context.pendingLinks.exists()
                        working = false
                    }
                }
            } catch (_: SecurityException) { message = tr("Sem acesso à pasta.", "Cannot access folder.") }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runBackup {
            withContext(Dispatchers.IO) {
                val data = backupData(context,owner).toByteArray()
                require(data.size <= 5_000_000)
                requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use { it.write(data) }
            }
            tr("Backup criado.","Backup created.")
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runBackup {
            val queue = withContext(Dispatchers.IO) {
                val bytes = java.io.ByteArrayOutputStream()
                requireNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
                    val buffer = ByteArray(16384)
                    while (true) {
                        val length = stream.read(buffer)
                        if (length < 0) break
                        require(bytes.size() + length <= 5_000_000)
                        bytes.write(buffer,0,length)
                    }
                }
                restoreData(context,owner,bytes.toString("UTF-8"))
            }
            if (queue != null) app.playbackSource.restoreQueue(owner,queue)
            tr("Backup restaurado. Reinicie o app para aplicar as preferências.",
                "Backup restored. Restart the app to apply preferences.")
        }
    }
    Column {
        Text(tr("Backup das configurações e fila. Credenciais não são incluídas.", "Back up settings and queue. Credentials are not included."))
        Row {
            TextButton(enabled=!working,onClick = { export.launch("aurral-backup.json") }) { Text(tr("Exportar", "Export")) }
            TextButton(enabled=!working,onClick = { restore.launch(arrayOf("application/json", "text/*")) }) { Text(tr("Restaurar", "Restore")) }
        }
        if (pending) {
            Text(tr("Entre na mesma conta e selecione a pasta de músicas para recuperar os vínculos.", "Sign in to the same account and select your music folder to restore links."))
            TextButton(onClick = { folder.launch(null) }, enabled = !working) { Text(tr("Selecionar pasta e recuperar vínculos", "Select folder and restore links")) }
        }
        if (working) Text(tr("Processando…", "Working…"))
        if (message.isNotBlank()) Text(message)
    }
}

// Archive metadata only: Android URI grants do not survive reinstall and audio
// content itself is intentionally not copied into the backup.
private fun exportLinks(context: Context): JSONArray {
    val result = JSONArray()
    val account = requireNotNull((context.applicationContext as Aurral).session)
    val owners = listOf(File(context.noBackupFilesDir, "audio/" + account.ownerKey))
    for (owner in owners.filter { it.isDirectory && it.name.matches(Regex("[0-9a-f]{64}")) }) {
        for (dir in owner.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }) {
            runCatching {
                val pointer = File(dir, "shared")
                val song = File(dir, "song")
                val bytes = File(dir, "bytes").readText().toLong()
                if (!pointer.isFile || !song.isFile || bytes <= 0) return@runCatching
                val uri = Uri.parse(pointer.readText())
                val name = File(dir, "linked").takeIf { it.isFile }?.readText()
                    ?: context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                if (name.isNullOrBlank()) return@runCatching
                result.put(JSONObject().put("owner", owner.name).put("name", name)
                    .put("bytes", bytes).put("song", JSONObject(song.readText())))
            }
        }
    }
    // Preserve unresolved links when making another backup.
    runCatching {
        val pending = JSONArray(context.pendingLinks.readText())
        for (i in 0 until pending.length()) result.put(pending.getJSONObject(i))
    }
    return result
}

private fun restoreLinks(context: Context, session: Session, tree: Uri): Pair<Int, Int> {
    val app = context.applicationContext as Aurral
    val pending = context.pendingLinks
    val saved = JSONArray(pending.readText())
    val candidates = context.contentResolver.inventory(tree).groupBy { it.name to it.size }
    val offline = Offline(app.noBackupFilesDir, session, app)
    val tracks = offline.list().map { it.first }
    val copies = LocalCopies(tracks)
    val existing = mutableSetOf<Pair<String,Long>>()
    val used = mutableSetOf<Uri>()
    val remaining = JSONArray()
    var count = 0
    for (i in 0 until saved.length()) {
        check(app.session === session)
        val item = saved.optJSONObject(i) ?: continue
        val restored = runCatching {
            if (item.getString("owner") != session.ownerKey) return@runCatching false
            val data = item.getJSONObject("song")
            val song = Track(data.getLong("id"), data.getLong("albumId"), data.getString("title"),
                data.getString("artist"), data.getString("album"), favoriteKey = data.text("favoriteKey").ifBlank { null },
                favorite = data.optBoolean("favorite"), job = data.text("job").ifBlank { null },
                artwork = data.text("artwork"), recordHistory = data.optBoolean("history", true),
                credits = data.credits(), durationMs = data.audioDuration())
            val key = song.key to song.albumId
            if (key in existing || copies.find(song) != null) return@runCatching true
            val matches = candidates[item.getString("name") to item.getLong("bytes")].orEmpty().filter { it.uri !in used }
            val file = matches.singleOrNull() ?: return@runCatching false
            if (!offline.link(song, file)) return@runCatching false
            used.add(file.uri)
            existing.add(key)
            count++
            true
        }.getOrDefault(false)
        if (!restored) remaining.put(item)
    }
    if (remaining.length() == 0) pending.delete() else pending.writeText(remaining.toString())
    val entries = offline.list()
    if (app.session === session) {
        app.validated = session to entries
        app.downloaded.value = offline.index(entries.map { it.first })
    }
    return count to remaining.length()
}
