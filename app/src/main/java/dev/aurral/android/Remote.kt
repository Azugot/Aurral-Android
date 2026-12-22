package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.util.UUID
import androidx.media3.common.Player
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.*
import org.json.JSONObject

internal fun AurralApi.connectPlayer(session: Session, writer: String, ready: (WebSocket) -> Unit) = callbackFlow<JSONObject> {
    val url = (routes?.active?.value ?: session.url).resolve("ws")!!.newBuilder().apply {
        session.token?.let { addQueryParameter("token", it) }
    }.build()
    val client = destination(session.url, session.routeIp).newBuilder().pingInterval(25, TimeUnit.SECONDS).build()
    val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send("""{"type":"subscribe","channels":["player-connect"]}""")
            webSocket.send(JSONObject().put("type","player_hello").put("version",1).put("writerId",writer)
                .put("name","Aurral Android").put("kind","mobile").put("canSetVolume",false)
                .put("outputLabel",JSONObject.NULL).toString())
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text.length > 2_000_000) { close(); return }
            val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
            if (msg.text("channel") == "player-connect" && !trySend(msg).isSuccess) close()
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close() }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { close() }
    })
    ready(ws)
    awaitClose { ws.cancel() }
}

internal fun remoteCommand(target: String, id: String, action: String, value: Double? = null): String {
    require(target.isNotBlank())
    val command = JSONObject().put("type", action)
    when (action) {
        "seek" -> command.put("position", requireNotNull(value).coerceAtLeast(0.0))
        "set_volume" -> command.put("volume", requireNotNull(value).coerceIn(0.0,1.0))
        "toggle_play_pause","previous","next","toggle_shuffle","toggle_repeat","toggle_mute" -> Unit
        else -> error(tr("Ação inválida", "Invalid action"))
    }
    return JSONObject().put("type","player_command").put("requestId",id).put("targetClientId",target)
        .put("command",command).toString()
}

@Composable
internal fun RemotePanel(session: Session, player: Player?, route: RemoteRoute, visible: Boolean, receive: Boolean, openLocal: () -> Unit, dismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as Aurral
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val writer = remember { UUID.randomUUID().toString() }
    var devices by remember { mutableStateOf<List<JSONObject>?>(null) }
    var target by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var state by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf("") }
    var cycle by remember { mutableIntStateOf(0) }
    var socket by remember { mutableStateOf<WebSocket?>(null) }
    var pending by remember { mutableStateOf("") }
    var minimized by remember { mutableStateOf(false) }
    var destination by remember { mutableStateOf("") }
    var transfer by remember { mutableStateOf("") }
    var actionSent by remember { mutableStateOf("") }
    var anchor by remember { mutableLongStateOf(0L) }
    val handoff = remember { Handoff() }
    var picker by remember { mutableStateOf(true) }
    var wasPlaying by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf<String?>(null) }
    var relay by remember { mutableStateOf("") }
    fun abortTransfer() {
        relay = ""
        switching = null
        handoff.cancel()
    }
    fun select(id: String) {
        abortTransfer()
        if (!route.selected && id.isNotEmpty()) wasPlaying = player?.playWhenReady == true
        route.cover = ""
        route.selected = id.isNotEmpty()
        if (route.selected) { app.radio?.cancelPending(); player?.pause() }
        picker = id.isEmpty()
        transfer = ""
        minimized = false
        pending = ""
        state = null
        error = ""
        target = id
        socket?.send(JSONObject().put("type","player_attach").put("targetClientId",id.ifBlank { JSONObject.NULL }).toString())
    }
    fun send(payload: JSONObject) {
        if (target.isBlank() || pending.isNotEmpty()) return
        val id = UUID.randomUUID().toString()
        val message = JSONObject().put("type","player_command").put("requestId",id)
            .put("targetClientId",target).put("command",payload).toString()
        if (message.toByteArray().size > 131072 || (payload.optJSONArray("tracks")?.length() ?: 0) > 1000) { abortTransfer(); error = tr("A fila é grande demais para transferir.", "Queue too large to transfer."); return }
        if (payload.text("type") == "transfer_in") player?.pause()
        pending = id
        actionSent = payload.text("type")
        error = ""
        if (socket?.send(message) != true) { abortTransfer(); pending = ""; error = tr("Sem conexão com o dispositivo.", "Device disconnected.") }
    }
    fun command(action: String, value: Double? = null) {
        if (target.isNotEmpty()) send(JSONObject(remoteCommand(target,"temp",action,value)).getJSONObject("command"))
    }
    SideEffect {
        route.openPicker = { minimized = false; picker = true }
        route.tooLarge = { error = tr("A fila é grande demais para transferir.", "Queue too large to transfer.") }
        route.submit = { payload ->
            if (pending.isEmpty()) send(payload) else error = tr("Aguarde o comando anterior.", "Wait for the previous command.")
        }
    }
    DisposableEffect(route,player) {
        val guard = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady && route.selected) player?.pause()
            }
        }
        route.selected = target.isNotEmpty()
        if (route.selected) player?.pause()
        player?.addListener(guard)
        onDispose { player?.removeListener(guard); route.submit = null; route.tooLarge = null; route.openPicker = null; route.selected = false }
    }
    val receiver = remember(player) { if (player != null) RemoteReceiver(session,player,app.radio) else null }
    val allowed by rememberUpdatedState(receive)
    LaunchedEffect(receiver,receive) {
        if (receive) app.radio?.enabled?.collect { receiver?.publish(false) }
    }
    DisposableEffect(receiver,receive,socket,devices != null) {
        if (receiver != null && receive && devices != null) {
            receiver.socket = socket
            player?.addListener(receiver)
            receiver.publish(true)
        }
        onDispose { if (receiver != null) { receiver.socket = null; player?.removeListener(receiver) } }
    }
    LaunchedEffect(visible) { if (!visible && target.isNotEmpty()) select("") }
    // WebSocket callbacks can resume on OkHttp threads. Serialize all state
    // and Media3 mutations on the player's application looper.
    val playbackDispatcher = remember(player) {
        android.os.Handler(player?.applicationLooper ?: android.os.Looper.getMainLooper()).asCoroutineDispatcher()
    }
    LaunchedEffect(cycle, lifecycle, player) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            abortTransfer()
            val reconnect = target
            devices = null
            pending = ""
            state = null
            error = ""
            withContext(playbackDispatcher) {
                app.api.connectPlayer(session,writer) { socket = it }.collect { msg ->
                    when (msg.text("type")) {
                        "player_roster" -> {
                            val initial = devices == null
                            devices = msg.objects("devices").filter { it.text("clientId") != msg.text("selfClientId") }
                            if (target.isNotBlank() && devices.orEmpty().none { it.text("clientId") == target }) {
                                select("")
                                error = tr("Dispositivo desconectado.", "Device disconnected.")
                            } else if (initial && reconnect.isNotBlank() && target == reconnect) {
                                socket?.send(JSONObject().put("type","player_attach").put("targetClientId",target).toString())
                            }
                        }
                        "player_state" -> if (msg.text("fromClientId") == target && target.isNotBlank()) {
                            val update = msg.optJSONObject("state") ?: return@collect
                            if (!update.optBoolean("queueIncluded") && update.optLong("revision") == state?.optLong("revision")) {
                                for (key in listOf("queue","playbackOrder","windowStart")) update.put(key,state?.opt(key))
                            }
                            anchor = android.os.SystemClock.elapsedRealtime()
                            if (state == null && update.optJSONObject("currentTrack") == null) picker = true
                            if (minimized && update.optJSONObject("currentTrack") != null) picker = false
                            route.cover = update.optJSONObject("currentTrack")?.let {
                                if (it.optLong("libraryAlbumId")>0) albumImage(it.optLong("libraryAlbumId")) else it.text("artwork").ifBlank { it.text("artworkUrl") }
                            }.orEmpty()
                            state = update
                        }
                        "player_detached" -> if (msg.text("targetClientId") == target) {
                            select("")
                            error = tr("O dispositivo deixou de responder.", "Device stopped responding.")
                        }
                        "player_command_result" -> if (msg.text("requestId") == pending && pending.isNotEmpty() &&
                            msg.text("fromClientId").let { it.isBlank() || it == target }) {
                            pending = ""
                            if (msg.optBoolean("ok") && !msg.optBoolean("autoplayBlocked")) {
                                when (actionSent) {
                                    "transfer_in" -> { player?.pause(); picker = false }
                                    "export_snapshot" -> try {
                                        switching = null
                                        val snapshot = msg.getJSONObject("snapshot")
                                        if (!snapshot.has("autoplay")) snapshot.put("autoplay",state?.optBoolean("isPlaying") == true)
                                        handoff.stage(snapshot,session)
                                        send(JSONObject().put("type","pause"))
                                    } catch (_: Exception) { abortTransfer(); error = tr("Fila incompatível. Verifique a reprodução no outro aparelho.", "Incompatible queue. Check playback on the other device.") }
                                    "pause" -> {
                                        val next = switching
                                        switching = null
                                        if (relay.isNotEmpty()) {
                                            val to = relay
                                            if (devices.orEmpty().none { it.text("clientId") == to }) {
                                                abortTransfer()
                                                error = tr("Destino desconectado.","Destination disconnected.")
                                            } else {
                                                val snapshot = handoff.take()
                                                select(to)
                                                send(JSONObject().put("type","transfer_in").put("snapshot",snapshot))
                                            }
                                        } else if (next != null) {
                                            select(next)
                                            if (next.isEmpty()) dismiss()
                                        } else try {
                                            route.selected = false
                                            handoff.commit(requireNotNull(player),session)
                                            select("")
                                            dismiss()
                                        } catch (_: Exception) {
                                            route.selected = true
                                            error = tr("Não foi possível importar a fila.", "Could not import the queue.")
                                        }
                                    }
                                }
                            } else {
                                abortTransfer()
                                error = if (msg.optBoolean("autoplayBlocked"))
                                tr("Inicie a primeira música no outro dispositivo.", "Start a song on the other device first.") else tr("O dispositivo recusou o comando.", "Device rejected the command.")
                            }
                        }
                        "player_state_request" -> if (allowed) receiver?.publish(true)
                        "player_command" -> if (receiver != null && allowed && (!route.selected ||
                            (pending.isEmpty() && msg.text("fromClientId") == target && msg.optJSONObject("command")?.text("type") == "transfer_in" &&
                                runCatching { Handoff().stage(msg.getJSONObject("command").getJSONObject("snapshot"),session) }.isSuccess))) {
                            if (route.selected) { select(""); dismiss() }
                            receiver.socket = socket
                            receiver.respond(msg)
                        } else socket?.send(JSONObject().put("type","player_command_result")
                            .put("requestId",msg.text("requestId")).put("toClientId",msg.text("fromClientId"))
                            .put("ok",false).put("error","Controller only").toString())
                    }
                }
            }
            receiver?.socket = null
            socket = null
            abortTransfer()
            state = null
            pending = ""
            minimized = false
            devices = null
            error = tr("Conexão encerrada. Confira o WebSocket do servidor.", "Connection closed. Check the server WebSocket.")
        }
    }
    LaunchedEffect(pending, target, cycle, devices == null, state == null) {
        delay(8000)
        if (pending.isNotEmpty() || devices == null || (target.isNotEmpty() && state == null)) {
            pending = ""
            abortTransfer()
            if (error.isEmpty()) error = tr("Sem resposta. Confira o outro dispositivo.", "No response. Check the other device.")
        }
    }
    fun switchTo(id: String) {
        if (pending.isNotEmpty()) return
        if (target.isNotBlank() && target != id) {
            switching = id
            send(JSONObject().put("type","pause"))
        } else if (id.isEmpty()) dismiss() else select(id)
    }
    if (!visible) return
    val selected = devices.orEmpty().firstOrNull { it.text("clientId") == target }
    val active = state
    val now = active?.optJSONObject("currentTrack")
    if (minimized && selected != null && now == null && error.isBlank()) {
        TextButton({ minimized = false; picker = true },Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.ic_devices),null)
            Text(tr("Controlando ", "Controlling ") + selected.text("name") + tr(" · Escolha uma faixa", " · Choose a track"))
        }
        return
    }
    if (minimized && selected != null && now != null && error.isBlank()) {
        Row(Modifier.fillMaxWidth().skipSwipe({ command("previous") }, { command("next") }).playerSwipe(up={minimized=false}).clickable { minimized = false }.padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val track = remember(now) { runCatching { now.remoteTrack() }.getOrNull() }
            PlayingArt(track?.cover.orEmpty().ifBlank { now.text("artwork") }, Modifier.size(46.dp),now.text("artwork"))
            IconButton({ minimized = false; picker = true }) { Icon(painterResource(R.drawable.ic_devices),tr("Dispositivos", "Devices"),tint = androidx.compose.ui.graphics.Color(0xFF83C85E)) }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                MiniTitle(now.text("title"),selected.text("name") + " · " + now.text("artist"))
            }
            remember(now) { runCatching { now.remoteTrack() }.getOrNull() }?.let { DownloadMark(it) }
            if (streamSwitch("miniPrevious")) IconButton({ command("previous") },enabled=pending.isEmpty()) {
                Icon(painterResource(R.drawable.ic_previous),tr("Anterior no dispositivo","Previous on device"))
            }
            IconButton({ command("toggle_play_pause") },enabled = pending.isEmpty()) {
                PlaybackIcon(active.optBoolean("isPlaying"),Modifier.size(24.dp),true,active.optBoolean("isBuffering") || active.optBoolean("isStarting"))
            }
            if (streamSwitch("miniNext")) IconButton({ command("next") },enabled = pending.isEmpty()) { Icon(painterResource(R.drawable.ic_next),tr("Próxima no dispositivo", "Next on device")) }
        }
        return
    }
    if (now != null && selected != null) {
        RemotePlaying(active,selected.text("name"),anchor,pending.isEmpty(),{ minimized = true },{ picker = true },::send)
        if (!picker && error.isBlank()) return
    }
    fun collapse() {
        if (error.isNotBlank()) { error = ""; if (target.isEmpty()) dismiss() else picker = true }
        else if (now != null) picker = false
        else if (target.isEmpty()) dismiss() else minimized = true
    }
    if (transfer.isNotEmpty()) {
        AlertDialog(onDismissRequest = { transfer = "" },
            title = { Text(tr("Mover reprodução?", "Move playback?")) },
            text = { Text(if (transfer != "in") tr("Substituir a fila no dispositivo selecionado e continuar lá.", "Replace the selected device’s queue and continue there.")
                else tr("Substituir a fila deste celular e continuar aqui.", "Replace this phone’s queue and continue here.")) },
            confirmButton = { Button({
                if (transfer == "out") {
                    try {
                        require(devices.orEmpty().any { it.text("clientId") == destination })
                        val snapshot = requireNotNull(player).exportQueue(session)
                        if (target != destination) select(destination)
                        send(JSONObject().put("type","transfer_in").put("snapshot",snapshot.put("autoplay",wasPlaying)))
                    } catch (_: Exception) { error = tr("Confira o dispositivo e o conteúdo da fila.", "Check the device and queue contents.") }
                } else {
                    relay = if (transfer == "relay") destination else ""
                    send(JSONObject().put("type","export_snapshot"))
                }
                transfer = ""
            }) { Text(tr("Mover", "Move")) } }, dismissButton = { TextButton({ transfer = "" }) { Text(tr("Cancelar", "Cancel")) } })
        return
    }
    var localItem by remember(player) { mutableStateOf(player?.currentMediaItem) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) {
                localItem = item
            }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    val jamActive = app.lounge.room != null || app.lounge.busy || app.lounge.guest.active || app.lounge.guest.joining
    val dark = MaterialTheme.colorScheme.isDark
    SlidingPanel { panel, exit ->
    val hide = { exit(::collapse) }
    Dialog(hide,DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize(),horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.fillMaxWidth().weight(1f).clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,onClickLabel = tr("Fechar dispositivos", "Close devices"),onClick = hide))
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                Column(panel.playerSwipe(down=hide).widthIn(max = 640.dp).fillMaxWidth().statusBarsPadding()
                    .background(if (dark) Color(0xFF1B1C26) else MaterialTheme.colorScheme.surface,
                        RoundedCornerShape(topStart = 18.dp,topEnd = 18.dp))
                    .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(8.dp)) {
                    if (pending.isNotEmpty() || (devices == null && error.isBlank())) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val localSong = localItem?.song()
                    val detail = localSong?.let { listOf(it.title,it.artist).filter(String::isNotBlank).joinToString(" · ") }
                    DeviceOption(tr("Este dispositivo", "This device"),detail.orEmpty().ifBlank {
                        tr("Sem reprodução", "No playback")
                    },target.isEmpty(),pending.isEmpty()) {
                        if (target.isEmpty()) exit(dismiss) else switchTo("")
                    }
                    if (error.isNotBlank()) {
                        Text(error,Modifier.padding(horizontal = 12.dp),color = MaterialTheme.colorScheme.error)
                        TextButton({ cycle++ }) { Text(tr("Reconectar", "Reconnect")) }
                        if (target.isNotEmpty()) TextButton({ select(""); dismiss() }) { Text(tr("Desconectar sem iniciar áudio local", "Disconnect without starting local playback")) }
                    }
                    if (devices?.isEmpty() == true) Text(tr("Abra o Aurral em outro dispositivo com a mesma conta.", "Open Aurral on another device with the same account."),Modifier.padding(12.dp))
                    devices.orEmpty().forEach { d ->
                        val id = d.text("clientId")
                        val name = d.text("name")
                        val title = d.text("trackTitle")
                        val status = if (title.isBlank()) tr("Sem reprodução", "No playback") else
                            (if (d.optBoolean("isPlaying")) tr("Tocando", "Playing") else tr("Pausado", "Paused")) + " · " + title
                        DeviceOption(name,status,target == id,pending.isEmpty() && !jamActive) {
                            if (target == id) hide() else switchTo(id)
                        }
                        if (now != null && target.isNotEmpty() && target != id) {
                            DeviceOption(tr("Mover reprodução para $name","Move playback to $name"),
                                tr("Transferir a fila remota","Transfer remote queue"),false,pending.isEmpty(),true) {
                                destination = id
                                transfer = "relay"
                            }
                        }
                        if (!jamActive && player != null && player.mediaItemCount > 0 && (target.isEmpty() || target == id)) {
                            DeviceOption(tr("Mover reprodução para $name", "Move playback to $name"),tr("Substituir fila e mover", "Replace queue and move"),false,pending.isEmpty(),true) {
                                destination = id
                                transfer = "out"
                            }
                        }
                    }
                    if (target.isNotEmpty() && state == null && error.isBlank()) Text(tr("Conectando ao player…", "Connecting to player…"),Modifier.padding(12.dp))
                    if (now != null && player != null) DeviceOption(tr("Trazer reprodução para cá", "Bring playback here"),tr("Substituir a fila deste celular", "Replace this phone’s queue"),
                        false,pending.isEmpty(),true) { transfer = "in" }
                    if (target.isNotEmpty() && now == null && state != null)
                        TextButton(hide) { Text(tr("Escolher uma faixa", "Choose a track")) }
                    if (target.isEmpty() && player != null) {
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        LoungePanel()
                        OutlinedButton(openLocal, Modifier.fillMaxWidth(), enabled = !jamActive) {
                            Text(tr("Lounge local · Wi-Fi", "Local Lounge · Wi-Fi"))
                        }
                    } else if (target.isNotEmpty()) {
                        Text(tr("Volte a este dispositivo para iniciar ou entrar em uma Jam.",
                            "Switch back to this device to start or join a Jam."),Modifier.padding(12.dp))
                    }
                }
            }
        }
    }
}
}

@Composable
private fun DeviceOption(title: String, detail: String, active: Boolean, enabled: Boolean, move: Boolean = false, click: () -> Unit) {
    val green = if (MaterialTheme.colorScheme.isDark) Color(0xFF9ED687) else Color(0xFF287233)
    Row(Modifier.fillMaxWidth().background(if (active) MaterialTheme.colorScheme.onSurface.copy(alpha = .13f) else Color.Transparent,
        RoundedCornerShape(8.dp)).clickable(enabled = enabled,onClick = click).padding(horizontal = 12.dp,vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (move) Icon(Icons.Default.PlayArrow,null,Modifier.size(21.dp))
        else Icon(painterResource(R.drawable.ic_devices),null,Modifier.size(21.dp),
            tint = if (active) green else LocalContentColor.current)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(title,style = MaterialTheme.typography.bodyLarge,maxLines = 2,overflow = TextOverflow.Ellipsis)
            Text(detail,style = MaterialTheme.typography.bodySmall,color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,overflow = TextOverflow.Ellipsis)
        }
        if (active) Icon(Icons.Default.Check,tr("Selecionado", "Selected"),Modifier.size(19.dp),tint = green)
    }
}
