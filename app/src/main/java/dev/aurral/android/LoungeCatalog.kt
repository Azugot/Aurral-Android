package dev.aurral.android

import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun LanSong.sameRecording(otherTitle: String, otherDuration: Long) =
    musicKey(title) == musicKey(otherTitle) &&
        (otherDuration <= 0 || duration <= 0 || kotlin.math.abs(otherDuration - duration) <= 2000)

internal data class LoungeTrack(val owner: String, val token: String, val track: Track) {
    val title = listOf(track.title, track.artist).filter { it.isNotBlank() }.joinToString(" · ").take(150)
    val match = musicKey(title)
    fun matches(song: LanSong) = song.sameRecording(title, track.durationMs)
}

internal data class LoungeGroup(val owner: String, val title: String, val playlist: Boolean, val songs: List<LoungeTrack>)

internal class LoungeCatalog(val songs: List<LoungeTrack>, val groups: List<LoungeGroup>,
                            val version: String = UUID.randomUUID().toString()) {
    val byToken = songs.associateBy { it.token }

    // References are scoped to this snapshot. Never send local URIs, server IDs or credentials.
    fun pages(): List<JSONArray> {
        val pages = mutableListOf(JSONArray())
        fun append(row: JSONArray) {
            if (pages.last().length() >= 96) pages.add(JSONArray())
            pages.last().put(row)
        }
        songs.forEach { ( _, token, track) ->
            append(JSONArray().put(token).put(track.title.take(300)).put(track.artist.take(300))
                .put(track.album.take(300)).put(track.durationMs))
        }
        groups.forEachIndexed { index, group ->
            group.songs.chunked(64).forEach { part ->
                append(JSONArray().put(index).put(group.title.take(300)).put(group.playlist)
                    .put(JSONArray(part.map { it.token })))
            }
        }
        return pages
    }

    companion object {
        fun read(store: Offline, owner: String): LoungeCatalog {
            val entries = store.list().filter { it.second in 1..200L*1024*1024 }.map { it.first }
            val dates = store.savedDates(entries)
            val songs = entries.sortedByDescending { dates[it.key] }.map {
                LoungeTrack(owner, UUID.randomUUID().toString(), it)
            }
            val index = songs.associateBy { it.track.key }
            val groups = store.cachedGroups(entries, false).mapNotNull { group ->
                val tracks = group.tracks.mapNotNull { index[it.key] }
                if (tracks.isEmpty()) null else LoungeGroup(owner, group.title, group.type == "Playlist", tracks)
            }
            return LoungeCatalog(songs, groups)
        }

        suspend fun fetch(owner: String, previous: LoungeCatalog?, request: suspend (Int) -> JSONObject): LoungeCatalog? =
            withContext(Dispatchers.Default) {
                val first = request(0)
                if (!first.optBoolean("ok")) return@withContext null
                val version = first.getString("version")
                if (previous?.version == version) return@withContext previous
                val count = first.getInt("count")
                require(count in 1..2048)
                val songs = linkedMapOf<String, LoungeTrack>()
                val groups = linkedMapOf<Int, LoungeGroup>()
                val members = mutableMapOf<Int, MutableList<LoungeTrack>>()
                var references = 0
                repeat(count) { page ->
                    val data = if (page == 0) first else request(page)
                    require(data.getString("version") == version)
                    val rows = data.getJSONArray("rows")
                    require(rows.length() <= 96)
                    repeat(rows.length()) { i ->
                        val row = rows.getJSONArray(i)
                        if (row.get(0) is String) {
                            val token = row.getString(0)
                            require(token.length == 36)
                            songs[token] = LoungeTrack(owner, token, Track(0, 0, row.getString(1).take(300),
                                row.getString(2).take(300), row.getString(3).take(300), durationMs = row.getLong(4)))
                        } else {
                            val id = row.getInt(0)
                            val tracks = members.getOrPut(id) { mutableListOf() }
                            groups.getOrPut(id) { LoungeGroup(owner, row.getString(1).take(300), row.getBoolean(2), tracks) }
                            val keys = row.getJSONArray(3)
                            references += keys.length()
                            require(keys.length() <= 64 && references <= 500000)
                            repeat(keys.length()) { tracks.add(songs.getValue(keys.getString(it))) }
                        }
                    }
                }
                LoungeCatalog(songs.values.toList(), groups.values.toList(), version)
            }
    }
}
