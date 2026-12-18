package dev.aurral.android

import androidx.media3.common.Player
import java.io.File
import kotlinx.coroutines.*
import okhttp3.Request

// Media3 owns shuffle order. Walk at most eight windows, even for very large queues.
internal fun upcoming(current:Int,limit:Int,next:(Int)->Int):List<Int> = buildList {
    if(current<0) return@buildList
    var index=current
    repeat(limit.coerceIn(0,8)) {
        index=next(index)
        if(index<0 || index==current || index in this) return@buildList
        add(index)
    }
}

internal class LookAhead(private val app:Aurral) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val root=File(app.cacheDir,"look-ahead")
    private var monitor:Job?=null
    private data class Plan(val session:Session,val current:String,val urls:List<String>,val network:StreamNetwork,val rate:Int)
    private fun prefix(session:Session,uri:String)=digest(session.ownerKey+uri)+"-"
    fun lookup(session:Session,uri:String):File? {
        if(app.streaming.getInt("ahead",2)<=0) return null
        val key=prefix(session,uri)
        val exact=File(root,key+app.streamRate(app.streamNetwork()))
        if(exact.length()>0) return exact
        if(!app.api.blocked && app.api.assets?.offline!=true) return null
        return root.listFiles()?.firstOrNull { it.name.startsWith(key) && it.length()>0 }
    }

    private fun plan(player:Player):Plan? {
        val session=app.session ?: return null
        val limit=app.streaming.getInt("ahead",2)
        if(limit<=0 || !player.isPlaying || app.api.blocked || app.api.assets?.offline==true ||
            app.jumpy.active || player.repeatMode==Player.REPEAT_MODE_ONE || app.lounge.guest.active) return null
        val network=app.streamNetwork()
        if(network==StreamNetwork.MOBILE && !app.streaming.getBoolean("aheadMobile",false)) return null
        fun url(index:Int)=player.getMediaItemAt(index).song().stream(session.url).toString()
        val current=player.currentMediaItemIndex
        if(current !in 0 until player.mediaItemCount) return null
        val timeline=player.currentTimeline
        if(timeline.windowCount!=player.mediaItemCount) return null
        val indices=upcoming(current,limit) { index ->
            timeline.getNextWindowIndex(index,player.repeatMode,player.shuffleModeEnabled)
        }
        val urls=indices.mapNotNull { index ->
            val song=player.getMediaItemAt(index).song()
            if(song.key in app.downloaded.value || song.id>0 && song.id.toString() in app.downloaded.value) null
            else url(index)
        }
        return Plan(session,url(current),urls.distinct(),network,app.streamRate(network))
    }

    fun attach(player:Player?) {
        monitor?.cancel()
        if(player==null) return
        monitor=scope.launch {
            var last:Plan?=null
            var task:Job?=null
            while(isActive) {
                val next=plan(player)
                if(next!=last) {
                    task?.cancelAndJoin()
                    last=next
                    if(next!=null) task=launch(Dispatchers.IO) {
                        runCatching { fetch(next) }
                    }
                }
                delay(500)
            }
        }
    }

    private suspend fun fetch(p:Plan) {
        root.mkdirs()
        val keep=p.urls.map { prefix(p.session,it)+p.rate }.toSet()
        val playing=prefix(p.session,p.current)
        root.listFiles()?.filter { file -> file.name !in keep && !file.name.startsWith(playing) }?.forEach { it.delete() }
        val offline=Offline(app.noBackupFilesDir,p.session)
        for(uri in p.urls) {
            currentCoroutineContext().ensureActive()
            if(app.session!==p.session || app.streamNetwork()!=p.network || app.api.blocked) return
            val target=File(root,prefix(p.session,uri)+p.rate)
            if(target.length()>0 || app.indexedAudio(uri)!=null || offline.resolve(uri)!=null) continue
            val temp=File.createTempFile("incoming",".part",root)
            try {
                val url=p.session.url.resolve(uri)!!.forPlayback(p.rate)
                val call=app.api.streamCall(p.session,Request.Builder().url(url).build())
                coroutineScope {
                    val guard=launch(Dispatchers.Default,start=CoroutineStart.UNDISPATCHED) {
                        try { awaitCancellation() } finally { call.cancel() }
                    }
                    try {
                        call.execute().use { response ->
                            if(response.code!=200) return@use
                            val body=response.body ?: return@use
                            val input=body.byteStream()
                            val buffer=ByteArray(65536)
                            temp.outputStream().buffered().use { out ->
                                while(true) {
                                    ensureActive()
                                    val n=input.read(buffer)
                                    if(n<0) break
                                    if(root.usableSpace<64L*1024*1024) throw java.io.IOException("Low storage")
                                    out.write(buffer,0,n)
                                }
                            }
                            ensureActive()
                            if(temp.length()>0 && (body.contentLength()<0 || temp.length()==body.contentLength()))
                                temp.renameTo(target)
                        }
                    } finally { guard.cancel() }
                }
            } catch (_:java.io.IOException) {
                currentCoroutineContext().ensureActive()
            } finally { temp.delete() }
        }
    }
}
