package dev.aurral.android

import android.os.SystemClock.elapsedRealtime
import androidx.compose.runtime.*
import androidx.media3.common.Player
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

internal fun jamPosition(position:Long,playing:Boolean,updated:Long,now:Long,duration:Long):Long {
    val drift=if(playing && updated>0) (now-updated).coerceAtLeast(0) else 0L
    return (position+drift).coerceIn(0,duration.takeIf { it>0 } ?: Long.MAX_VALUE)
}

internal class JamListener(private val app:Aurral,private val host:Lounge) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var task:Job?=null
    private var restore:(()->Unit)?=null
    var room by mutableStateOf<JSONObject?>(null)
        private set
    val active get()=room!=null
    var joining by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set

    fun stop() {
        task?.cancel()
        task=null
        restore?.invoke()
        restore=null
        room=null
        joining=false
    }

    fun join(id:String,player:Player) {
        val session=app.session ?: return
        if(host.room!=null || host.busy || joining || active || !id.matches(Regex("[A-Za-z0-9_-]+"))) return
        joining=true
        status=""
        task=scope.launch {
            var joined=false
            try {
                val first=host.call(session,"POST","/$id/join",JSONObject()).getJSONObject("lounge")
                ensureActive()
                joined=true
                val items=List(player.mediaItemCount) { player.getMediaItemAt(it) }
                val index=player.currentMediaItemIndex
                val pos=player.currentPosition
                val repeat=player.repeatMode
                val shuffle=player.shuffleModeEnabled
                restore={
                    player.pause()
                    player.clearMediaItems()
                    if(items.isNotEmpty()) {
                        player.setMediaItems(items,index,pos)
                        player.prepare()
                    }
                    player.repeatMode=repeat
                    player.shuffleModeEnabled=shuffle
                }
                room=first
                joining=false
                player.pause()
                player.clearMediaItems()
                player.shuffleModeEnabled=false
                player.repeatMode=Player.REPEAT_MODE_OFF
                var retries=0
                while(isActive && app.session===session && !app.api.blocked) {
                    try {
                        val start=elapsedRealtime()
                        val time=host.call(session,"GET","/time").getLong("serverTimeMs")
                        val offset=time-(start+elapsedRealtime())/2
                        val (events,socket)=host.listen(session)
                        try {
                            var snapshot=if(retries==0) first else host.call(session,"GET").optJSONObject("current") ?: break
                            status=""
                            while(isActive && !app.api.blocked && snapshot.text("id")==id) {
                                room=snapshot
                                sync(session,player,snapshot,offset)
                                val event=withTimeoutOrNull(2000) { events.receive() } ?: continue
                                when(event.text("type")) {
                                    "connected" -> socket.send("""{"type":"subscribe","channels":["lounge"]}""")
                                    "lounge_ended" -> if(event.text("loungeId")==id) break
                                    "lounge_state" -> snapshot=event.getJSONObject("lounge")
                                    "lounge_sync" -> snapshot=event.optJSONObject("current") ?: break
                                }
                            }
                            break
                        } finally { socket.cancel() }
                    } catch(e:CancellationException) { throw e }
                    catch(e:Exception) {
                        player.pause()
                        if(++retries>4) throw e
                        status=tr("Reconectando…","Reconnecting…")
                        delay(1000L*retries)
                    }
                }
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) { status=message(e) }
            finally {
                if(isActive) { task=null; stop() }
                if(joined && app.session===session) withContext(NonCancellable) {
                    runCatching { host.call(session,"POST","/$id/leave",JSONObject()) }
                }
            }
        }
    }

    private fun sync(s:Session,a:Player,snapshot:JSONObject,offset:Long) {
        val playback=snapshot.getJSONObject("playback")
        val t=playback.optJSONObject("currentTrack") ?: run { a.pause(); a.clearMediaItems(); return }
        val url=s.url.resolve("api/lounge/")!!.withId(snapshot.getString("id")).withId("stream").withId(t.getString("entryId"))
        val playing=playback.optBoolean("isPlaying")
        val duration=t.optLong("durationMs")
        val pos=jamPosition(playback.optLong("positionMs"),playing,playback.optLong("updatedAtMs"),elapsedRealtime()+offset,duration)
        if(a.currentMediaItem?.mediaId!=url.toString() || a.playerError!=null || (a.playbackState==Player.STATE_ENDED && pos<duration-650)) {
            val track=Track(t.optLong("libraryTrackId"),t.optLong("libraryAlbumId"),t.text("title"),
                t.text("artist"),t.text("album"),artwork=t.text("artworkUrl"),durationMs=duration)
            a.setMediaItem(track.media(s.url).buildUpon().setMediaId(url.toString()).setUri(url.toString()).build(),pos)
            a.prepare()
        } else if(a.playbackState==Player.STATE_READY && kotlin.math.abs(a.currentPosition-pos)>650) a.seekTo(pos)
        a.playWhenReady=playing
    }

    fun submit(tracks:List<Track>) {
        val current=room ?: return
        val session=app.session ?: return
        if(!current.optBoolean("guestQueueEnabled") || tracks.any { it.id<=0 || it.albumId<=0 }) {
            status=tr("Não é possível adicionar à Jam.","Cannot add to this Jam.")
            android.widget.Toast.makeText(app,status,android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        scope.launch {
            try {
                for(batch in tracks.chunked(10)) {
                    if(room?.text("id")!=current.text("id")) break
                    val rows=JSONArray()
                    batch.forEach { rows.put(JSONObject().put("albumId",it.albumId).put("trackId",it.id)) }
                    host.call(session,"POST","/${current.text("id")}/queue/batch",JSONObject().put("tracks",rows))
                }
                status=tr("Adicionada à Jam","Added to Jam")
            } catch(e:Exception) { status=message(e) }
            android.widget.Toast.makeText(app,status,android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
