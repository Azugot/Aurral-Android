package dev.aurral.android

import android.content.Context
import android.media.MediaMetadataRetriever as Tags
import android.net.Uri
import java.text.Normalizer
import java.io.File
import kotlinx.coroutines.*
import kotlin.math.abs

internal data class Recording(val title:String, val artist:String, val album:String, val duration:Long, val bytes:Long)
internal data class Candidate(val track:Track, val duration:Long, val bytes:Long)
private val marks=Regex("\\p{M}+")
private val separators=Regex("[^\\p{L}\\p{N}]+")
internal fun musicKey(text:String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
    .replace(marks,"").replace(separators," ").trim()

internal fun Recording.match(catalog:List<Candidate>):Track? = matches(catalog).singleOrNull()

private fun Recording.matches(catalog:List<Candidate>):List<Track> {
    val name=musicKey(title)
    val by=musicKey(artist)
    val release=musicKey(album)
    if(name.isEmpty()) return emptyList()
    val scored=catalog.mapNotNull { candidate ->
        val song=candidate.track
        val exactSize=bytes>0 && candidate.bytes==bytes
        val timed=duration>0 && candidate.duration>0
        val difference=abs(duration-candidate.duration)
        if(musicKey(song.title)!=name || (timed && difference>3500)) return@mapNotNull null
        val artistMatch=by.isNotBlank() && (by==musicKey(song.artist) || song.artistNames().any { musicKey(it)==by })
        val albumMatch=release.isNotEmpty() && release==musicKey(song.album)
        if(by.isNotEmpty() && !artistMatch) return@mapNotNull null
        if(!artistMatch && !(timed && (albumMatch || exactSize))) return@mapNotNull null
        val score=(if(exactSize) 6 else 0)+(if(albumMatch) 4 else 0)+(if(timed && difference<=1000) 1 else 0)
        song to score
    }.sortedByDescending { it.second }.distinctBy { it.first.id to it.first.albumId }
    val best = scored.firstOrNull() ?: return emptyList()
    return scored.takeWhile { it.second == best.second }.map { it.first }
}

private val trackNumber=Regex("^\\d{1,3}[. _-]+")
private val suffix=Regex(" \\([0-9a-f]{8}\\)$")
internal fun readRecording(context:Context, file:Child):Recording? {
    val reader=Tags()
    return try {
        reader.setDataSource(context,file.uri)
        fun field(key:Int)=reader.extractMetadata(key)?.trim().orEmpty()
        val filename=file.name.substringBeforeLast('.').replace(suffix,"").replace(trackNumber,"")
        val artist=field(Tags.METADATA_KEY_ARTIST).ifBlank { field(Tags.METADATA_KEY_ALBUMARTIST) }
        val parts=filename.split(" - ",limit=2)
        val reversed=parts.size==2 && artist.isNotBlank() && musicKey(parts.last())==musicKey(artist)
        val duration=field(Tags.METADATA_KEY_DURATION).toLongOrNull() ?: return null
        if(duration<=0) return null
        Recording(field(Tags.METADATA_KEY_TITLE).ifBlank { if(reversed) parts.first() else parts.last() },
            artist.ifBlank { if(parts.size==2) parts.first() else "" },field(Tags.METADATA_KEY_ALBUM),duration,file.size)
    } catch (_:Exception) { null } finally { runCatching { reader.release() } }
}

internal suspend fun scanFolder(app:Aurral,session:Session,tree:Uri?, choose: suspend (String,List<String>) -> Int = { _,_ -> -1 }, progress:(String)->Unit):String = withContext(Dispatchers.IO) {
    val files=Offline(app.noBackupFilesDir,session,app)
    val known=files.index(files.list().map { it.first }).values.toSet().filter { it.name=="shared" }.map { it.mediaUri() }.toSet()
    val audio=app.contentResolver.inventory(tree).filter { it.uri !in known && it.size>0 &&
        it.name.substringAfterLast('.',"").lowercase() in setOf("mp3","aac","m4a","mp4","ogg","opus","flac","wav","wma","webm") }
    if(audio.isEmpty()) return@withContext tr("Nenhum áudio novo acessível. Se necessário, selecione a pasta no Android.",
        "No new accessible audio. If needed, select the folder in Android.")
    val recordings=audio.mapIndexedNotNull { i,file ->
        ensureActive()
        progress(tr("Lendo metadados","Reading metadata")+" · ${i+1}/${audio.size}")
        readRecording(app,file)?.let { file to it }
    }
    val names=recordings.mapTo(hashSetOf()) { musicKey(it.second.title) }
    if(names.isEmpty()) return@withContext tr("Nenhum áudio reconhecido.","No recognizable audio.")
    val index=mutableMapOf<String,MutableList<Candidate>>()
    var number=1
    while(true) {
        ensureActive()
        progress(tr("Lendo biblioteca","Reading library")+" · $number")
        val url=session.url.resolve("api/library")!!.newBuilder().addQueryParameter("kind","tracks")
            .addQueryParameter("availableOnly","false").addQueryParameter("pageSize","100")
            .addQueryParameter("page",number.toString()).build()
        val page=app.api.request(url,session.token,routeIp=session.routeIp)
        val albums=page.albumCards().associateBy { it.id }
        for(row in page.objects("tracks")) {
            val id=row.optLong("id")
            val title=row.text("title")
            if(id<=0 || title.isBlank() || musicKey(title) !in names) continue
            val variants=row.objects("files").ifEmpty { row.objects("albums") }
            for(media in variants) {
                val album=media.optLong("albumId")
                if(album<=0) continue
                val card=albums[album]
                val song=Track(id,album,title,row.text("artistName").ifBlank { card?.subtitle.orEmpty() },
                    card?.title.orEmpty(),credits=row.credits(),durationMs=media.audioDuration())
                index.getOrPut(musicKey(title)) { mutableListOf() }.add(Candidate(song,media.optLong("durationMs"),media.optLong("size")))
            }
        }
        if(!page.optBoolean("hasMore") || page.optInt("page")!=number) break
        number++
    }
    var count=0
    val candidates = linkedMapOf<Pair<Long,Long>,MutableList<Pair<Track,Child>>>()
    recordings.forEachIndexed { i,(file,tags) ->
        ensureActive()
        progress(tr("Identificando","Matching")+" · ${i+1}/${recordings.size}")
        val matches = tags.matches(index[musicKey(tags.title)].orEmpty())
        val match = when (matches.size) {
            0 -> null
            1 -> matches.first()
            else -> matches.getOrNull(choose(file.name,matches.map {
                "${it.title} · ${it.artist} · ${it.album} (#${it.albumId})"
            }))
        } ?: return@forEachIndexed
        val song = match.copy(album = match.album.ifBlank { tags.album })
        candidates.getOrPut(song.id to song.albumId) { mutableListOf() }.add(song to file)
    }
    for (copies in candidates.values) {
        ensureActive()
        val selected = if (copies.size == 1) 0 else choose(copies.first().first.title,copies.map { (_,file) ->
            "${file.name} · ${file.size/1024} KB\n${file.uri.lastPathSegment}"
        })
        val (song,file) = copies.getOrNull(selected) ?: continue
        if (app.session === session && files.link(song,file)) count++
    }
    tr("$count vinculadas · ${audio.size-count} ignoradas","$count linked · ${audio.size-count} skipped")
}
