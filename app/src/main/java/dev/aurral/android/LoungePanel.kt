package dev.aurral.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.lazy.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

@Composable
internal fun LoungePanel() {
    val app = LocalContext.current.applicationContext as Aurral
    val host = app.lounge
    val room = host.room
    val clipboard = LocalClipboardManager.current
    var picker by remember { mutableStateOf(false) }
    if(picker) JamPicker { picker=false }
    val guest=host.guest
    if(guest.status.isNotBlank()) Text(guest.status)
    if(guest.active) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("Jam · "+guest.room?.text("hostName"),Modifier.weight(1f))
            TextButton({ guest.stop() }) { Text(tr("Sair","Leave")) }
        }
    } else if (room == null) {
        val enabled = !host.busy && !app.api.blocked && !guest.joining
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(host::start,Modifier.weight(1f),enabled = enabled) {
                Text(if (host.busy) tr("Conectando…","Connecting…") else tr("Iniciar Jam","Start Jam"))
            }
            OutlinedButton({ picker=true },Modifier.weight(1f),enabled = enabled) {
                Text(tr("Entrar em uma Jam","Join a Jam"))
            }
        }
    } else {
        Surface(shape = RoundedCornerShape(16.dp),color = Color.White.copy(alpha=.08f),contentColor = LocalContentColor.current) {
            Column(Modifier.padding(horizontal=12.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    val count = room.optJSONArray("participants")?.length() ?: 0
                    Text("● Jam · $count " + tr("ouvintes","listeners"),Modifier.weight(1f))
                    TextButton({ host.change(null) },enabled = !host.busy) { Text(tr("Encerrar","End")) }
                }
                val link = room.text("inviteUrl")
                val code = room.text("accessCode")
                if (link.isNotBlank()) Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton({ clipboard.setText(AnnotatedString(listOf(link,code).filter { it.isNotBlank() }.joinToString("\n"))) },
                        Modifier.weight(1f)) { Text(tr("Copiar convite","Copy invite")) }
                    if (code.isNotBlank()) TextButton({ clipboard.setText(AnnotatedString(code)) }) { Text(code) }
                } else Text(tr("Disponível no servidor local","Available on this server"),style=MaterialTheme.typography.bodySmall)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(tr("Permitir adicionar músicas","Allow listeners to add tracks"),Modifier.weight(1f))
                    Switch(room.optBoolean("guestQueueEnabled"),{ host.change(it) },enabled = !host.busy)
                }
            }
        }
    }
    if (host.error.isNotBlank()) Text(host.error,style=MaterialTheme.typography.bodySmall)
}

@Composable
internal fun JamPicker(close:()->Unit) {
    val app=LocalContext.current.applicationContext as Aurral
    val host=app.lounge
    val guest=host.guest
    var people by remember { mutableStateOf(emptyList<org.json.JSONObject>()) }
    var rooms by remember { mutableStateOf<List<org.json.JSONObject>?>(null) }
    var error by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(guest.active) { if (guest.active) close() }
    LaunchedEffect(reload) {
        val owner=app.session ?: return@LaunchedEffect
        error=""
        try {
            val result=host.call(owner,"GET")
            val current=result.optJSONObject("current")
            rooms=result.objects("lounges").filter {
                it.text("hostName")!=owner.username && it.text("id")!=current?.text("id")
            }
            people=runCatching {
                app.api.request(owner.url.resolve("api/people")!!,owner.token,routeIp=owner.routeIp)
                    .objects("people").filter { it.text("username").let { name -> name.isNotBlank() && name!=owner.username } }
            }.getOrDefault(emptyList())
        }
        catch(e:Exception) { error=message(e) }
    }
    Actions(close) {
        Text(tr("Amigos no servidor","Friends on this server"),Modifier.padding(18.dp),style=MaterialTheme.typography.titleLarge)
        if(guest.active || host.room!=null) {
            LoungePanel()
        } else {
            if(error.isNotEmpty()) Text(error)
            if(guest.status.isNotEmpty()) Text(guest.status)
            if(guest.joining || rooms==null && error.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(rooms?.isEmpty()==true) Text(tr("Nenhuma sala aberta","No open rooms"),Modifier.padding(18.dp))
            if(!guest.joining && !host.busy) {
                rooms?.forEach { room ->
                    val name=room.text("hostName")
                    val count=room.optInt("listenerCount")
                    val song=room.optJSONObject("currentTrack")?.text("title").orEmpty()
                    ListItem(headlineContent={ Text(tr("Jam de $name","$name’s Jam")) },
                        supportingContent={ Text(listOf(song,tr("$count na sala","$count in room")).filter { it.isNotBlank() }.joinToString(" · ")) },
                        trailingContent={ OutlinedButton({ host.join(room.text("id")) }) { Text(tr("Entrar","Join")) } })
                }
                people.forEach { person ->
                    val song=person.optJSONObject("nowPlaying") ?: person.optJSONObject("lastPlayed")
                    ListItem(headlineContent={ Text(person.text("username")+" · Local") },
                        supportingContent={ Text(listOfNotNull(song?.text("title"),song?.text("artist")).joinToString(" · ")) })
                }
                TextButton({ reload++ }) { Text(tr("Atualizar","Refresh")) }
            }
        }
    }
}

@Composable
internal fun JamQueue(guest:JamListener,modifier:Modifier) {
    LazyColumn(modifier) {
        items(guest.room?.objects("queue").orEmpty()) { row ->
            Column(Modifier.padding(10.dp)) { ItemTitle(row.text("title"),row.text("artist")) }
        }
    }
}
