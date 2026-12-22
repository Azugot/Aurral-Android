package dev.aurral.android

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock.elapsedRealtime
import androidx.compose.runtime.*
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.abs

internal data class LanSong(val key:String, val title:String, val owner:String, val art:Boolean, val duration:Long = 0) {
    fun json() = JSONObject().put("key",key).put("title",title).put("owner",owner).put("art",art).put("duration",duration)
}

internal data class Member(val name:String, val address:LanEndpoint, val seen:Long)

private fun command(op:String) = JSONObject().put("op",op)
private const val TIMEOUT = 30_000L

// The main dispatcher serializes room transitions with the player callbacks.
internal class LanSession(private val app:Aurral, private val account:Session) {
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val folder = File(app.cacheDir,"jam-"+UUID.randomUUID())
    private val audio = ExoPlayer.Builder(app).build().apply {
        setAudioAttributes(AudioAttributes.DEFAULT,true)
        setHandleAudioBecomingNoisy(true)
    }
    private lateinit var wire:LanWire
    val discovery = LanDiscovery(app)
    private var remote:LanEndpoint? = null
    private var lastContact = 0L
    private val banned = mutableSetOf<String>()
    private val shared = mutableMapOf<String,File>()
    private val published = mutableSetOf<String>()
    private val received = mutableListOf<File>()
    private var current = ""
    private var loading:Job? = null
    private var anchor = 0L
    private var remotePlaying = false
    var active by mutableStateOf(false)
    var connecting by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var everyone by mutableStateOf(true)
    var additions by mutableStateOf(true)
    var playing by mutableStateOf(false)
    var position by mutableLongStateOf(0)
    var duration by mutableLongStateOf(0)
    var cover by mutableStateOf<File?>(null)
    var status by mutableStateOf("")
    var problem by mutableStateOf("")
    var sharing by mutableStateOf(false)
    var queue by mutableStateOf(listOf<LanSong>())
    var members by mutableStateOf(mapOf<String,Member>())
    val hosting get() = remote == null
    private val name = account.username.take(40).ifBlank { android.os.Build.MODEL }
    private val hostId get() = remote?.id ?: wire.id

    var roomName by mutableStateOf(tr("Lounge de ","Lounge · ")+name)
    var volume by mutableFloatStateOf(1f)
        private set
    var buffering by mutableStateOf(false)
    var lyrics by mutableStateOf(emptyList<Verse>())
    private val texts=mutableMapOf<String,JSONArray>()
    private var previous:LanSong?=null
    val mine get()=wire.id
    fun setLevel(value:Float) { volume=value; audio.volume=value }
    fun back() {
        val last=previous
        if(position>3000 || last==null || queue.size>=32) seek(0)
        else { previous=null; queue=listOf(last)+queue; switchTrack() }
    }
    fun edit(from:Int,to:Int?) {
        if(!hosting || from !in 1 until queue.size) return
        queue=queue.toMutableList().apply {
            val item=removeAt(from)
            if(to!=null) add(to.coerceIn(1,size),item)
        }
    }
    suspend fun preview(room:LanRoom):JSONObject = probe.await().call(room.endpoint,command("preview"))
    private val probe=scope.async(Dispatchers.IO,start=CoroutineStart.LAZY) {
        LanWire { _,_,_-> JSONObject() to null }.also { if(!scope.isActive) it.close() }
    }
    suspend fun thumbnail(song:LanSong):ByteArray? {
        if(!song.art) return null
        if(song.owner==mine) return withContext(Dispatchers.IO) { smallCover(File(folder,song.key+".jpg")) }
        val peer=members[song.owner] ?: return null
        return wire.call(peer.address,command("thumb").put("key",song.key)).thumbnailBytes()
    }
    private var previewArt:String=""
    fun start(room:LanRoom?, original:Player?) {
        if (connecting || active) return
        connecting=true
        remote=room?.endpoint
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    check(folder.mkdirs())
                    wire=LanWire { id,ip,q -> withContext(Dispatchers.Main) { handle(id,ip,q) } }
                    if (!scope.isActive) wire.close()
                }
                if (hosting) {
                    members = mapOf(wire.id to Member(name,LanEndpoint("",wire.port,wire.id),elapsedRealtime()))
                } else {
                    val response=wire.call(requireNotNull(remote),command("join").put("name",name).put("port",wire.port))
                    check(response.optBoolean("ok"))
                }
                original?.pause()
                active=true
                if (hosting) discovery.advertise(roomName,wire.port,wire.id)
                connecting=false
                lastContact=elapsedRealtime()
                while (isActive && app.session === account) {
                    if (hosting) tick() else poll()
                    if (ended) break
                    delay(if(hosting) 250 else 850)
                }
            } catch (e:CancellationException) { throw e }
            catch (_:Exception) { status=tr("Falha ao abrir a sala.","Could not open room.") }
            finally { close() }
        }
    }

    private fun handle(id:String,ip:String,q:JSONObject):Pair<JSONObject,File?> {
        val denied=JSONObject().put("ok",false) to null
        if (!active || id in banned || ip in banned || account !== app.session) return denied
        val op=q.getString("op")
        if(hosting && op=="preview") return JSONObject().put("name",roomName)
            .put("count",members.size).put("everyone",everyone).put("thumb",previewArt)
            .put("title",queue.firstOrNull()?.title.orEmpty()) to null
        if (hosting && op=="join") {
            val port=q.getInt("port")
            if (port !in 1..65535 || members.size>=16) return denied
            members=members+(id to Member(q.getString("name").take(40),LanEndpoint(ip,port,id),elapsedRealtime()))
        }
        val member=members[id] ?: return denied
        val ok=JSONObject().put("ok",true)
        if (op == "catalog" || op == "select") {
            if (!publishing || pages.isEmpty() || (!hosting && elapsedRealtime()-lastContact > 3000)) return denied
            val library = localCatalog ?: return denied
            if (op == "catalog") {
                val page = q.optInt("page", -1)
                if (page !in pages.indices) return denied
                ok.put("version", library.version).put("count", pages.size)
                if (q.optString("known") != library.version) ok.put("rows", pages[page])
                return ok to null
            }
            if (sharing || requesting || (!additions && id != hostId)) return denied
            val tokens = q.optJSONArray("tokens") ?: return denied
            if (tokens.length() !in 1..(32 - queue.size)) return denied
            val selection = List(tokens.length()) { library.byToken[tokens.optString(it)]?.track ?: return denied }
            submit(selection.map { it to null }, id, if (id == hostId) q.optString("ticket") else null)
            return ok to null
        }
        if(op=="words" || op=="thumb") {
            val key=q.getString("key")
            if(queue.none { it.key==key && it.owner==mine } || (!hosting && elapsedRealtime()-lastContact>3000)) return denied
            if(op=="words") return ok.put("lines",texts[key]) to null
            return ok.put("thumb",thumbs[key]) to null
        }
        if (op=="file") {
            if (!hosting && elapsedRealtime()-lastContact>3000) return denied
            val key=q.getString("key")
            val art=q.optBoolean("art")
            if (!art && !everyone && id!=hostId) return denied
            if (queue.none { it.key==key && it.owner==wire.id }) return denied
            val file=shared[key] ?: return denied
            return ok to if(art) File(folder,"$key.jpg").takeIf { it.exists() } else file
        }
        if (!hosting) return denied
        when(op) {
            "join" -> Unit
            "sync" -> {
                members=members+(id to member.copy(seen=elapsedRealtime(),address=member.address.copy(ip=ip)))
                val peers=JSONArray()
                members.forEach { (key,m) -> peers.put(JSONObject().put("id",key).put("name",m.name)
                    .put("ip",m.address.ip).put("port",m.address.port)) }
                ok.put("room",roomName).put("previous",previous?.key.orEmpty()).put("peers",peers).put("songs",JSONArray(queue.map { it.json() }))
                    .put("position",audio.currentPosition).put("playing",audio.isPlaying)
                    .put("everyone",everyone).put("add",additions).put("duration",audio.duration)
            }
            "offer" -> {
                val key=q.getString("key")
                val invitation = invitations[q.optString("ticket")]
                val invited = invitation != null && invitation.owner == id && invitation.remaining > 0
                if ((!additions && !invited) || !validKey(key)) return denied
                if (invitation != null && invited) invitation.remaining--
                if (!enqueue(LanSong(key,q.getString("title").take(150),id,q.optBoolean("art"),q.optLong("duration")))) return denied
            }
            "leave" -> remove(id)
            else -> return denied
        }
        return ok to null
    }

    private fun validKey(key:String) = key.matches(Regex("[a-f0-9-]{36}"))
    private fun enqueue(song:LanSong):Boolean {
        if (queue.size>=32 || queue.any { it.key==song.key }) return false
        unavailable = unavailable.filterNot { it.sameRecording(song.title, song.duration) }
        queue=queue+song
        return true
    }

    var unavailable by mutableStateOf(listOf<LanSong>())
        private set

    fun remove(id:String,kick:Boolean=false) {
        if (id==hostId) return
        if (kick) {
            banned.add(id)
            members[id]?.let { banned.add(it.address.ip) }
        }
        if(previous?.owner==id) previous=null
        members=members-id
        unavailable = (unavailable + queue.filter { it.owner == id }).takeLast(32)
        queue=queue.filterNot { it.owner==id }
    }

    fun skip() {
        previous=queue.firstOrNull() ?: return
        queue=queue.drop(1)
        switchTrack()
    }

    fun toggle() { if (audio.playWhenReady) audio.pause() else audio.play() }
    fun seek(ms:Long) = audio.seekTo(ms)

    private fun tick() {
        members.filter { it.key!=wire.id && elapsedRealtime()-it.value.seen>TIMEOUT }.keys.forEach { remove(it) }
        switchTrack()
        if (audio.playbackState==Player.STATE_ENDED || audio.playerError!=null) {
            if(audio.playerError!=null) problem=tr("Erro ao tocar a faixa.","Playback error.")
            skip()
        }
        playing=audio.isPlaying
        position=audio.currentPosition
        duration=audio.duration.coerceAtLeast(0)
    }

    private suspend fun poll() {
        val start=elapsedRealtime()
        try {
            val data=wire.call(requireNotNull(remote),command("sync"))
            if(!data.optBoolean("ok")) {
                status=tr("Você saiu da sala.","You left the room.")
                ended=true
                return
            }
            roomName=data.optString("room",roomName).take(60)
            previousKey=data.optString("previous","")
            val peers=data.getJSONArray("peers")
            val songs=data.getJSONArray("songs")
            require(peers.length()<=16 && songs.length()<=32)
            members=(0 until peers.length()).associate {
                val p=peers.getJSONObject(it)
                val id=p.getString("id")
                id to Member(p.getString("name").take(40),if(id==hostId) requireNotNull(remote) else
                    LanEndpoint(p.getString("ip"),p.getInt("port"),id),start)
            }
            queue=List(songs.length()) {
                val s=songs.getJSONObject(it)
                LanSong(s.getString("key").also { key -> require(validKey(key)) },s.getString("title").take(150),
                    s.getString("owner"),s.optBoolean("art"),s.optLong("duration"))
            }
            lastContact=elapsedRealtime()
            status=""
            everyone=data.getBoolean("everyone")
            additions=data.getBoolean("add")
            remotePlaying=data.getBoolean("playing")
            playing=remotePlaying
            anchor=(start+lastContact)/2
            position=data.getLong("position")
            duration=data.getLong("duration").coerceAtLeast(0)
            switchTrack()
            align()
        } catch(e:CancellationException) { throw e }
        catch (_:Exception) {
            audio.pause()
            remotePlaying=false
            ended=elapsedRealtime()-lastContact>=TIMEOUT
            status=if(ended) tr("Sala encerrada.","Room closed.") else tr("Reconectando…","Reconnecting…")
        }
    }

    private fun align() {
        if (audio.mediaItemCount==0 || !everyone) return
        val target=jamPosition(position,remotePlaying,anchor,elapsedRealtime(),duration)
        if (abs(audio.currentPosition-target)>160) audio.seekTo(target)
        audio.playWhenReady=remotePlaying
    }

    private fun switchTrack() {
        val song=queue.firstOrNull()
        val audible=hosting || everyone
        val next=song?.let { it.key+audible }.orEmpty()
        if (!sharing) {
            val pending = queue.map { it.key }.toSet() + (previous?.key ?: previousKey)
            published.addAll(shared.keys.intersect(pending))
            for(key in shared.keys.toList()) if(key !in pending && (hosting || key in published)) {
                published.remove(key)
                texts.remove(key)
                thumbs.remove(key)
                shared.remove(key)?.delete()
                File(folder,"$key.jpg").delete()
            }
        }
        if (current==next) return
        current=next
        loading?.cancel()
        audio.stop()
        audio.clearMediaItems()
        cover=null
        lyrics=emptyList()
        previewArt=""
        buffering=song!=null && audible
        received.forEach { it.delete() }
        received.clear()
        if (song==null) return
        loading=scope.launch {
            launch {
                repeat(3) {
                    val data=runCatching {
                        if(song.owner==mine) texts[song.key] else wire.call(members.getValue(song.owner).address,
                            command("words").put("key",song.key)).optJSONArray("lines")
                    }.getOrNull()
                    if(data!=null) {
                        lyrics=List(minOf(data.length(),2000)) { i ->
                            val line=data.optJSONObject(i)
                            Verse(line?.optLong("time",-1)?.takeIf { it>=0 },line?.optString("value").orEmpty().take(500))
                        }
                        return@launch
                    }
                    delay(900)
                }
            }
            val local=shared[song.key]?.takeIf { song.owner==mine }
            suspend fun fetch(art:Boolean):File {
                if(local!=null) return if(art) File(folder,song.key+".jpg") else local
                val file=File.createTempFile("peer",if(art) ".jpg" else ".audio",folder)
                try {
                    wire.call(members.getValue(song.owner).address,command("file").put("key",song.key).put("art",art),file)
                    ensureActive()
                } catch (e:Exception) {
                    file.delete()
                    throw e
                }
                received.add(file)
                return file
            }
            if(song.art) launch art@{
                repeat(3) {
                    runCatching { fetch(true) }.onSuccess { cover=it
                        if(hosting) previewArt=withContext(Dispatchers.IO) { encodedThumb(it) }
                        return@art }
                    delay(700)
                }
            }
            ensureActive()
            if(!audible) return@launch
            repeat(4) {
                try {
                    val file=fetch(false)
                    ensureActive()
                    audio.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                    audio.prepare()
                    buffering=false
                    if(hosting) audio.play() else align()
                    return@launch
                } catch(e:CancellationException) { throw e }
                catch (_:Exception) { delay(1000) }
            }
            buffering=false
            problem=tr("Não foi possível receber a faixa.","Could not receive track.")
            current=""
            if(hosting) queue=queue.drop(1)
        }
    }

    private val thumbs=mutableMapOf<String,String>()
    private var previousKey=""
    fun share(uri:Uri) = submit(listOf(null to uri))
    var requesting by mutableStateOf(false)
        private set
    var publishing by mutableStateOf(false)
        private set
    var localCatalog by mutableStateOf<LoungeCatalog?>(null)
        private set
    private var pages = emptyList<JSONArray>()
    private var indexing: Job? = null
    private class Invitation(val owner: String, var remaining: Int)
    private val invitations = mutableMapOf<String, Invitation>()

    fun publish(enabled: Boolean) {
        publishing = enabled
        pages = emptyList()
        if (active) refreshCatalog()
    }

    fun refreshCatalog() {
        indexing?.cancel()
        indexing = scope.launch {
            try {
                val (library, encoded) = withContext(Dispatchers.IO) {
                    val catalog = LoungeCatalog.read(Offline(app.noBackupFilesDir, account, app), mine)
                    catalog to if (publishing) catalog.pages() else emptyList()
                }
                localCatalog = library
                pages = encoded
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                pages = emptyList()
                problem = tr("Falha ao ler a biblioteca.", "Could not read library.")
            }
        }
    }

    suspend fun catalog(peer: Member, previous: LoungeCatalog?): LoungeCatalog? =
        LoungeCatalog.fetch(peer.address.id, previous) { page ->
            wire.call(peer.address, command("catalog").put("page", page).put("known", previous?.version))
        }

    fun addSongs(songs: List<LoungeTrack>) {
        if (!active || requesting || sharing || songs.isEmpty() || (!hosting && !additions)) return
        val batches = songs.groupBy { it.owner }
        requesting = true
        problem = ""
        scope.launch {
            var failed = false
            for ((owner, batch) in batches) {
                if (owner == mine) continue
                val ticket = UUID.randomUUID().toString()
                if (hosting) invitations[ticket] = Invitation(owner, batch.size)
                try {
                    val reply = wire.call(members.getValue(owner).address, command("select")
                        .put("tokens", JSONArray(batch.map { it.token })).put("ticket", ticket))
                    check(reply.optBoolean("ok"))
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
                if (hosting) scope.launch { delay(60000); invitations.remove(ticket) }
            }
            requesting = false
            batches[mine]?.let { batch -> submit(batch.map { it.track to null }) }
            if (failed) problem = tr("Biblioteca ocupada ou indisponível. Tente novamente.",
                "Library busy or unavailable. Try again.")
        }
    }

    private fun submit(items:List<Pair<Track?,Uri?>>, requester: String = mine, ticket: String? = null) {
        if(sharing || !active) return
        sharing=true
        problem=""
        scope.launch {
            try {
                val offline=Offline(app.noBackupFilesDir,account,app)
                for((track,external) in items) {
                    ensureActive()
                    if (!active || (requester != mine && (!publishing || requester !in members)) ||
                        (!additions && requester != hostId)) break
                    val key=UUID.randomUUID().toString()
                    val file=File(folder,key)
                    val image=File(folder,"$key.jpg")
                    try {
                        val title=withContext(Dispatchers.IO) {
                            val uri=external ?: requireNotNull(offline.resolve(requireNotNull(track).stream(account.url).toString())).mediaUri()
                            requireNotNull(app.contentResolver.openInputStream(uri)).use { input ->
                                file.outputStream().use { output ->
                                    val bytes=ByteArray(65536)
                                    var size=0L
                                    while(true) {
                                        ensureActive()
                                        val n=input.read(bytes)
                                        if(n<0) break
                                        size+=n
                                        require(size<=200L*1024*1024)
                                        output.write(bytes,0,n)
                                    }
                                }
                            }
                            val reader=MediaMetadataRetriever()
                            try {
                                reader.setDataSource(file.path)
                                require(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)=="yes")
                                (reader.embeddedPicture ?: track?.let { app.api.assets?.offlineArt(it) })?.takeIf { it.size<=4194304 }?.let { image.writeBytes(it) }
                                if(track!=null) listOf(track.title,track.artist).filter { it.isNotBlank() }.joinToString(" · ").take(150)
                                else listOfNotNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                                    reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
                                    .joinToString(" · ").ifBlank { uri.lastPathSegment?.substringAfterLast('/') ?: "Audio" }.take(150)
                            } finally { reader.release() }
                        }
                        if(image.exists()) thumbs[key]=withContext(Dispatchers.IO) { encodedThumb(image) }
                        if(track!=null) withContext(Dispatchers.IO) { app.api.assets?.offlineLyrics(track) }
                            ?.takeIf { it.toString().length<100000 }?.let { texts[key]=it }
                        check(requester == mine || (publishing && requester in members))
                        check(additions || requester == hostId)
                        shared[key]=file
                        val song=LanSong(key,title,wire.id,image.exists(),track?.durationMs ?: 0)
                        if(hosting) check(enqueue(song))
                        else check(wire.call(requireNotNull(remote),song.json().put("op","offer").put("ticket",ticket)).optBoolean("ok"))
                    } catch (e:Exception) {
                        shared.remove(key)
                        texts.remove(key)
                        thumbs.remove(key)
                        file.delete()
                        image.delete()
                        if (e is CancellationException) throw e
                        problem=tr("Não foi possível adicionar. Confira o arquivo e a fila.","Could not add. Check the file and queue.")
                    }
                }
            } finally { sharing=false }
        }
    }

    fun leave() {
        if(active && !hosting) scope.launch {
            audio.pause()
            runCatching { wire.call(requireNotNull(remote),command("leave")) }
            close()
        } else close()
    }

    fun close() {
        if(!scope.isActive) return
        active=false
        ended=true
        connecting=false
        if(probe.isCompleted && !probe.isCancelled) CoroutineScope(Dispatchers.IO).launch { probe.await().close() }
        scope.cancel()
        discovery.close()
        audio.release()
        CoroutineScope(Dispatchers.IO).launch {
            if(::wire.isInitialized) wire.close()
            folder.deleteRecursively()
        }
    }
}

private fun smallCover(file:File):ByteArray? = runCatching {
    val options=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
    android.graphics.BitmapFactory.decodeFile(file.path,options)
    options.inJustDecodeBounds=false
    options.inSampleSize=(maxOf(options.outWidth,options.outHeight)/112).coerceAtLeast(1)
    val bitmap=android.graphics.BitmapFactory.decodeFile(file.path,options) ?: return null
    val bytes=java.io.ByteArrayOutputStream()
    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,75,bytes)
    bitmap.recycle()
    bytes.toByteArray()
}.getOrNull()

private fun encodedThumb(file:File) = smallCover(file)?.let {
    android.util.Base64.encodeToString(it,android.util.Base64.NO_WRAP)
}.orEmpty()

internal fun JSONObject.thumbnailBytes() = optString("thumb").takeIf { it.length in 1..100000 }
    ?.let { android.util.Base64.decode(it,android.util.Base64.DEFAULT) }
