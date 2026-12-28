package dev.aurral.android

import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import okhttp3.Request
import org.json.JSONObject

internal class Offline(root: File, private val session: Session, context: android.content.Context? = null) {
    private val assets = (context as? Aurral)?.api?.assets
    private val shared = context?.let { SharedMusic(it) }
    private fun audio(dir: File): File {
        val pointer = File(dir,"shared")
        return if (pointer.exists()) pointer else File(dir,"audio")
    }
    private fun size(dir: File): Long {
        val file = audio(dir)
        return if (file.name == "shared") {
            if (shared?.exists(file) == false) 0 else File(dir,"bytes").readText().toLong()
        } else file.length()
    }
    fun playable(song:Track) = runCatching { size(entry(song)) > 0 }.getOrDefault(false)
    fun repair() = shared?.repair(folder)==true
    suspend fun migrate(progress:(Int,Int)->Unit) = withContext(Dispatchers.IO) {
        repair()
        if (folder.listFiles().orEmpty().none { !File(it,"organized").exists() }) return@withContext
        val legacy=list().filter { !File(entry(it.first),"organized").exists() }
        legacy.forEachIndexed { i,(song,_) ->
            progress(i+1,legacy.size)
            val dir = entry(song)
            val old = File(dir,"audio")
            if (old.isFile && !File(dir,"shared").exists()) {
                File(dir,"bytes").writeText(old.length().toString())
                shared?.publish(dir,song,old)
            } else if(File(dir,"shared").exists()) shared?.move(dir,song,organizeOnly=true)
        }
    }
    private val owner = digest(session.url.toString() + "\u0000" + session.username)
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
            val audio = audio(entry(song))
            put(song.key,audio)
            if (song.job != null) put(song.stream(session.url).toString(),audio)
            if (song.id > 0) put(song.id.toString(),audio)
            if (song.id > 0 && song.albumId > 0)
                put(song.copy(job=null).stream(session.url).toString(),audio)
        }
    }

    fun link(song:Track, file:Child):Boolean {
        val target=entry(song)
        if(target.exists()) return false
        folder.mkdirs()
        val tmp=File(folder,"."+java.util.UUID.randomUUID())
        check(tmp.mkdir())
        try {
            File(tmp,"shared").writeText(file.uri.toString())
            File(tmp,"linked").writeText(file.name)
            File(tmp,"single").createNewFile()
            File(tmp,"organized").createNewFile()
            File(tmp,"bytes").writeText(file.size.toString())
            File(tmp,"song").writeText(JSONObject().put("id",song.id).put("albumId",song.albumId)
                .put("durationMs",song.durationMs).put("favoriteKey",song.favoriteKey).put("favorite",song.favorite)
                .put("artist",song.artist).put("album",song.album).put("title",song.title)
                .put("job",song.job).put("history",song.recordHistory).put("artwork",song.artwork)
                .put("artists",org.json.JSONArray(song.credits)).toString())
            return tmp.renameTo(target)
        } finally { if(tmp.exists()) tmp.deleteRecursively() }
    }

    fun resolve(uri: String): File? {
        if (uri.startsWith(jobs)) return audio(File(folder,"job-" + digest(uri))).takeIf { it.isFile && it.length() > 0 }
        if (!uri.startsWith(prefix)) return null
        val relative = uri.removePrefix(prefix)
        if (!pattern.matches(relative)) return null
        return audio(File(folder, relative.replace('/','-'))).takeIf { it.isFile && it.length() > 0 }
    }
    fun list(): List<Pair<Track, Long>> = folder.listFiles().orEmpty().filter { !it.name.startsWith(".") }
        .mapNotNull { dir -> runCatching {
            val data = JSONObject(File(dir,"song").readText())
            val track = Track(data.getLong("id"), data.getLong("albumId"), data.getString("title"),
                data.getString("artist"), data.getString("album"), favoriteKey=data.text("favoriteKey").ifBlank { null },
                durationMs=data.audioDuration(), favorite=data.optBoolean("favorite"), job = data.text("job").ifBlank { null },
                artwork = data.text("artwork"), recordHistory = data.optBoolean("history",true), credits = data.credits())
            require(entry(track) == dir)
            val size = size(dir)
            require(size > 0)
            track to size
        }.getOrNull() }.sortedBy { it.first.title.lowercase() }

    suspend fun download(api: AurralApi, session: Session, song: Track, kbps: Int? = null, replace:Boolean=false,
        checkpoint: suspend () -> Unit = {}, received:(Int)->Unit = {},
        compressed:(Long,Long)->Unit = {_,_->}, downloaded: suspend () -> Unit = {}) = withContext(Dispatchers.IO) {
        val destination = entry(song)
        if (!replace && destination.exists()) {
            if (size(destination)>0) return@withContext
            destination.deleteRecursively()
        }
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
                        checkpoint()
                        val count = input.read(buf)
                        if (count < 0) break
                        if (audio.length() % (4 * 1024 * 1024) < count && folder.usableSpace < 32L * 1024 * 1024) throw IOException(tr("Espaço insuficiente", "Insufficient space"))
                        output.write(buf,0,count)
                        received(count)
                    }
                }
                if (audio.length() == 0L || (body.contentLength() > 0 && audio.length() != body.contentLength())) throw IOException()
            }
            val original = File(temp,"audio").length()
            downloaded()
            if (kbps != null) {
                val delta=compactAudio(File(temp,"audio"),kbps,song,{api.assets?.tagCover(song)})
                if(replace && delta==0L) throw IOException(tr("Não foi possível reduzir o original.","Could not reduce the original."))
            }
            if(replace) {
                val source=File(temp,"audio")
                val length=source.length()
                val pointer=File(destination,"shared")
                val before=if(pointer.exists()) pointer.mediaUri() else null
                shared!!.publish(destination,song,source)
                check(pointer.exists() && pointer.mediaUri()!=before)
                File(destination,"bytes").writeText(length.toString())
                File(destination,"audio").delete()
                return@withContext
            }
            File(temp,"song").writeText(JSONObject().put("id",song.id).put("albumId",song.albumId)
                .put("job",song.job).put("history",song.recordHistory).put("artists",org.json.JSONArray(song.credits))
                .put("artwork",artworkUrl(session.url,song.artwork)?.encodedPath)
                .put("durationMs",song.durationMs).put("favoriteKey",song.favoriteKey).put("favorite",song.favorite)
                .put("artist",song.artist).put("album",song.album).put("title",song.title).toString())
            ensureActive()
            File(temp,"bytes").writeText(File(temp,"audio").length().toString())
            val result = File(temp,"audio").length()
            shared?.publish(temp,song,File(temp,"audio"))
            if (!temp.renameTo(destination)) {
                shared?.delete(File(temp,"shared"))
                throw IOException()
            }
            if(kbps!=null) compressed(original,result)
        } finally { temp.deleteRecursively() }
    }
    suspend fun compress(song: Track, kbps: Int, skipped: (Skip) -> Unit) = withContext(Dispatchers.IO) {
        val dir = entry(song)
        val file = audio(dir)
        if (file.name != "shared") compactAudio(file,kbps,song,{assets?.tagCover(song)},skipped)
        else {
            val bytes = File(dir,"bytes")
            val delta = shared!!.compress(file,song,kbps,skipped)
            bytes.writeText((bytes.readText().toLong()-delta).toString())
            delta
        }
    }

    suspend fun move(song:Track) = withContext(Dispatchers.IO) { !File(entry(song),"linked").exists() && shared!!.move(entry(song),song) }

    fun remove(song: Track) {
        if(!File(entry(song),"linked").exists()) shared?.delete(File(entry(song),"shared"))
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
    fun savedGroups(validated:List<Track>? = null):Map<String,Boolean> {
        val available = validated?.mapTo(hashSetOf()) { entry(it).name }
        return descriptors().associate { file ->
            file.nameWithoutExtension to runCatching {
                val keys = file.keys()
                keys.isNotEmpty() && keys.all { available?.contains(it) ?: (size(File(folder,it)) > 0) }
            }.getOrDefault(false)
        }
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
    fun planGroup(id: String, title: String, songs: List<Track>, releaseType: String = ""): List<Track> {
        val copies = LocalCopies(list().map { it.first })
        val resolved = copies.plan(songs)
        saveGroup(id,title,resolved,releaseType)
        return resolved.distinctBy { it.key }.filter { copies.find(it) == null }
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
    fun savedDates(songs: List<Track>) = songs.associate { it.key to audio(entry(it)).lastModified() }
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
    private val seen = File(groups,"seen")
    fun rememberCollection(page: Screen) {
        if (page.mix == null && page.parent?.artist != false) return
        val id = page.mix?.let { "list:"+it.id } ?: "album:"+page.parent!!.id
        val rows = org.json.JSONArray()
        val songs = page.tracks.iterator()
        val entries = page.entries.ifEmpty { page.tracks.map { PlaylistEntry(it.key,it.title,it.artist,true) } }
        for (entry in entries) {
            val track = if (entry.ready && songs.hasNext()) songs.next() else null
            rows.put(JSONObject().put("title",entry.title).put("artist",entry.artist)
                .put("key",track?.key).put("id",track?.id))
        }
        if (rows.length()==0) return
        seen.mkdirs()
        val tmp = File.createTempFile("snapshot",".tmp",seen)
        tmp.writeText(JSONObject().put("title",page.mix?.name ?: page.parent?.title)
            .put("type",if(page.mix!=null) "Playlist" else page.parent?.releaseType.orEmpty()).put("rows",rows).toString())
        if(!tmp.renameTo(File(seen,digest(id)+".json"))) tmp.delete()
    }
    fun cachedGroups(songs:List<Track>,includeEmpty:Boolean,playlistsOnly:Boolean=false):List<SavedGroup> {
        val saved = localGroups(songs).associateBy { it.key }.toMutableMap()
        val byKey = songs.associateBy { it.key }
        val byId = songs.filter { it.id>0 }.associateBy { it.id }
        for (file in seen.listFiles().orEmpty().filter { it.extension=="json" }) runCatching {
            val data = JSONObject(file.readText())
            if (playlistsOnly && data.text("type") != "Playlist") return@runCatching
            val rows = data.objects("rows")
            val local = mutableListOf<Track>()
            val entries = rows.map {
                val song = byKey[it.text("key")] ?: byId[it.optLong("id")]
                if(song!=null) local.add(song)
                PlaylistEntry(it.text("key"),it.text("title"),it.text("artist"),song!=null)
            }
            val key = file.nameWithoutExtension
            val previous = saved[key]
            if ((local.isNotEmpty() || includeEmpty) && (previous==null || local.size>=previous.tracks.size))
                saved[key]=SavedGroup(key,data.text("title"),local,releaseKind(data.text("type"),rows.size,false),
                    previous?.added ?: file.lastModified(),entries)
        }
        if (playlistsOnly) return saved.values.filter { it.type == "Playlist" }
        val albums = songs.filter { it.albumId > 0 && it.album.isNotBlank() }.groupBy { it.albumId }
        for ((albumId, tracks) in albums) {
            val key = digest("album:$albumId")
            val existing = saved[key]
            if (existing == null && tracks.none { File(entry(it),"linked").exists() } && tracks.size < 2) continue
            val members = tracks.distinctBy { if (it.id > 0) it.id.toString() else it.key }
            val dates = savedDates(members)
            if (existing == null) {
                saved[key] = SavedGroup(key,members.first().album,members,tr("Álbum","Album"),dates.values.max())
            } else {
                val extras = members.filter { song -> existing.tracks.none { it.key == song.key || song.id > 0 && it.id == song.id } }
                if (extras.isNotEmpty()) saved[key] = existing.copy(tracks=existing.tracks+extras,
                    entries=if (existing.entries.isEmpty()) emptyList() else existing.entries + extras.map {
                        PlaylistEntry(it.key,it.title,it.artist,true,it.album)
                    })
            }
        }
        return saved.values.sortedBy { it.title }
    }
    fun clear() { folder.deleteRecursively(); groups.deleteRecursively() }
}

data class SavedGroup(val key: String, val title: String, val tracks: List<Track>, val type: String, val added: Long, val entries:List<PlaylistEntry> = emptyList())

internal fun releaseKind(type: String,count: Int,playlist: Boolean) = when {
    playlist || type.equals("playlist",true) -> "Playlist"
    type.equals("single",true) -> "Single"
    type.equals("ep",true) -> "EP"
    type.isNotBlank() -> tr("Álbum", "Album")
    count == 1 -> "Single"
    count in 2..6 -> "EP"
    else -> tr("Álbum", "Album")
}
