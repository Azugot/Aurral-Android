package dev.aurral.android

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

data class Server(
    val url: HttpUrl, val version: String, val pairing: Boolean, val password: Boolean,
    val routeIp: String? = null, val localUsername: String? = null
)
class Session(val url: HttpUrl, val username: String, val token: String?, val routeIp: String? = null) {
    internal val ownerKey by lazy { digest(url.toString() + "\u0000" + username) }
}
data class Track(val id: Long, val albumId: Long, val title: String, val artist: String,
    val album: String = "", val favoriteKey: String? = null, val favorite: Boolean = false,
    val job: String? = null, val artwork: String = "", val recordHistory: Boolean = true, val automatic: Boolean = false, val credits: List<String> = emptyList(), val durationMs: Long = 0L) {
    val key get() = if (job == null) id.toString() else "job:$job"
    val cover get() = if (albumId > 0) albumImage(albumId) else artwork
    fun stream(base: HttpUrl) = if (job == null) base.resolve("api/library/stream/$albumId/$id")!!
        else base.resolve("api/playlists/stream/")!!.withId(job)
}
data class Page(val tracks: List<Track>, val number: Int, val hasMore: Boolean, val cards: List<CardItem> = emptyList(), val entries: List<PlaylistEntry> = emptyList(), val album:CardItem?=null)
internal fun JSONObject.audioDuration(albumId: Long = 0): Long {
    for (field in listOf("files","albums")) {
        val match = objects(field).firstOrNull {
            it.optLong("albumId") == albumId && it.optBoolean("available",true) && it.optLong("durationMs") > 0
        }
        if (match != null) return match.getLong("durationMs")
        if (albumId <= 0) {
            val only = objects(field).filter { it.optBoolean("available",true) }.singleOrNull()
            only?.optLong("durationMs")?.takeIf { it > 0 }?.let { return it }
        }
    }
    return optLong("durationMs").coerceAtLeast(0)
}

class HttpError(val status: Int) : IOException()
class Incompatible : IOException()

class AurralApi(client: OkHttpClient = OkHttpClient()) {
    @Volatile internal var assets: Assets? = null
    @Volatile internal var routes: ServerRoutes? = null
    internal val unavailable = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private object Direct
    @Volatile internal var blocked = false
    internal val http = client.newBuilder()
        .addInterceptor { chain ->
            chain.request().url.checkTransport()
            assets?.intercept(chain) ?: chain.proceed(chain.request())
        }
        .addInterceptor { chain ->
            if (blocked) throw IOException("Offline")
            val request = chain.request()
            val target = if (request.tag(Direct::class.java) == null) routes?.route(request.url) else null
            val routed = if (target == null || target == request.url) request else request.newBuilder().url(target).build()
            val monitor = request.tag(Direct::class.java) == null && routes?.owner?.url?.host == request.url.host
            try {
                chain.proceed(routed).also {
                    if (monitor && it.code >= 500) unavailable.tryEmit(Unit)
                }
            } catch (e: IOException) {
                if (monitor && !chain.call().isCanceled()) unavailable.tryEmit(Unit)
                throw e
            }
        }
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    internal fun destination(url: HttpUrl, address: String?): OkHttpClient {
        val actual = routes?.route(url) ?: url
        return http.forDestination(actual,address.takeIf { actual.host == url.host })
    }

    private val streamPath = Regex("api/(lounge/[A-Za-z0-9_-]+/stream/[A-Za-z0-9_-]+|library/stream/[0-9]+/[0-9]+|playlists/(staging-)?stream/[^/]+)")

    fun streamCall(session: Session, request: Request): Call {
        val target = request.url
        val base = session.url
        if (target.scheme != base.scheme || target.host != base.host || target.port != base.port ||
            target.username.isNotEmpty() || target.password.isNotEmpty() ||
            !target.encodedPath.startsWith(base.encodedPath) ||
            !streamPath.matches(target.encodedPath.removePrefix(base.encodedPath))) throw IOException()
        val builder = request.newBuilder().removeHeader("Authorization")
        session.token?.let { builder.header("Authorization", "Bearer $it") }
        return destination(session.url, session.routeIp).newCall(builder.build())
    }

    internal suspend fun request(
        url: HttpUrl, token: String? = null, body: JSONObject? = null, routeIp: String? = null, array: Boolean = false,
        verb: String = if (body == null) "GET" else "POST", upload: RequestBody? = null, direct: Boolean = false
    ): JSONObject {
        val request = Request.Builder().url(url).apply {
            if (direct) tag(Direct::class.java,Direct)
            if (token != null) header("Authorization", "Bearer $token")
            method(verb, upload ?: body?.toString()?.toRequestBody("application/json".toMediaType()))
        }.build()
        return suspendCancellableCoroutine { continuation ->
            val destination = if (direct) http.forDestination(url,routeIp) else destination(url,routeIp)
            val client = if (verb == "POST" && url.encodedPath.endsWith("/api/play-events"))
                destination.newBuilder().retryOnConnectionFailure(false).build() else destination
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) throw HttpError(it.code)
                            if (it.code == 204) return@use JSONObject()
                            // Bound decompressed JSON too, including chunked responses.
                            val body = it.body ?: throw IOException()
                            val limit = 16L * 1024 * 1024
                            if (body.contentLength() > limit || body.source().request(limit + 1)) throw IOException()
                            val json = body.string()
                            if (array) JSONObject().put("items", org.json.JSONArray(json)) else JSONObject(json)
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    suspend fun bootstrap(base: HttpUrl, routeIp: String? = null): Server {
        val data = request(base.resolve("api/health/bootstrap")!!, routeIp = routeIp)
        val api = data.optJSONObject("api") ?: throw Incompatible()
        if (api.optInt("version") != 2) throw Incompatible()
        val features = api.optJSONArray("features")
        val pairing = (0 until (features?.length() ?: 0)).any { features?.optString(it) == "pairing" }
        val username = data.optJSONObject("user")?.optString("username")?.takeIf { it.isNotBlank() }
        return Server(base, data.optString("appVersion"), pairing, !data.optBoolean("oidcOnly"), routeIp, username)
    }

    suspend fun login(server: Server, username: String, password: String): Session {
        require(server.password && username.isNotBlank() && password.isNotEmpty())
        return authenticate(server, "login", JSONObject().put("username", username.trim()).put("password", password))
    }

    suspend fun pair(server: Server, code: String): Session {
        val normalized = code.trim().uppercase().replace("-", "").replace(" ", "")
        if (!server.pairing || !normalized.matches(Regex("[A-Z0-9]{10}"))) throw InvalidCode()
        return authenticate(server, "pair", JSONObject().put("code", normalized))
    }

    private suspend fun authenticate(server: Server, method: String, body: JSONObject): Session {
        val json = request(server.url.resolve("api/auth/$method")!!, body = body, routeIp = server.routeIp)
        val token = json.getString("token")
        if (token.isBlank() || token == "null") throw Incompatible()
        return Session(server.url, json.getJSONObject("user").getString("username"), token, server.routeIp)
    }

    suspend fun verify(session: Session, direct: Boolean = false) {
        val result = request(session.url.resolve("api/auth/me")!!, session.token, routeIp = session.routeIp, direct = direct)
        if (result.getJSONObject("user").getString("username") != session.username) throw HttpError(401)
    }

    suspend fun logout(session: Session) {
        if (session.token != null) request(session.url.resolve("api/auth/logout")!!, session.token, JSONObject(), session.routeIp)
    }

    fun artworkClient(session: Session): OkHttpClient =
        destination(session.url, session.routeIp).newBuilder().addInterceptor { chain ->
            val request = chain.request()
            if (!allowedArtwork(session.url, request.url)) throw IOException("Invalid artwork path")
            val builder = request.newBuilder().removeHeader("Authorization")
            session.token?.let { builder.header("Authorization", "Bearer $it") }
            chain.proceed(builder.build())
        }.apply {
            val auth = interceptors().removeAt(interceptors().lastIndex)
            interceptors().add(0,auth)
        }.build()

    suspend fun library(
        session: Session, query: String, page: Int = 1, favorites: Boolean = false,
        kind: String = "tracks", parent: CardItem? = null, genre: String = "", sort: String = "",
        pageSize: Int = if (parent?.artist == false) 100 else 40
    ): Page {
        val url = session.url.resolve("api/library")!!.newBuilder()
            .addQueryParameter("kind", kind)
            .addQueryParameter("compact", "true")
            .addQueryParameter("availableOnly", if (parent?.artist == false) "false" else "true")
            .addQueryParameter("pageSize", pageSize.toString())
            .addQueryParameter("page", page.toString())
            .apply {
                if (genre.isNotBlank()) addQueryParameter("genre", genre)
                if (sort.isNotBlank()) addQueryParameter("sort", sort)
                if (favorites) addQueryParameter("favorite", "true")
                if (query.isNotBlank()) addQueryParameter("query", query.trim())
                if (parent != null) {
                    addQueryParameter(if (parent.artist) "artistId" else "albumId", parent.id.toString())
                    if (!parent.artist) addQueryParameter("sort", "album")
                }
            }.build()
        val data = request(url, session.token, routeIp = session.routeIp)
        val albums = data.albumCards()
        val cards = when (kind) {
            "artists" -> data.objects("artists").map { CardItem(it.getLong("id"), it.getString("name"), artist = true) }
            "albums" -> albums
            else -> emptyList()
        }
        val byId = albums.associateBy { it.id }
        val selected = parent?.takeUnless { it.artist }?.id
        val items = if (kind != "tracks") emptyList() else data.objects("tracks").mapNotNull { track ->
            val files = track.objects("files").filter { it.optBoolean("available") && it.optLong("albumId") > 0 }
            val album = files.firstOrNull { it.optLong("albumId") == selected }?.optLong("albumId")
                ?: selected ?: files.firstOrNull()?.optLong("albumId") ?: track.optJSONArray("albums")?.optJSONObject(0)?.optLong("albumId")
            if (album == null || album <= 0) return@mapNotNull null
            val info = byId[album]
            val artist = track.text("artistName").ifBlank { info?.subtitle.orEmpty() }
            Track(track.getLong("id"), album, track.getString("title"), artist, info?.title.orEmpty(),
                track.text("identityKey").takeIf { it.isNotBlank() }?.let { "song:$it" }, track.optBoolean("userFavorite"), credits = track.credits(),
                durationMs = track.audioDuration(album))
                .takeIf { track.optBoolean("available") || (selected != null && assets?.session === session && assets?.hasLocal(it) == true) }
        }
        val entries = if (selected == null) emptyList() else {
            val ids = items.map { it.id }.toSet()
            data.objects("tracks").map { PlaylistEntry(it.text("id"),it.text("title"),it.text("artistName").ifBlank { parent.subtitle },it.optLong("id") in ids) }
        }
        return Page(items, data.getInt("page"), data.getBoolean("hasMore"), cards, entries, selected?.let { byId[it] })
    }
}
