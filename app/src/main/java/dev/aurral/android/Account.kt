package dev.aurral.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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

private enum class Category { MIX, HOME, QOL, STREAM, OFFLINE, BACKUP, SERVER, ACCOUNT, ABOUT }

@Composable
private fun categoryTitle(page: Category) = when (page) {
    Category.MIX -> tr("Mixagem","Mixing")
    Category.HOME -> tr("Configurações", "Settings")
    Category.QOL -> tr("Qualidade de vida","Quality of life (QOL)")
    Category.STREAM -> tr("Qualidade do streaming", "Streaming quality")
    Category.OFFLINE -> tr("Ouvir offline", "Offline listening")
    Category.BACKUP -> tr("Backup e restauração","Backup and restore")
    Category.SERVER -> tr("Servidor", "Server")
    Category.ABOUT -> tr("Sobre", "About")
    Category.ACCOUNT -> tr("Conta", "Account")
}

@Composable
private fun CategoryRow(icon: Int, title: String, summary: String, open: () -> Unit) {
    ListItem(modifier = Modifier.clickable(onClick = open),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        headlineContent = { Text(title, fontWeight = FontWeight.SemiBold) },
        supportingContent = { Text(summary, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        leadingContent = { Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) })
}

private fun qualityText(rate: Int) = if (rate == 0) "Original" else "$rate kbps"

@Composable
private fun StreamPicker(network: StreamNetwork, selected: Int, onSelect: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = if (network == StreamNetwork.WIFI) "Wi-Fi" else tr("Dados móveis", "Mobile data")
    Box {
        ListItem(modifier = Modifier.clickable { open = true },
            headlineContent = { Text(name, fontWeight = FontWeight.SemiBold) },
            supportingContent = {
                Text(if (selected == 0) tr("Sem limite", "No limit")
                else tr("Até cerca de ${selected * 45 / 100} MB por hora", "Up to about ${selected * 45 / 100} MB per hour"))
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(qualityText(selected), color = MaterialTheme.colorScheme.primary)
                    Icon(Icons.Default.ArrowDropDown, null)
                }
            })
        DropdownMenu(open, { open = false }) {
            streamRates.forEach { rate ->
                DropdownMenuItem(text = { Text(qualityText(rate)) },
                    trailingIcon = { if (selected == rate) Icon(Icons.Default.Check, tr("Selecionado", "Selected")) },
                    onClick = { onSelect(rate); open = false })
            }
        }
    }
}

@Composable
internal fun AppSettings(session: Session, disconnected: Boolean, receive: Boolean, control: (Boolean) -> Unit,
    profile: () -> Unit, compact: Boolean, rate: Int, appearance: () -> Unit, dismiss: () -> Unit,
    signOut: () -> Unit, reconnect: () -> Unit, storage: @Composable ColumnScope.() -> Unit) {
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(Category.HOME) }
    var confirm by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    var wifi by remember { mutableIntStateOf(context.streamRate(StreamNetwork.WIFI)) }
    var mobile by remember { mutableIntStateOf(context.streamRate(StreamNetwork.MOBILE)) }
    fun back() { if (page == Category.HOME) dismiss() else page = Category.HOME }
    Dialog(::back, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column(Modifier.safeDrawingPadding().widthIn(max = 640.dp).padding(horizontal = 16.dp)) {
                Row(Modifier.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (page != Category.HOME) IconButton(::back) {
                        Icon(painterResource(R.drawable.ic_back_line), tr("Voltar", "Back"))
                    }
                    Text(categoryTitle(page), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold)
                    if (page == Category.HOME) IconButton(dismiss) { Icon(Icons.Default.Close, tr("Fechar", "Close")) }
                }
                key(page) {
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        when (page) {
                            Category.HOME -> {
                                var search by remember { mutableStateOf("") }
                                OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,
                                    placeholder={Text(tr("Buscar configurações","Search settings"))})
                                val query = musicKey(search)
                                fun matches(keywords:String) = query.split(" ").all { it in musicKey(keywords) }
                                if (query.isNotBlank()) {
                                    Category.entries.filter { it!=Category.HOME }.forEach { category ->
                                        val words = when(category) {
                                            Category.QOL -> "shuffle jumpy nocapella nostrumental swipe deslizar lyrics letras offset atraso atalhos badges shortcuts artist artista intervalo"
                                            Category.OFFLINE -> "downloads playlists storage compression retries thermal sync armazenamento compressão tentativas temperatura"
                                            Category.STREAM -> "wifi wi-fi mobile dados preload carregar qualidade local"
                                            Category.MIX -> "crossfade automix transições"
                                            Category.SERVER -> "offline conexão connection reconnect"
                                            Category.BACKUP -> "export import fila queue"
                                            Category.ACCOUNT -> "login logout sair"
                                            Category.ABOUT -> "github update atualizações"
                                            Category.HOME -> ""
                                        }
                                        if(matches(categoryTitle(category)+" "+words)) TextButton({page=category}) { Text(categoryTitle(category)) }
                                    }
                                    if(matches("theme cores tema aparência personalização appearance player")) TextButton(appearance) {Text(tr("Personalização","Appearance"))}
                                    if(matches("language idioma")) LanguagePicker()
                                } else {
                                SettingsGroup(tr("Reprodução","Playback")) {
                                    CategoryRow(R.drawable.ic_tune, categoryTitle(Category.MIX),
                                        "Crossfade · Automix") { page = Category.MIX }
                                    CategoryRow(R.drawable.ic_volume,categoryTitle(Category.STREAM),
                                        "Wi-Fi · ${qualityText(wifi)}   /   ${tr("Móvel","Mobile")} · ${qualityText(mobile)}") { page = Category.STREAM }
                                    CategoryRow(R.drawable.ic_download,categoryTitle(Category.OFFLINE),
                                        tr("Armazenamento","Storage")) { page = Category.OFFLINE }
                                    CategoryRow(R.drawable.ic_shuffle,categoryTitle(Category.QOL),
                                        "Jumpy Shuffle, Nocapella, Nostrumental") { page = Category.QOL }
                                }
                                SettingsGroup(tr("Experiência","Experience")) {
                                    CategoryRow(R.drawable.ic_tune,tr("Personalização","Appearance"),
                                        tr("Tema, cores e player","Theme, colors and player"),appearance)
                                    ListItem(headlineContent = { Text(tr("Idioma","Language")) }, trailingContent = { LanguagePicker() },
                                        colors = ListItemDefaults.colors(containerColor = colors.surfaceContainer))
                                }
                                SettingsGroup(tr("Conta e dados","Account and data")) {
                                    CategoryRow(R.drawable.ic_person_line,categoryTitle(Category.ACCOUNT),session.username) { page = Category.ACCOUNT }
                                    CategoryRow(R.drawable.ic_devices,categoryTitle(Category.SERVER),
                                        session.url.host + if (disconnected) " · Offline" else " · Online") { page = Category.SERVER }
                                    CategoryRow(R.drawable.ic_download,categoryTitle(Category.BACKUP),
                                        tr("Preferências, fila e arquivos","Preferences, queue and files")) { page = Category.BACKUP }
                                    CategoryRow(R.drawable.ic_info_line,categoryTitle(Category.ABOUT),"Aurral Android · $version") { page = Category.ABOUT }
                                }


                            }
                            }
                            Category.MIX -> MixingSettings()
                            Category.QOL -> {
                                streamSwitch("swipeQueue",true,tr("Deslizar para a direita · Adicionar à fila","Swipe right · Add to queue"))
                                streamSwitch("swipeNext",true,tr("Deslizar para a esquerda · Tocar a seguir","Swipe left · Play next"))
                                HorizontalDivider(Modifier.padding(vertical=12.dp))
                                val jumpy = (context.applicationContext as Aurral).jumpy
                                ListItem(headlineContent = { Text(tr("Permitir Jumpy Shuffle","Allow Jumpy Shuffle")) },
                                    trailingContent = { Switch(jumpy.allowed,jumpy::allow) })
                                Text(tr("Ligue a repetição e toque cinco vezes no botão aleatório do player. Cada avanço sorteia uma faixa da fila inteira, inclusive a atual. Para sair, desligue a repetição ou toque em Jumpy.",
                                    "Turn on repeat and tap Shuffle five times in the player. Each advance picks from the entire queue, including the current track. Turn off repeat or tap Jumpy to exit."),
                                    Modifier.padding(horizontal=16.dp))
                                val filters = (context.applicationContext as Aurral).filters
                                HorizontalDivider(Modifier.padding(vertical=12.dp))
                                ListItem(headlineContent = { Text("Nocapella") },
                                    supportingContent = { Text(tr("Filtrar versões a cappella","Filter a cappella versions")) },
                                    trailingContent = { Switch(filters.nocapella,{ filters.configure(it,filters.nostrumental) }) })
                                ListItem(headlineContent = { Text("Nostrumental") },
                                    supportingContent = { Text(tr("Filtrar versões instrumentais","Filter instrumental versions")) },
                                    trailingContent = { Switch(filters.nostrumental,{ filters.configure(filters.nocapella,it) }) })
                                Text(tr("Na fila deste aparelho, troca versões identificadas no título pela original do mesmo artista. Sem original, remove a versão só da fila. Offline, busca apenas nos downloads.",
                                    "Replaces labeled versions in this device’s queue with the original by the same artist. If missing, removes the version from the queue only. Offline, only downloads are searched."),
                                    Modifier.padding(horizontal=16.dp))
                                val app = context.applicationContext as Aurral
                                HorizontalDivider(Modifier.padding(vertical=12.dp))
                                Text(tr("Intervalo no aleatório em faixas · quando possível","Shuffle spacing in tracks · when possible"))
                                NumberSetting(app,"artistGap",tr("Mesmo artista","Same artist"),0..10)
                                NumberSetting(app,"songGap",tr("Mesma música","Same song"),0..30)
                                NumberSetting(app,"lyricShift",tr("Adiantar letras","Advance lyrics"),-3000..3000,unit=" ms",step=100)
                                streamSwitch("badges",true,tr("Origem e qualidade","Source and quality"))
                                streamSwitch("radioShortcut",true,tr("Atalho de rádio","Radio shortcut"))
                                streamSwitch("lyricsShortcut",true,tr("Atalho de letras","Lyrics shortcut"))
                                streamSwitch("devicesShortcut",true,tr("Atalho de dispositivos","Devices shortcut"))
                            }
                            Category.STREAM -> {
                                val prefs = context.getSharedPreferences("streaming",0)
                                var ahead by remember { mutableIntStateOf(prefs.getInt("ahead",2).coerceIn(0,8)) }
                                Text(tr("Pré-carregar faixas inteiras","Preload full tracks")+" · $ahead")
                                Slider(ahead.toFloat(), { ahead=(it+0.5f).toInt() }, valueRange=0f..8f, steps=7,
                                    onValueChangeFinished={ prefs.edit().putInt("ahead",ahead).apply() })
                                streamSwitch("aheadMobile",false,tr("Pré-carregar em dados móveis","Preload on mobile data"))
                                var local by remember { mutableStateOf(prefs.getBoolean("localFirst",false)) }
                                Text(tr("Origem preferida", "Preferred source"),fontWeight=FontWeight.Bold)
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    listOf(false,true).forEach { option ->
                                        FilterChip(local == option, {
                                            local = option
                                            prefs.edit().putBoolean("localFirst",option).apply()
                                        }, { Text(if (option) tr("Local primeiro","Local first") else tr("Online primeiro","Online first")) })
                                    }
                                }
                                Text(tr("Se a origem falhar, tentar continuar pela outra.","If playback fails, try to resume from the other source."))
                                HorizontalDivider()
                                Text(tr("Escolha o limite de áudio para cada rede.", "Choose the audio limit for each network."))
                                StreamNetwork.entries.forEach { network ->
                                    StreamPicker(network, if (network == StreamNetwork.WIFI) wifi else mobile) {
                                        context.getSharedPreferences("streaming", 0).edit().putInt(network.key, it).apply()
                                        if (network == StreamNetwork.WIFI) wifi = it else mobile = it
                                    }
                                }
                                HorizontalDivider()
                                Text(tr("O limite vale a partir da próxima faixa carregada neste aparelho. Downloads e reprodução em outros dispositivos não mudam.",
                                    "The limit applies to the next track loaded on this phone. Downloads and playback on other devices stay unchanged."))
                                Text(tr("O servidor precisa oferecer conversão de áudio. Se uma música não tocar, selecione Original.",
                                    "Your server needs audio transcoding support. If playback fails, choose Original."),
                                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                            }
                            Category.OFFLINE -> {
                                Text(if (compact) "AAC · $rate kbps" else tr("Qualidade original", "Original quality"), color = colors.primary)
                                storage()
                            }
                            Category.BACKUP -> BackupControls()
                            Category.SERVER -> {
                                ServerAddresses(disconnected,reconnect)
                                streamSwitch("autoOffline",true,tr("Ativar modo offline automaticamente", "Automatically switch to offline"))
                                session.routeIp?.let { Text("DNS · $it") }
                                HorizontalDivider()
                                ListItem(headlineContent = { Text(tr("Controle remoto","Remote control")) },
                                    supportingContent = { Text(tr("Permitir controle deste celular pela mesma conta com o app aberto",
                                        "Allow other devices on this account to control this phone while the app is open")) },
                                    trailingContent = { Switch(receive, control) })
                            }
                            Category.ABOUT -> About()
                            Category.ACCOUNT -> {
                                CategoryRow(R.drawable.ic_person_line, session.username, tr("Ver perfil","View profile"), profile)
                                OutlinedButton({ confirm = true }, Modifier.fillMaxWidth()) {
                                    Text(tr("Sair da conta","Sign out"), color = colors.error)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (confirm) AlertDialog({ confirm = false }, title = { Text(tr("Sair da conta?","Sign out?")) },
            text = { Text(tr("Os arquivos compartilhados permanecerão no aparelho.", "Shared files will remain on this device.")) },
            confirmButton = { TextButton(signOut) { Text(tr("Sair da conta","Sign out"), color = colors.error) } },
            dismissButton = { TextButton({ confirm = false }) { Text(tr("Cancelar","Cancel")) } })
    }
}

@Composable
private fun SettingsGroup(label: String, content: @Composable ColumnScope.() -> Unit) {
    Text(label,style = MaterialTheme.typography.titleSmall,color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp))
    Surface(shape = RoundedCornerShape(20.dp)) { Column(content = content) }
}
