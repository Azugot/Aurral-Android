package dev.aurral.android

import kotlinx.coroutines.*

enum class Availability { ALL, DEVICE, SERVER }

internal class MusicQuery(text: String) {
    private val words = musicKey(text).split(' ').filter(String::isNotEmpty)
    fun matches(title: String, artist: String, album: String = ""): Boolean {
        if (words.isEmpty()) return true
        val fields = musicKey("$title $artist $album")
        return words.all { it in fields }
    }
    fun matches(track: Track) = matches(track.title,track.artist,track.album)

    // Some servers search each field separately. Look up the most specific term
    // and check all the terms against each candidate on the phone.
    suspend fun supplement(app: Aurral, owner: Session, tracks: List<Track>): List<Track> {
        if (tracks.any(::matches)) return tracks
        val token = words.maxByOrNull { it.length } ?: return tracks
        val matches = mutableListOf<Track>()
        var page = 1
        while (page <= 3) {
            val result = try {
                app.api.library(owner,token,page,pageSize=100)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { break }
            matches.addAll(result.tracks.filter(::matches))
            if (!result.hasMore || result.number != page || matches.size >= 40) break
            page++
        }
        return (matches + tracks).distinctBy { it.key }
    }
}

internal suspend fun Aurral.searchMusic(owner: Session, screen: Screen, offline: Boolean): Screen = coroutineScope {
    val term = screen.query.trim()
    val query = MusicQuery(term)
    val device = async(Dispatchers.IO) {
        if (screen.availability == Availability.SERVER) emptyList()
        else Offline(noBackupFilesDir,owner,this@searchMusic).list().map { it.first }
            .filter(query::matches).map { listening.display(owner,it) }
    }
    if (offline || screen.availability == Availability.DEVICE)
        return@coroutineScope screen.copy(busy=false,tracks=device.await())
    suspend fun lookup(local: Boolean) = try {
        api.searchResults(owner,term,local)
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { Results(unavailable=true) }
    val remote = async { if (screen.availability == Availability.ALL) lookup(false) else Results() }
    val library = lookup(true)
    val server = query.supplement(this@searchMusic,owner,library.tracks)
    val catalog = remote.await()
    val available = (server + catalog.tracks).distinctBy { it.key }
    val copies = LocalCopies(available)
    val merged = available + device.await().filter { copies.find(it) == null }
    screen.copy(busy=false,local=library,catalog=catalog,tracks=merged.sortedByDescending { query.matches(it) },
        error=when {
            library.unavailable && catalog.unavailable -> tr("Não foi possível pesquisar online.","Online search failed.")
            library.unavailable -> tr("Pesquisa na biblioteca indisponível.","Library search unavailable.")
            catalog.unavailable -> tr("Catálogo externo indisponível.","External catalog unavailable.")
            else -> null
        })
}
