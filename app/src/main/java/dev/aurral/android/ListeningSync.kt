package dev.aurral.android

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** A separate journal for each account, shared by the playback service and library. */
internal class ListeningSync(private val app: Aurral) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sender = Mutex()
    private fun store(session: Session) = app.getSharedPreferences("listening-" + session.ownerKey,0)
    private fun available(session: Session) = app.session === session && !app.api.blocked && app.api.assets?.offline != true

    fun pending(session: Session) = store(session).all.keys.any { it.startsWith("play/") || it.startsWith("like/") }

    fun display(session: Session, song: Track): Track {
        val prefs = store(session)
        val key = song.favoriteKey ?: prefs.getString("identity/" + song.key,null) ?: "lookup/" + song.key
        return song.copy(favoriteKey=key, favorite=prefs.getBoolean("state/$key",song.favorite))
    }

    suspend fun favorite(session: Session, song: Track, enabled: Boolean) = withContext(Dispatchers.IO) {
        val key = requireNotNull(song.favoriteKey)
        val value = JSONObject().put("enabled",enabled).put("id",song.id).put("song",song.key)
            .put("artist",song.artist).put("title",song.title).put("revision",java.util.UUID.randomUUID().toString())
        synchronized(this@ListeningSync) {
            if (!store(session).edit().putBoolean("state/$key",enabled).putString("like/$key",value.toString()).commit())
                throw IOException()
        }
        flush(session)
    }

    fun play(session: Session, song: Track, duration: Long, time: Long) {
        if (song.artist.isBlank() || song.title.isBlank()) return
        val data = song.playEvent(duration,time)
        store(session).edit().putString("play/$time/" + song.key,data.toString()).apply()
        flush(session)
    }

    private suspend fun recorded(session: Session, event: JSONObject): Boolean {
        val time = event.getLong("playedAt")
        var offset = 0
        while (true) {
            val url = session.url.resolve("api/play-events?limit=100&offset=$offset")!!
            val rows = app.api.request(url,session.token,routeIp=session.routeIp).getJSONArray("events")
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (row.getLong("playedAt") < time) return false
                if (row.getLong("playedAt") == time && row.getString("trackId") == event.getString("trackId")) return true
            }
            if (rows.length() < 100) return false
            offset += rows.length()
        }
    }

    private suspend fun send(session: Session, key: String, value: JSONObject): String? {
        val prefs = store(session)
        if (key.startsWith("like/")) {
            val identity = key.removePrefix("like/")
            val resolved = if (identity.startsWith("lookup/")) {
                val tracks = app.api.library(session,value.getString("title")).tracks
                val song = if (value.getLong("id") > 0) tracks.firstOrNull { it.id == value.getLong("id") }
                    else tracks.singleOrNull { musicKey(it.title) == musicKey(value.getString("title")) &&
                        musicKey(it.artist) == musicKey(value.getString("artist")) }
                song?.favoriteKey ?: throw IOException()
            } else identity
            app.api.favorite(session,resolved,value.getBoolean("enabled"))
            return resolved
        }
        if (prefs.getBoolean("sent/$key",false) && recorded(session,value)) return null
        // Persist before POST so a lost response or process restart triggers reconciliation.
        if (!prefs.edit().putBoolean("sent/$key",true).commit()) throw IOException()
        app.api.request(session.url.resolve("api/play-events")!!,session.token,value,session.routeIp)
        return null
    }

    fun flush(session: Session) {
        if (!available(session)) return
        scope.launch {
            sender.withLock {
                val prefs = store(session)
                val keys = prefs.all.keys.filter { it.startsWith("like/") || it.startsWith("play/") }.sorted()
                for (key in keys) {
                    if (!available(session)) break
                    val raw = prefs.getString(key,null) ?: continue
                    try {
                        val value = JSONObject(raw)
                        val identity = send(session,key,value)
                        synchronized(this@ListeningSync) {
                            if (prefs.getString(key,null) == raw) {
                                val edit = prefs.edit().remove(key).remove("sent/$key")
                                if (identity != null) edit.putString("identity/" + value.getString("song"),identity)
                                    .putBoolean("state/$identity",value.getBoolean("enabled"))
                                edit.commit()
                            }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: HttpError) { if (e.status >= 500 || e.status == 401) break }
                    catch (_: IOException) { if (!key.startsWith("like/lookup/")) break }
                    catch (_: org.json.JSONException) { /* Preserve the pending event for a later check. */ }
                }
            }
        }
    }
}
