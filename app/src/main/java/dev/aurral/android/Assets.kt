package dev.aurral.android

import android.net.ConnectivityManager
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import org.json.JSONArray

internal fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    .joinToString("") { "%02x".format(it) }
internal fun Aurral.connected(session: Session): Boolean =
    session.url.host in setOf("localhost","127.0.0.1") || getSystemService(ConnectivityManager::class.java)?.activeNetwork != null

private fun File.atomic(bytes: ByteArray) {
    parentFile?.mkdirs()
    val tmp = File.createTempFile("asset", ".tmp", parentFile)
    try { tmp.writeBytes(bytes); if (!tmp.renameTo(this)) throw IOException() }
    finally { tmp.delete() }
}

internal class Assets(private val app: Aurral, val session: Session) {
    @Volatile var offline = false
    fun hasLocal(song: Track) = app.downloaded.value.containsKey(song.stream(session.url).toString())
    val cache = File(app.cacheDir, "browse/" + session.ownerKey)
    private val saved = File(app.noBackupFilesDir,"extras/" + session.ownerKey)
    private fun picture(url: HttpUrl) = File(saved, digest(url.encodedPath) + ".image")
    private fun words(song: Track) = File(saved,digest(song.key) + ".lyrics")
    private val art = app.api.artworkClient(session)
    fun clear() { cache.deleteRecursively(); saved.deleteRecursively() }
    suspend fun proxy(src: HttpUrl): String? = withContext(Dispatchers.IO) {
        val mapping = File(cache,digest("proxy:" + src.toString()))
        val remembered = read(mapping)?.let { artworkUrl(session.url,String(it)) }
        if (remembered != null && (offline || mapping.lastModified() > System.currentTimeMillis()-86400000))
            return@withContext remembered.toString()
        if (offline) return@withContext null
        val response = app.api.request(session.url.resolve("api/image-proxy")!!,session.token,
            JSONObject().put("src",src.toString()),session.routeIp)
        val local = artworkUrl(session.url,response.text("url")) ?: return@withContext null
        if (app.session === session) runCatching { mapping.atomic(local.encodedPath.toByteArray()) }
        local.toString()
    }
    private fun read(file: File): ByteArray? = runCatching { file.readBytes() }.getOrNull()

    fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        val base = session.url.resolve("api/")!!.toString()
        val path = url.toString().substringBefore('?').removePrefix(base)
        if (request.method != "GET" || !url.toString().startsWith(base) ||
            request.header("Authorization") != session.token?.let { "Bearer $it" }) return chain.proceed(request)
        val image = allowedArtwork(session.url,url)
        if (!image && path !in setOf("library","library/home","discover","lyrics","search/library","search/unified","playlists/status") &&
            !path.startsWith("discover/playlists") && !path.startsWith("playlists/jobs/")) return chain.proceed(request)
        val cacheBase = if (image) url.newBuilder().removeAllQueryParameters("w").build().toString()
            else if (path == "lyrics") url.newBuilder().removeAllQueryParameters("durationMs").build().toString()
            else url.toString()
        val small = (url.queryParameter("w")?.toIntOrNull() ?: 720) <= 200
        val key = if (!image) cacheBase else if (small) "thumb:$cacheBase" else "art:$cacheBase"
        val playlist = path == "playlists/status" || path.startsWith("playlists/jobs/")
        val file = File(if (playlist) File(saved,"playlists") else cache,digest(key))
        fun cached(fallback: Boolean = true): Response? {
            val bytes = read(file) ?: (if (image && fallback) {
                read(picture(url)) ?: read(File(cache,digest(if (small) "art:$cacheBase" else "thumb:$cacheBase")))
                    ?: read(File(cache,digest(cacheBase)))
            } else null) ?: return null
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Local")
                .body(bytes.toResponseBody((if (image) "image/jpeg" else "application/json").toMediaType())).build()
        }
        if (offline || !app.connected(session)) return cached() ?: throw IOException("offline")
        if (image && file.lastModified() > System.currentTimeMillis()-86400000) cached(false)?.let { return it }
        val response = try { chain.proceed(request) } catch (e: IOException) { return cached() ?: throw e }
        if (image && response.code in 500..599) cached()?.let { response.close(); return it }
        if (response.code == 200 && app.session === session && response.body?.contentType()?.type == (if (image) "image" else "application")) {
            runCatching {
                val bytes = response.peekBody(4_194_305).bytes()
                if (bytes.size in 1..4_194_304) {
                    file.atomic(bytes)
                    if (!playlist) trim(bytes.size)
                }
            }
        }
        return response
    }
    private var bytesSinceTrim = TRIM_INTERVAL
    private companion object { const val TRIM_INTERVAL = 4 * 1024 * 1024 }

    // Batch directory walks instead of sorting the entire cache for every cover.
    @Synchronized private fun trim(written: Int) {
        bytesSinceTrim += written
        if (bytesSinceTrim < TRIM_INTERVAL) return
        bytesSinceTrim = 0
        var used = 0L
        cache.listFiles()?.filterNot { it.name.endsWith(".tmp") }?.map { it to it.lastModified() }?.sortedByDescending { it.second }?.forEach { (it, _) ->
            used += it.length()
            if (used > 96L * 1024 * 1024) it.delete()
        }
    }
    suspend fun lyrics(song: Track, duration: Long): List<Verse> = withContext(Dispatchers.IO) {
        val file = words(song)
        val local = runCatching { JSONObject(file.readText()).objects("lines").map {
            Verse(if (it.isNull("time")) null else it.getLong("time"),it.getString("value"))
        } }.getOrNull()
        if (!local.isNullOrEmpty()) return@withContext local
        val lines = app.api.lyrics(session,song,duration)
        if (lines.isNotEmpty() && app.session === session && Offline(app.noBackupFilesDir,session).resolve(song.stream(session.url).toString()) != null) {
            val data = JSONArray()
            lines.forEach { data.put(JSONObject().put("time",it.time).put("value",it.value)) }
            runCatching { file.atomic(JSONObject().put("lines",data).toString().toByteArray()) }
        }
        lines
    }
    fun offlineArt(song:Track) = artworkUrl(session.url,song.cover)?.let { read(picture(it)) }
    fun offlineLyrics(song:Track) = runCatching {
        JSONObject(words(song).readText()).getJSONArray("lines")
    }.getOrNull()
    fun tagCover(song:Track):ByteArray? {
        val url=artworkUrl(session.url,if(song.albumId>0) albumImage(song.albumId,480) else song.cover) ?: return null
        return read(picture(url)) ?: runCatching {
            art.newCall(Request.Builder().url(url).build()).execute().use {
                if(it.isSuccessful) it.peekBody(4194305).bytes().takeIf { data -> data.size in 1..4194304 } else null
            }
        }.getOrNull()
    }
    suspend fun pin(song: Track) = withContext(Dispatchers.IO) {
        val url = artworkUrl(session.url,if (song.albumId > 0) albumImage(song.albumId,480) else song.cover)
        if (url != null && !picture(url).exists()) runCatching {
            art.newCall(Request.Builder().url(url).build()).execute().use {
                if (it.isSuccessful && it.body?.contentType()?.type == "image") {
                    val bytes = it.peekBody(4_194_305).bytes()
                    if (bytes.size in 1..4_194_304 && app.session === session) picture(url).atomic(bytes)
                }
            }
        }
        ensureActive()
        try { lyrics(song,0) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
    }
    fun unpin(song: Track, others: List<Track>) {
        words(song).delete()
        val url = artworkUrl(session.url,song.cover) ?: return
        if (others.none { artworkUrl(session.url,it.cover)?.encodedPath == url.encodedPath }) picture(url).delete()
    }
}
