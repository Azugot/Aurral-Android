package dev.aurral.android

import androidx.media3.common.Player
import okhttp3.WebSocket
import org.json.JSONObject

internal class RemoteReceiver(private val session: Session, private val player: Player, private val radio: RadioEngine? = null) : Player.Listener {
    var socket: WebSocket? = null
    private var revision = 0L
    private var queue: JSONObject? = null
    private var audibleVolume = 1f

    override fun onEvents(player: Player, events: Player.Events) {
        val changed = events.containsAny(Player.EVENT_TIMELINE_CHANGED,Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)
        if (changed) {
            revision++
            queue = null
        }
        if (events.containsAny(Player.EVENT_TIMELINE_CHANGED,Player.EVENT_IS_PLAYING_CHANGED,
            Player.EVENT_PLAYBACK_STATE_CHANGED,Player.EVENT_POSITION_DISCONTINUITY,
            Player.EVENT_VOLUME_CHANGED,Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,Player.EVENT_REPEAT_MODE_CHANGED)) {
            publish(changed)
        }
    }
    fun publish(full: Boolean) {
        val ws = socket ?: return
        if (queue == null && player.mediaItemCount in 1..1000) queue = runCatching { player.exportQueue(session) }.getOrNull()
        val index = player.currentMediaItemIndex
        val row = queue?.optJSONArray("queue")?.optJSONObject(index)
        val order = queue?.optJSONArray("playbackOrder")
        val positionIndex = if (order == null) index else (0 until order.length()).firstOrNull { order.optInt(it) == index } ?: -1
        val state = JSONObject().put("revision",revision).put("queueIncluded",full && queue != null)
            .put("currentIndex",if (row == null) -1 else positionIndex).put("currentTrack",row ?: JSONObject.NULL)
            .put("isPlaying",player.isPlaying).put("isStarting",player.playWhenReady && !player.isPlaying)
            .put("isLoading",player.isLoading).put("position",player.currentPosition.coerceAtLeast(0)/1000.0)
            .put("duration",player.duration.coerceAtLeast(0)/1000.0).put("volume",player.volume.toDouble())
            .put("autoplayEnabled",radio?.enabled?.value ?: false)
            .put("muted",player.volume == 0f).put("canSetVolume",true).put("isShuffleEnabled",player.shuffleModeEnabled)
            .put("repeatMode",listOf("off","one","all")[player.repeatMode]).put("outputLabel",JSONObject.NULL)
            .put("playbackError",JSONObject.NULL).put("updatedAt",System.currentTimeMillis())
        if (full && queue == null) state.put("queueIncluded",true).put("queue",org.json.JSONArray()).put("playbackOrder",org.json.JSONArray())
        if (full) queue?.let { state.put("queue",it.get("queue")).put("playbackOrder",it.get("playbackOrder")) }
        val envelope = JSONObject().put("type","player_state").put("state",state)
        if (full && envelope.toString().toByteArray().size > 131072) {
            state.remove("queue")
            state.remove("playbackOrder")
            state.put("queueIncluded",false)
        }
        ws.send(envelope.toString())
    }

    fun respond(msg: JSONObject) {
        val reply = JSONObject().put("type","player_command_result").put("requestId",msg.text("requestId"))
            .put("toClientId",msg.text("fromClientId"))
        val incoming = msg.optJSONObject("command")
        if (incoming?.text("type") == "start_radio" && radio != null) {
            val ws = socket
            radio.start(seed = incoming.optJSONObject("seed")) { ok ->
                ws?.send(reply.put("ok",ok).toString())
                publish(true)
            }
            return
        }
        val ok = runCatching {
            val cmd = msg.getJSONObject("command")
            require(cmd.optLong("revision",revision) == revision)
            with(player) {
                when (cmd.text("type")) {
                    "play","toggle_play_pause" -> if (playWhenReady && cmd.text("type") != "play" && playbackState != Player.STATE_ENDED) pause() else {
                        require(mediaItemCount > 0)
                        if (playbackState == Player.STATE_IDLE) prepare()
                        if (playbackState == Player.STATE_ENDED) seekToDefaultPosition()
                        play()
                    }
                    "set_autoplay" -> requireNotNull(radio).toggle(cmd.getBoolean("enabled"))
                    "pause" -> { radio?.cancelPending(); pause() }
                    "next" -> seekToNextMediaItem()
                    "previous" -> seekToPrevious()
                    "seek" -> seekTo((cmd.getDouble("position")*1000).toLong().coerceAtLeast(0))
                    "toggle_repeat" -> repeatMode = nextRepeat(repeatMode)
                    "toggle_shuffle","set_shuffle" -> shuffleModeEnabled = cmd.optBoolean("enabled",!shuffleModeEnabled)
                    "set_volume" -> volume = cmd.getDouble("volume").toFloat().coerceIn(0f,1f)
                    "toggle_mute","set_muted" -> {
                        if (volume > 0) audibleVolume = volume
                        volume = if (cmd.optBoolean("muted",volume != 0f)) 0f else audibleVolume
                    }
                    "skip_to" -> {
                        val i = cmd.getInt("playbackIndex")
                        require(i in 0 until mediaItemCount)
                        seekToDefaultPosition(playbackIndices()[i])
                        if (playbackState == Player.STATE_IDLE) prepare()
                        play()
                    }
                    "remove_entry" -> {
                        val i = queue?.objects("queue")?.indexOfFirst { it.text("entryId") == cmd.text("entryId") } ?: -1
                        require(i in 0 until mediaItemCount)
                        removeMediaItem(i)
                    }
                    "clear_queue" -> { pause(); clearMediaItems() }
                    "clear_upcoming" -> {
                        val order = playbackIndices()
                        val remaining = order.drop(order.indexOf(currentMediaItemIndex)+1)
                        if (!shuffleModeEnabled && remaining.isNotEmpty()) removeMediaItems(remaining.first(),mediaItemCount)
                        else remaining.sortedDescending().forEach { removeMediaItem(it) }
                    }
                    "reorder_upcoming" -> {
                        val indices = playbackIndices()
                        val start = indices.indexOf(currentMediaItemIndex)+1
                        val rows = requireNotNull(queue).objects("queue")
                        val ids = indices.drop(start).map { rows[it].text("entryId") }
                        val order = cmd.getJSONArray("entryIds")
                        val wanted = List(order.length()) { order.getString(it) }
                        require(ids.sorted() == wanted.sorted())
                        val desired = indices.take(start) + wanted.map { indices[start + ids.indexOf(it)] }
                        applyPlaybackOrder(desired)
                    }
                    "play_queue","add_to_queue","queue_next" -> {
                        val rows = cmd.objects("tracks")
                        require(rows.isNotEmpty())
                        val items = rows.map { it.remoteTrack().media(session.url) }
                        when (cmd.text("type")) {
                            "play_queue" -> {
                                val start = rows.indexOfFirst { it.text("id") == cmd.text("startTrackId") }.coerceAtLeast(0)
                                setMediaItems(items,start,0L)
                                shuffleModeEnabled = cmd.optBoolean("shuffle")
                                prepare()
                                play()
                            }
                            "queue_next" -> addMediaItems((currentMediaItemIndex+1).coerceAtMost(mediaItemCount),items)
                            else -> addMediaItems(manualQueueEnd(),items)
                        }
                    }
                    "transfer_in" -> importQueue(session,cmd.getJSONObject("snapshot"))
                    "export_snapshot" -> {
                        val data = exportQueue(session).put("autoplay",playWhenReady && playbackState != Player.STATE_ENDED)
                        require(data.toString().toByteArray().size < 130000)
                        // Aurral imports immediately after export_snapshot returns.
                        radio?.cancelPending()
                        pause()
                        reply.put("snapshot",data)
                    }
                    else -> error("Unsupported command")
                }
            }
        }.isSuccess
        if (!ok) reply.put("error",tr("Comando indisponível", "Command unavailable"))
        socket?.send(reply.put("ok",ok).toString())
        publish(false)
    }
}

internal fun Player.applyPlaybackOrder(desired: List<Int>) {
    require(desired.sorted() == (0 until mediaItemCount).toList())
    val actual = desired.indices.toMutableList()
    shuffleModeEnabled = false
    desired.forEachIndexed { i,id ->
        val old = actual.indexOf(id)
        if (old != i) {
            moveMediaItem(old,i)
            actual.add(i,actual.removeAt(old))
        }
    }
}
