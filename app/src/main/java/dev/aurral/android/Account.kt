package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal var english by mutableStateOf(false)
internal fun tr(pt: String, en: String) = if (english) en else pt

@Composable
internal fun LanguagePicker() {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }) {
            Text(if (english) "English" else "Português")
            Icon(Icons.Default.ArrowDropDown, tr("Idioma", "Language"))
        }
        DropdownMenu(open, { open = false }) {
            listOf("Português", "English").forEachIndexed { index, name ->
                DropdownMenuItem(text = { Text(name) }, trailingIcon = {
                    if (english == (index == 1)) Icon(Icons.Default.Check, tr("Selecionado", "Selected"))
                }, onClick = {
                    english = index == 1
                    context.getSharedPreferences("appearance", 0).edit().putBoolean("english", english).apply()
                    open = false
                })
            }
        }
    }
}

@Composable
internal fun Account(session: Session, disconnected: Boolean, receive: Boolean, control: (Boolean) -> Unit,
    profile: () -> Unit, compact: Boolean, rate: Int, storage: () -> Unit, appearance: () -> Unit, dismiss: () -> Unit, signOut: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 560.dp).fillMaxSize(), color = colors.background) {
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Conta","Account"), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold)
                    IconButton(dismiss) { Icon(Icons.Default.Close, tr("Fechar","Close")) }
                }
                Surface(onClick = profile, shape = RoundedCornerShape(22.dp), color = colors.primary.copy(alpha = .12f)) {
                    Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(54.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                            Text(session.username.take(1).uppercase(), color = colors.onPrimary, style = MaterialTheme.typography.headlineSmall)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(session.username, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(session.url.toString().trimEnd('/'), style = MaterialTheme.typography.bodyMedium)
                            Text(tr("Ver perfil", "View profile"), color = colors.primary, style = MaterialTheme.typography.labelLarge)
                            Text(if (disconnected) "Offline" else tr("Conectado", "Connected"),
                                style = MaterialTheme.typography.labelMedium, color = colors.primary)
                        }
                    }
                }
                Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceContainer) {
                    Column {
                        ListItem(headlineContent = { Text(tr("Personalização","Appearance")) },
                            leadingContent = { Icon(Icons.Default.Settings,null) },
                            trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,null) },
                            modifier = Modifier.clickable(onClick = appearance))
                        ListItem(headlineContent = { Text(tr("Armazenamento","Storage")) },
                            supportingContent = { Text(if (compact) "AAC · $rate kbps" else tr("Qualidade original","Original quality")) },
                            leadingContent = { Icon(painterResource(R.drawable.ic_download),null) },
                            trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,null) },
                            modifier = Modifier.clickable(onClick = storage))
                        ListItem(headlineContent = { Text(tr("Idioma","Language")) }, trailingContent = { LanguagePicker() })
                    }
                }
                ListItem(headlineContent = { Text(tr("Controle remoto","Remote control")) },
                    supportingContent = { Text(tr("Permitir controle deste celular pela mesma conta com o app aberto",
                        "Allow other devices on this account to control this phone while the app is open")) },
                    leadingContent = { Icon(painterResource(R.drawable.ic_devices),null) },
                    trailingContent = { Switch(receive, control) })
                OutlinedButton({ confirm = true }, Modifier.fillMaxWidth()) {
                    Text(tr("Sair da conta","Sign out"), color = colors.error)
                }
                Text("Aurral Android · $version", Modifier.align(Alignment.CenterHorizontally),
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
        }
        if (confirm) AlertDialog({ confirm = false }, title = { Text(tr("Sair da conta?","Sign out?")) },
            text = { Text(tr("Sair da conta remove as músicas offline deste aparelho.", "Signing out removes offline music from this device.")) },
            confirmButton = { TextButton(signOut) { Text(tr("Sair da conta","Sign out"), color = colors.error) } },
            dismissButton = { TextButton({ confirm = false }) { Text(tr("Cancelar","Cancel")) } })
    }
}
