package dev.aurral.android

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.*
import okhttp3.Request
import org.json.JSONObject

internal class Offline(root: File, private val session: Session) {
    private val owner = MessageDigest.getInstance("SHA-256")
        .digest((session.url.toString() + "\u0000" + session.username).toByteArray())
        .joinToString("") { "%02x".format(it) }
    private val folder = File(root, "audio/$owner")
    private val prefix = session.url.resolve("api/library/stream/")!!.toString()
    private val jobs = session.url.resolve("api/playlists/stream/")!!.toString()
    private val pattern = Regex("[0-9]+/[0-9]+")
    private fun entry(song: Track): File {
        if (song.job != null) return File(folder,"job-" + digest(song.stream(session.url).toString()))
        require(song.id > 0 && song.albumId > 0)
        return File(folder, "${song.albumId}-${song.id}")
    }
    fun index(songs: List<Track>) = buildMap<String,File> {
        for (song in songs) {
            val audio = File(entry(song),"audio")
            put(song.key,audio)
            if (song.id > 0) put(song.id.toString(),audio)
            if (song.id > 0 && song.albumId > 0)
                put(song.copy(job=null).stream(session.url).toString(),audio)
        }
    }

    fun resolve(uri: String): File? {
        if (uri.startsWith(jobs)) return File(folder,"job-" + digest(uri) + "/audio").takeIf { it.isFile && it.length() > 0 }
        if (!uri.startsWith(prefix)) return null
        val relative = uri.removePrefix(prefix)
        if (!pattern.matches(relative)) return null
        return File(folder, relative.replace('/','-') + "/audio").takeIf { it.isFile && it.length() > 0 }
    }
    fun list(): List<Pair<Track, Long>> = folder.listFiles().orEmpty().filter { !it.name.startsWith(".") }
        .mapNotNull { dir -> runCatching {
            val data = JSONObject(File(dir,"song").readText())
            val track = Track(data.getLong("id"), data.getLong("albumId"), data.getString("title"),
                data.getString("artist"), data.getString("album"),job = data.text("job").ifBlank { null },
                artwork = data.text("artwork"), recordHistory = data.optBoolean("history",true))
            require(entry(track) == dir)
            val size = File(dir,"audio").length()
            require(size > 0)
            track to size
        }.getOrNull() }.sortedBy { it.first.title.lowercase() }

    suspend fun download(api: AurralApi, session: Session, song: Track, kbps: Int? = null) = withContext(Dispatchers.IO) {
        val destination = entry(song)
        if (destination.exists()) return@withContext
        folder.mkdirs()
        val temp = File(folder, "." + java.util.UUID.randomUUID())
        if (!temp.mkdir()) throw IOException()
        try {
            val call = api.streamCall(session, Request.Builder().url(song.stream(session.url)).build())
            call.execute().use { response ->
                val body = response.body ?: throw IOException()
                if (response.code != 200) throw HttpError(response.code)
                if (body.contentType()?.type !in listOf("audio","application") ||
                    body.contentType()?.subtype == "json") throw IOException()
                val audio = File(temp,"audio")
                audio.outputStream().buffered().use { output ->
                    val input = body.byteStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val count = input.read(buf)
                        if (count < 0) break
                        if (audio.length() % (4 * 1024 * 1024) < count && folder.usableSpace < 32L * 1024 * 1024) throw IOException(tr("Espaço insuficiente", "Insufficient space"))
                        output.write(buf,0,count)
                    }
                }
                if (audio.length() == 0L || (body.contentLength() > 0 && audio.length() != body.contentLength())) throw IOException()
            }
            if (kbps != null) compactAudio(File(temp,"audio"),kbps)
            File(temp,"song").writeText(JSONObject().put("id",song.id).put("albumId",song.albumId)
                .put("job",song.job).put("history",song.recordHistory)
                .put("artwork",artworkUrl(session.url,song.artwork)?.encodedPath)
                .put("artist",song.artist).put("album",song.album).put("title",song.title).toString())
            ensureActive()
            if (!temp.renameTo(destination)) throw IOException()
        } finally { temp.deleteRecursively() }
    }
    suspend fun compress(song: Track, kbps: Int, skipped: (Skip) -> Unit) = compactAudio(File(entry(song),"audio"),kbps,skipped)

    fun remove(song: Track) {
        if (!entry(song).deleteRecursively()) throw IOException()
    }
    private val groups = File(root, "groups/$owner")
    fun keepSingle(track: Track) {
        File(entry(track),"single").createNewFile()
    }
    private fun descriptors() = groups.listFiles().orEmpty().filter { it.extension == "json" }
    private fun File.keys(): List<String> {
        val order = JSONObject(readText()).getJSONArray("order")
        return List(order.length()) { order.getString(it) }
    }
    fun savedGroups() = descriptors().associate { file ->
        file.nameWithoutExtension to runCatching {
            val keys = file.keys()
            keys.isNotEmpty() && keys.all { File(folder,"$it/audio").length() > 0 }
        }.getOrDefault(false)
    }
    fun removeGroup(key: String): List<Track> {
        val target = descriptors().single { it.nameWithoutExtension == key }
        val members = target.keys().toSet()
        val retained = descriptors().filter { it != target }.flatMap { it.keys() }.toSet()
        val unused = list().map { it.first }.filter {
            val dir = entry(it)
            dir.name in members && dir.name !in retained && !File(dir,"single").exists()
        }
        unused.forEach(::remove)
        if (!target.delete()) throw IOException()
        return unused
    }
    fun saveGroup(id: String, title: String, songs: List<Track>, releaseType: String = "") {
        groups.mkdirs()
        // Protect individual files created by clients predating the single marker.
        val owned = descriptors().flatMap { it.keys() }.toSet()
        songs.distinctBy { it.key }.forEach {
            if (entry(it).isDirectory && entry(it).name !in owned) keepSingle(it)
        }
        val order = org.json.JSONArray()
        songs.forEach { order.put(entry(it).name) }
        val temp = File.createTempFile("order", ".tmp", groups)
        temp.writeText(JSONObject().put("title",title).put("order",order).put("type",if (id.startsWith("list:")) "playlist" else releaseType).toString())
        if (!temp.renameTo(File(groups,digest(id)+".json"))) throw IOException()
    }
    fun savedDates(songs: List<Track>) = songs.associate { it.key to File(entry(it),"audio").lastModified() }
    fun collections(songs: List<Track>) = localGroups(songs).map { it.title to it.tracks }
    fun localGroups(songs: List<Track>): List<SavedGroup> {
        val index = songs.associateBy { entry(it).name }
        return groups.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { file ->
            runCatching {
                val data = JSONObject(file.readText())
                val ids = data.getJSONArray("order")
                val tracks = (0 until ids.length()).mapNotNull { index[ids.getString(it)] }
                if (tracks.isEmpty()) null else SavedGroup(file.nameWithoutExtension,data.getString("title"),tracks,
                    releaseKind(data.text("type"),ids.length(),tracks.first().job != null),file.lastModified())
            }.getOrNull()
        }.sortedBy { it.title }
    }
    fun clear() { folder.deleteRecursively(); groups.deleteRecursively() }
}

data class SavedGroup(val key: String, val title: String, val tracks: List<Track>, val type: String, val added: Long)

internal fun releaseKind(type: String,count: Int,playlist: Boolean) = when {
    playlist || type.equals("playlist",true) -> "Playlist"
    type.equals("single",true) -> "Single"
    type.equals("ep",true) -> "EP"
    type.isNotBlank() -> tr("Álbum", "Album")
    count == 1 -> "Single"
    count in 2..6 -> "EP"
    else -> tr("Álbum", "Album")
}
