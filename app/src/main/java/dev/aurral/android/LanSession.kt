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

internal data class LanSong(val key:String, val title:String, val owner:String, val art:Boolean) {
    fun json() = JSONObject().put("key",key).put("title",title).put("owner",owner).put("art",art)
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
                    discovery.advertise(name,wire.port,wire.id)
                } else {
                    val response=wire.call(requireNotNull(remote),command("join").put("name",name).put("port",wire.port))
                    check(response.optBoolean("ok"))
                }
                original?.pause()
                active=true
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
        if (hosting && op=="join") {
            val port=q.getInt("port")
            if (port !in 1..65535 || members.size>=16) return denied
            members=members+(id to Member(q.getString("name").take(40),LanEndpoint(ip,port,id),elapsedRealtime()))
        }
        val member=members[id] ?: return denied
        val ok=JSONObject().put("ok",true)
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
                ok.put("peers",peers).put("songs",JSONArray(queue.map { it.json() }))
                    .put("position",audio.currentPosition).put("playing",audio.isPlaying)
                    .put("everyone",everyone).put("add",additions).put("duration",audio.duration)
            }
            "offer" -> {
                val key=q.getString("key")
                if (!additions || !validKey(key)) return denied
                if (!enqueue(LanSong(key,q.getString("title").take(150),id,q.optBoolean("art")))) return denied
            }
            "leave" -> remove(id)
            else -> return denied
        }
        return ok to null
    }

    private fun validKey(key:String) = key.matches(Regex("[a-f0-9-]{36}"))
    private fun enqueue(song:LanSong):Boolean {
        if (queue.size>=32 || queue.any { it.key==song.key }) return false
        queue=queue+song
        return true
    }

    fun remove(id:String,kick:Boolean=false) {
        if (id==hostId) return
        if (kick) {
            banned.add(id)
            members[id]?.let { banned.add(it.address.ip) }
        }
        members=members-id
        queue=queue.filterNot { it.owner==id }
    }

    fun skip() {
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
                    s.getString("owner"),s.optBoolean("art"))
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
            val pending = queue.map { it.key }.toSet()
            published.addAll(shared.keys.intersect(pending))
            for(key in shared.keys.toList()) if(key !in pending && (hosting || key in published)) {
                published.remove(key)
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
        received.forEach { it.delete() }
        received.clear()
        if (song==null) return
        loading=scope.launch {
            val local=shared[song.key]
            suspend fun fetch(art:Boolean):File {
                if(local!=null) return if(art) File(folder,song.key+".jpg") else local
                val file=File.createTempFile("peer",if(art) ".jpg" else ".audio",folder)
                wire.call(members.getValue(song.owner).address,command("file").put("key",song.key).put("art",art),file)
                ensureActive()
                received.add(file)
                return file
            }
            if(song.art) launch art@{
                repeat(3) {
                    runCatching { fetch(true) }.onSuccess { cover=it; return@art }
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
                    if(hosting) audio.play() else align()
                    return@launch
                } catch(e:CancellationException) { throw e }
                catch (_:Exception) { delay(1000) }
            }
            problem=tr("Não foi possível receber a faixa.","Could not receive track.")
            current=""
            if(hosting) queue=queue.drop(1)
        }
    }

    fun share(uri:Uri) {
        if(sharing || !active) return
        sharing=true
        problem=""
        scope.launch {
            val key=UUID.randomUUID().toString()
            val file=File(folder,key)
            val image=File(folder,"$key.jpg")
            try {
                val title=withContext(Dispatchers.IO) {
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
                        reader.embeddedPicture?.takeIf { it.size<=4194304 }?.let { image.writeBytes(it) }
                        listOfNotNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
                            .joinToString(" · ").ifBlank { uri.lastPathSegment?.substringAfterLast('/') ?: "Audio" }.take(150)
                    } finally { reader.release() }
                }
                shared[key]=file
                val song=LanSong(key,title,wire.id,image.exists())
                if(hosting) check(enqueue(song))
                else check(wire.call(requireNotNull(remote),song.json().put("op","offer")).optBoolean("ok"))
            } catch (e:CancellationException) { throw e }
            catch (_:Exception) {
                shared.remove(key)
                file.delete()
                image.delete()
                problem=tr("Não foi possível adicionar. Confira o arquivo e a fila.","Could not add. Check the file and queue.")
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
        scope.cancel()
        discovery.close()
        audio.release()
        CoroutineScope(Dispatchers.IO).launch {
            if(::wire.isInitialized) wire.close()
            folder.deleteRecursively()
        }
    }
}
