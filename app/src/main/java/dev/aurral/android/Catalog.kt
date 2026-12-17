package dev.aurral.android

import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject

data class CardItem(val id: Long, val title: String, val subtitle: String = "", val artist: Boolean = false, val releaseType: String = "", val groupId:String="") {
    fun image(width: Int = 240): String =
        "api/library/${if (artist) "artists" else "albums"}/$id/cover?w=$width"
}

data class Shelf(val key: String, val albums: List<CardItem>) {
    val title get() = when (key) {
        "newest" -> tr("Adicionados recentemente", "Recently added")
        "played" -> tr("Ouvidos recentemente", "Recently played")
        "plays" -> tr("Mais ouvidos", "Most played")
        "released" -> tr("Lançamentos", "New releases")
        else -> tr("Redescubra", "Rediscover")
    }
}
data class Suggestion(val name: String, private val tag: String, val image: String, val alternate: String = "",
    private val source: String = "") {
    val reason get() = if (source.isBlank()) tag else tr("Por ouvir $source", "Because you listened to $source")
}
data class Release(val title: String, val artist: String, val mbid: String, val artistMbid: String,
    val image: String = "", val owned: Boolean = false) {
    val requestable get() = !owned && listOf(title, artist, mbid, artistMbid).all { it.isNotBlank() }
}
data class Results(
    val tracks: List<Track> = emptyList(), val albums: List<CardItem> = emptyList(),
    val artists: List<CardItem> = emptyList(), val releases: List<Release> = emptyList(),
    val names: List<Suggestion> = emptyList(), val unavailable: Boolean = false
)

internal fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key).trim()
internal fun JSONObject.objects(key: String): List<JSONObject> {
    val entries = optJSONArray(key) ?: return emptyList()
    return (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }
}

internal fun JSONObject.albumCards(): List<CardItem> {
    val names = objects("artists").associate { it.optLong("id") to it.text("name") }
    return objects("albums").map {
        CardItem(it.getLong("id"), it.text("title"), names[it.optLong("artistId")] ?: it.text("albumArtist"),
            groupId=it.text("releaseGroupMbid"),releaseType = it.text("releaseType").ifBlank { it.text("albumType") }.ifBlank { it.text("primaryType") })
    }
}

private const val MBID = "[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}"
private val artistPhoto = Regex("api/artists/$MBID/image")
private val cachedName = Regex("[a-fA-F0-9]{64}[.][a-zA-Z0-9]+")
private val libraryCover = Regex("api/library/(artists|albums)/[0-9]+/cover")
private val playlistCover = Regex("api/playlists/artwork/[a-zA-Z0-9_-]+")
private val catalogCover = Regex("api/artists/release-group/[A-Za-z0-9-]+/cover/image")

internal fun allowedArtwork(base: HttpUrl, target: HttpUrl): Boolean {
    if (target.scheme != base.scheme || target.host != base.host || target.port != base.port ||
        target.username.isNotEmpty() || target.password.isNotEmpty()) return false
    val path = target.encodedPath
    if (!path.startsWith(base.encodedPath)) return false
    val local = path.removePrefix(base.encodedPath)
    return Regex("api/discover/playlists/[^/]+/[^/]+/cover").matches(local) || local == "api/hub-link/friends/art" || playlistCover.matches(local) || artistPhoto.matches(local) || libraryCover.matches(local) || catalogCover.matches(local) ||
        local.startsWith("api/image-proxy/") || local == "api/image-proxy"
}

fun artworkUrl(base: HttpUrl, path: String): HttpUrl? {
    if (path.isBlank()) return null
    val local = when {
        cachedName.matches(path) -> "api/image-proxy/$path"
        path.startsWith("/api/") -> path.drop(1)
        else -> path
    }
    return base.resolve(local)?.takeIf { allowedArtwork(base, it) }
}

data class Overview(val shelves: List<Shelf>, val genres: List<String>, val count: Int?)
suspend fun AurralApi.home(session: Session) = overview(session).shelves

suspend fun AurralApi.overview(session: Session): Overview {
    val data = request(session.url.resolve("api/library/home?limit=12")!!, session.token, routeIp = session.routeIp)
    val albums = data.albumCards().associateBy { it.id }
    val rails = data.getJSONObject("rails")
    val shelves = listOf("newest", "played", "plays", "random", "released").mapNotNull { key ->
        val ids = rails.optJSONArray(key) ?: return@mapNotNull null
        val items = (0 until ids.length()).mapNotNull { albums[ids.optLong(it)] }.distinctBy { it.id }
        if (items.isEmpty()) null else Shelf(key, items)
    }
    val genres = data.objects("genres").sortedByDescending { it.optInt("tracks") }
        .map { it.text("name") }.filter(String::isNotBlank).distinct()
    return Overview(shelves, genres, data.optInt("trackTotal", -1).takeIf { it >= 0 })
}

private fun JSONObject.suggestion() = Suggestion(text("name"),
    optJSONArray("tags")?.optString(0).orEmpty(), text("image").ifBlank { text("imageUrl") },
    listOf("id", "mbid", "artistMbid", "navigateTo").map { text(it) }.firstOrNull { Regex(MBID).matches(it) }
        ?.let { "api/artists/$it/image?w=400" }.orEmpty(), text("sourceArtist"))

suspend fun AurralApi.discovery(session: Session): List<Suggestion> {
    val data = request(session.url.resolve("api/discover?limit=16")!!, session.token, routeIp = session.routeIp)
    return data.objects("recommendations").ifEmpty { data.objects("globalTop") }.map { it.suggestion() }
        .filter { it.name.isNotEmpty() }.distinctBy { it.name }.take(16)
}

suspend fun AurralApi.searchResults(session: Session, query: String, local: Boolean): Results {
    val endpoint = if (local) "library" else "unified"
    val url = session.url.resolve("api/search/$endpoint")!!.newBuilder()
        .addQueryParameter("q", query.trim()).addQueryParameter("limit", "12").build()
    val data = request(url, session.token, routeIp = session.routeIp)
    val albums = data.objects("albums")
    val artists = data.objects("artists")
    val tracks = data.objects("tracks")
    val playable = tracks.mapNotNull {
        val id = it.optLong(if (local) "id" else "libraryTrackId")
        val albumId = it.optLong("libraryAlbumId")
        if (id <= 0 || albumId <= 0 || it.text("streamPath").isBlank()) return@mapNotNull null
        Track(id, albumId, it.text("title"), it.text("artistName"), it.text("albumTitle"), credits = it.credits(), durationMs = it.audioDuration(albumId))
    }
    if (local) return Results(playable,
        albums.filter { it.optLong("libraryId") > 0 }.map {
            CardItem(it.getLong("libraryId"), it.text("title"), it.text("artistName"),groupId=it.text("releaseGroupMbid"),releaseType = it.text("releaseType"))
        },
        artists.filter { it.optLong("libraryId") > 0 }.map {
            CardItem(it.getLong("libraryId"), it.text("name"), artist = true)
        })
    val releases = albums.map {
        Release(it.text("title"), it.text("artistName"), it.text("id"), it.text("artistMbid"),
            it.text("coverUrl"), it.optBoolean("inLibrary"))
    } + tracks.filter { !it.optBoolean("inLibrary") && it.text("albumMbid").isNotBlank() }.map {
        Release(it.text("albumTitle"), it.text("artistName"), it.text("albumMbid"),
            it.text("artistMbid"), it.text("coverUrl"))
    }
    return Results(tracks = playable, names = artists.map { it.suggestion() }.filter { it.name.isNotBlank() },
        releases = releases.filter { it.title.isNotBlank() }.distinctBy { it.mbid.ifBlank { it.artist + it.title } },
        unavailable = data.text("status") == "unavailable")
}

suspend fun AurralApi.favorite(session: Session, key: String, enabled: Boolean) {
    require(key.startsWith("song:") && key.length > 5)
    val body = JSONObject().put("ids", JSONArray().put(key)).put("starred", enabled)
    request(session.url.resolve("api/library/favorites")!!, session.token, body, session.routeIp)
}

suspend fun AurralApi.requestAlbum(session: Session, release: Release): Boolean {
    require(release.requestable)
    val body = JSONObject().put("albumMbid", release.mbid).put("albumName", release.title)
        .put("artistMbid", release.artistMbid).put("artistName", release.artist)
    val response = request(session.url.resolve("api/library/albums/request")!!, session.token, body, session.routeIp)
    if (!response.optBoolean("success")) throw java.io.IOException(tr("Pedido recusado", "Request declined"))
    return response.optBoolean("queued")
}
