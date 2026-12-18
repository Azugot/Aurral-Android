package dev.aurral.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.Player
import coil.compose.AsyncImage

@Composable
internal fun LocalJamPanel(app:Aurral, session:Session, player:Player?, dismiss:()->Unit) {
    val jam=remember(session) { LanSession(app,session) }
    val rooms by jam.discovery.rooms.collectAsState()
    val error by jam.discovery.error.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) jam.share(uri)
    }
    DisposableEffect(jam) {
        jam.discovery.browse()
        onDispose { jam.close() }
    }
    val back={ if(jam.active) confirm=true else dismiss() }
    Dialog(back,DialogProperties(usePlatformDefaultWidth=false)) {
        val view=LocalView.current
        DisposableEffect(view) {
            view.keepScreenOn=true
            onDispose { view.keepScreenOn=false }
        }
        Surface(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.safeDrawingPadding().padding(horizontal=20.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                item {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(tr("Jam local","Local Jam"),Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall)
                        TextButton(back) { Text(if(jam.active) tr("Sair","Leave") else tr("Fechar","Close")) }
                    }
                }
                if(error.isNotEmpty()) item { Text(error) }
                if(jam.status.isNotEmpty()) item { Text(jam.status) }
                if(jam.problem.isNotEmpty()) item { Text(jam.problem,color=MaterialTheme.colorScheme.error) }
                if(jam.connecting) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                else if(!jam.active && !jam.ended) {
                    item {
                        Text(tr("Conecte os aparelhos ao mesmo Wi-Fi ou hotspot. Qualquer pessoa com o app nessa rede pode entrar.",
                            "Connect to the same Wi-Fi or hotspot. Anyone with the app on this network can join."))
                        Button({ jam.start(null,player) },Modifier.fillMaxWidth()) { Text(tr("Criar sala","Create room")) }
                        Text(tr("Salas próximas","Nearby rooms"),style=MaterialTheme.typography.titleMedium)
                    }
                    if(rooms.isEmpty()) item { Text(tr("Procurando salas…","Searching for rooms…")) }
                    items(rooms) { room ->
                        OutlinedButton({ jam.start(room,player) },Modifier.fillMaxWidth()) {
                            Text(tr("Entrar · ","Join · ")+room.name)
                        }
                    }
                } else if(jam.active) {
                    item {
                        jam.cover?.let { AsyncImage(it,null,Modifier.fillMaxWidth().height(165.dp)) }
                        Text(jam.queue.firstOrNull()?.title ?: tr("Fila vazia","Empty queue"),style=MaterialTheme.typography.titleLarge)
                        val seconds=jam.position/1000
                        Text("%d:%02d".format(seconds/60,seconds%60))
                        if(jam.hosting) {
                            if(jam.duration>0) Slider(jam.position.toFloat().coerceIn(0f,jam.duration.toFloat()),
                                { jam.seek(it.toLong()) },valueRange=0f..jam.duration.toFloat())
                            Row {
                                Button(jam::toggle,enabled=jam.queue.isNotEmpty()) {
                                    Text(if(jam.playing) tr("Pausar","Pause") else tr("Tocar","Play"))
                                }
                                TextButton(jam::skip,enabled=jam.queue.isNotEmpty()) { Text(tr("Próxima","Next")) }
                            }
                            JamSwitch(tr("Tocar em todos os aparelhos","Play on all devices"),jam.everyone) { jam.everyone=it }
                            JamSwitch(tr("Convidados podem adicionar","Guests can add songs"),jam.additions) { jam.additions=it }
                        } else Text(if(jam.everyone) tr("Áudio sincronizado","Synced audio") else tr("Somente o anfitrião toca","Host audio only"))
                    }
                    if(jam.hosting || jam.additions) item {
                        Text(tr("A faixa escolhida e sua capa serão compartilhadas com a sala. Até 200 MB.",
                            "The selected song and its cover will be shared with this room. Up to 200 MB."),style=MaterialTheme.typography.bodySmall)
                        OutlinedButton({ picker.launch(arrayOf("audio/*")) },Modifier.fillMaxWidth(),enabled=!jam.sharing) {
                            Text(tr("Compartilhar arquivo de áudio","Share audio file"))
                        }
                        if(jam.sharing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    items(jam.queue.drop(1)) { Text(it.title) }
                    item { HorizontalDivider(); Text(tr("Participantes","Participants"),style=MaterialTheme.typography.titleMedium) }
                    itemsIndexed(jam.members.entries.toList()) { index,entry ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(entry.value.name,Modifier.weight(1f))
                            if(index==0) Text(tr("Anfitrião","Host"))
                            else if(jam.hosting) TextButton({ jam.remove(entry.key,true) }) { Text(tr("Expulsar","Remove")) }
                        }
                    }
                }
            }
        }
        if(confirm) AlertDialog(onDismissRequest={ confirm=false },
            title={ Text(if(jam.hosting) tr("Encerrar a Jam?","End Jam?") else tr("Sair da Jam?","Leave Jam?")) },
            confirmButton={ TextButton({ confirm=false; jam.leave() }) { Text(tr("Sim","Yes")) } },
            dismissButton={ TextButton({ confirm=false }) { Text(tr("Cancelar","Cancel")) } })
    }
}

@Composable
private fun JamSwitch(label:String,checked:Boolean,change:(Boolean)->Unit) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f))
        Switch(checked,change)
    }
}
