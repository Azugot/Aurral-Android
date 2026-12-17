package dev.aurral.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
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
    if (room == null) {
        OutlinedButton(host::start,Modifier.fillMaxWidth(),enabled = !host.busy && !app.api.blocked) {
            Text(if (host.busy) tr("Conectando…","Connecting…") else tr("Iniciar Lounge","Start Lounge"))
        }
    } else {
        Surface(shape = RoundedCornerShape(16.dp),color = Color.White.copy(alpha=.08f),contentColor = LocalContentColor.current) {
            Column(Modifier.padding(horizontal=12.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    val count = room.optJSONArray("participants")?.length() ?: 0
                    Text("● Lounge · $count " + tr("ouvintes","listeners"),Modifier.weight(1f))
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
