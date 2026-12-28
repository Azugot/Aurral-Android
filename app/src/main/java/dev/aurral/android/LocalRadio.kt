package dev.aurral.android

import androidx.media3.common.MediaItem
import java.io.IOException
import kotlinx.coroutines.*
import org.json.JSONObject
import kotlin.random.Random

internal const val RADIO_LOCAL = "radio-local"
internal const val RADIO_SEED = "radio-seed"

private val Track.recording get() = if (id > 0) id.toString() else key

internal data class RadioBatch(
    val tracks: List<Track>, val local: Boolean, val seed: Track, val seedAvailable: Boolean = true,
    val stationKey: String = seed.key
) {
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun item(session: Session, track: Track, auto: Boolean): MediaItem {
        val item = track.copy(automatic=auto).media(session.url)
        val extras = android.os.Bundle(item.mediaMetadata.extras!!).apply { putString(RADIO_SEED,stationKey) }
        return item.buildUpon().apply {
            if (local) setCustomCacheKey(RADIO_LOCAL)
        }.setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build()).build()
    }
}

private data class RadioCandidate(val song: Track, val artists: Set<String>, val score: Double)

private fun Track.radioArtists() = artistNames().map(::musicKey).filter { it.isNotBlank() }.toSet()

// History is in playback order, oldest first. Exhaust fresh recordings before recycling old ones.
internal fun localRadio(
    songs: List<Track>, playlists: List<SavedGroup>, seed: Track, current: Track,
    history: List<Track>, tempo: (Track) -> Int = { 0 }, random: Random = Random.Default,
    playable: (Track) -> Boolean = { true }
): List<Track> {
    val previous = buildMap { history.forEachIndexed { index,song -> put(song.recording,index) } }
    val seedArtists = seed.radioArtists()
    val shared = mutableMapOf<String,Double>()
    for (group in playlists) {
        if (group.type != "Playlist") continue
        val members = group.tracks.mapTo(hashSetOf()) { it.recording }
        val affinity = (if (seed.recording in members) 5.0 else 0.0) +
            (if (current.recording in members) 2.0 else 0.0)
        if (affinity == 0.0) continue
        val weight = affinity / (1.0 + members.size / 100.0)
        for (id in members) shared[id] = (shared[id] ?: 0.0) + weight
    }
    val bpm = tempo(seed)
    val recentArtists = current.radioArtists()
    val pool = songs.filter { it.recording != current.recording }.map { song ->
        val artists = song.radioArtists()
        var score = (shared[song.recording] ?: 0.0).coerceAtMost(7.0)
        if (artists.any { it in seedArtists }) score += 8
        if (artists.any { it in recentArtists }) score += 2
        if (seed.albumId > 0 && song.albumId == seed.albumId) score += 2
        if (song.favorite) score += 1
        if (bpm > 0 && kotlin.math.abs(tempo(song)-bpm) <= 8) score += 2
        RadioCandidate(song,artists,score + random.nextDouble(4.0))
    }.sortedWith(compareBy<RadioCandidate> { previous[it.song.recording] ?: -1 }.thenByDescending { it.score })
        .toMutableList()
    val picks = mutableListOf<Track>()
    var artists = recentArtists
    var album = current.albumId
    while (pool.isNotEmpty() && picks.size < 20) {
        val recycled = pool.first().song.recording in previous
        if (recycled && picks.isNotEmpty()) break
        // Recycle the oldest eligible track one at a time in a small library.
        val index = if (recycled) 0 else pool.indices.asSequence()
            .takeWhile { pool[it].song.recording !in previous }
            .maxBy { i ->
                val candidate = pool[i]
                val sameArtist = candidate.artists.any { it in artists }
                val sameAlbum = album > 0 && candidate.song.albumId == album
                candidate.score - (if (sameArtist) 8 else 0) - (if (sameAlbum) 4 else 0)
            }
        val pick = pool.removeAt(index)
        if (!playable(pick.song)) continue
        picks.add(pick.song)
        pool.removeAll { it.song.recording == pick.song.recording }
        artists = pick.artists
        album = pick.song.albumId
    }
    return picks
}

internal suspend fun Aurral.recommend(
    owner: Session, seed: Track, current: Track, history: List<Track>, remoteSeed: JSONObject? = null
): RadioBatch {
    if (!api.blocked && api.assets?.offline != true && connected(owner)) {
        val online = try {
            withTimeoutOrNull(2500) {
                api.radio(owner,remoteSeed ?: seed.seed(),history.map { it.id.toString() })
            }
        } catch (error: IOException) {
            if (error is HttpError && error.status in listOf(401,403)) throw error
            null
        }
        if (!online.isNullOrEmpty() && !api.blocked && api.assets?.offline != true)
            return RadioBatch(online,false,seed)
    }
    return withContext(Dispatchers.IO) {
        val files = Offline(noBackupFilesDir,owner)
        val entries = validated?.takeIf { it.first === owner }?.second ?: files.list()
        val songs = entries.map { listening.display(owner,it.first) }
        val copies = LocalCopies(songs)
        val anchor = copies.find(seed) ?: seed
        val playing = copies.find(current) ?: current
        val groups = files.cachedGroups(songs,false,playlistsOnly=true)
        val tempos = getSharedPreferences("radio-tempo-"+owner.ownerKey,0).all
        val checked = Offline(noBackupFilesDir,owner,this@recommend)
        val vocals = filters.nocapella
        val instruments = filters.nostrumental
        val eligible = songs.filterNot { it.excludedVersion(vocals,instruments) }
        val picks = localRadio(eligible,groups,anchor,playing,history.map { copies.find(it) ?: it },
            tempo={ tempos[it.key] as? Int ?: 0 }) {
            ensureActive()
            checked.playable(it)
        }
        RadioBatch(picks,true,anchor,checked.playable(anchor),seed.key)
    }
}
