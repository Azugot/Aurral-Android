package dev.aurral.android

import android.content.ComponentName
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken

private val palette = lightColorScheme(
    primary = Color(0xFF4D4C68), onPrimary = Color.White,
    secondary = Color(0xFF686481), secondaryContainer = Color(0xFFE4DEEE),
    onSecondaryContainer = Color(0xFF38364D), background = Color(0xFFFAEDF3),
    surface = Color(0xFFFAEDF3), surfaceVariant = Color(0xFFEFDDE6),
    surfaceContainer = Color(0xFFF6E8EF), surfaceContainerHigh = Color(0xFFFFF6FB),
    surfaceContainerHighest = Color(0xFFEFDDE6), onSurfaceVariant = Color(0xFF67657B),
    onBackground = Color(0xFF37364E), onSurface = Color(0xFF37364E),
    outline = Color(0xFF817C91), outlineVariant = Color(0xFFDFD1DB)
)

internal val night = darkColorScheme(
    primary = Color(0xFFDBD7F8), onPrimary = Color(0xFF302D46),
    secondary = Color(0xFFD1CDE7), secondaryContainer = Color(0xFF413D59),
    onSecondaryContainer = Color(0xFFF4F1FF), background = Color(0xFF1C1C1C),
    surface = Color(0xFF1C1C1C), surfaceVariant = Color(0xFF323232),
    surfaceContainer = Color(0xFF252525), surfaceContainerHigh = Color(0xFF303030),
    surfaceContainerHighest = Color(0xFF393939), onSurfaceVariant = Color(0xFFBEB9C9),
    onBackground = Color(0xFFE8E4F6), onSurface = Color(0xFFE8E4F6),
    outline = Color(0xFF9F9AA9), outlineVariant = Color(0xFF545454)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT < 29 && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 81)
        val prefs = getSharedPreferences("appearance", MODE_PRIVATE)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(0),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(0)
        )
        setContent {
            val model: LibraryModel = viewModel()
            val transfers = (application as Aurral).transfers
            val ask by transfers.askPermission.collectAsStateWithLifecycle()
            LaunchedEffect(ask) {
                if (ask && android.os.Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("askedDownloads",false)) {
                    prefs.edit().putBoolean("askedDownloads",true).apply()
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),82)
                }
            }
            val updates = (application as Aurral).updates
            LaunchedEffect(updates) {
                lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                    while (true) {
                        updates.check()
                        kotlinx.coroutines.delay(java.util.concurrent.TimeUnit.DAYS.toMillis(1))
                    }
                }
            }
            androidx.lifecycle.compose.LifecycleResumeEffect(model) {
                model.checkMovedFiles()
                onPauseOrDispose { }
            }
            val screen by model.screen.collectAsStateWithLifecycle()
            var dark by remember { mutableStateOf(prefs.getBoolean("dark",true)) }
            SideEffect {
                val secure = android.view.WindowManager.LayoutParams.FLAG_SECURE
                window.clearFlags(secure)
                val bars = androidx.core.view.WindowCompat.getInsetsController(window,window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
            MaterialTheme(colorScheme = if (dark) night else palette, typography = appType) {
                UpdateNotice(updates)
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
                        if (model.restoring.collectAsState().value) CircularProgressIndicator()
                        else if (screen.session == null) Login(screen, model)
                        else Library(screen, model, rememberPlayer()) {
                            dark = !dark
                            prefs.edit().putBoolean("dark",dark).apply()
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun rememberPlayer(): MediaController? {
        var player by remember { mutableStateOf<MediaController?>(null) }
        var failed by remember { mutableStateOf(false) }
        var attempt by remember { mutableIntStateOf(0) }
        DisposableEffect(attempt) {
            val token = SessionToken(this@MainActivity, ComponentName(this@MainActivity, PlaybackService::class.java))
            val future = MediaController.Builder(this@MainActivity, token).buildAsync()
            future.addListener({
                if (!future.isCancelled) runCatching { future.get() }
                    .onSuccess { player = it }.onFailure { failed = true }
            }, { runOnUiThread(it) })
            onDispose {
                if ((application as Aurral).session == null) {
                    player?.stop()
                    player?.clearMediaItems()
                }
                MediaController.releaseFuture(future)
            }
        }
        if (failed) AlertDialog(
            onDismissRequest = { failed = false },
            title = { Text(tr("Player indisponível", "Player unavailable")) },
            confirmButton = { TextButton(onClick = { failed = false; attempt++ }) { Text(tr("Tentar de novo", "Try again")) } }
        )
        return player
    }
}

@Composable
private fun Login(screen: Screen, model: LibraryModel) {
    val migrating by model.progress.collectAsStateWithLifecycle()
    if (migrating.isNotEmpty()) {
        Column(horizontalAlignment=Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text(migrating,Modifier.padding(16.dp))
        }
        return
    }
    val server = screen.server
    var address by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable { mutableStateOf(false) }
    var routeIp by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable(server) { mutableStateOf("") }
    var pairing by rememberSaveable(server) { mutableStateOf(server?.password == false || (server?.pairing == true && !server.url.isHttps)) }
    var secret by remember(server, pairing) { mutableStateOf("") }
    val shape = RoundedCornerShape(17.dp)
    val field = Modifier.fillMaxWidth()
    BackHandler(server != null && !screen.busy) { model.back() }
    Column(
        Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(26.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(Modifier.align(Alignment.End)) { LanguagePicker() }
        Image(painterResource(R.drawable.aurral), null, Modifier.size(88.dp).align(Alignment.CenterHorizontally))
        Text("Aurral", Modifier.align(Alignment.CenterHorizontally), fontWeight = FontWeight.Bold, fontSize = 30.sp)
        Spacer(Modifier.height(12.dp))
        Text(if (server == null) tr("Conecte seu servidor", "Connect your server") else tr("Entre na sua conta", "Sign in"),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (server == null) {
            Text(tr("Use o domínio HTTPS ou um IP privado com http:// e a porta do Aurral.", "Use an HTTPS domain or a private IP with http:// and the Aurral port."),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(address, { address = it }, field, shape = shape,
                label = { Text(tr("Endereço do servidor", "Server address")) }, placeholder = { Text("https://musica.exemplo.com") },
                enabled = !screen.busy, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            val plain = address.trim().startsWith("http://", ignoreCase = true)
            if (plain) {
                Text(tr("HTTP não cifra os dados. Use apenas em uma rede privada de confiança.", "HTTP is unencrypted. Only use it on a trusted private network."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                TextButton({ manual = !manual }, enabled = !screen.busy) {
                    Text(if (manual) tr("Voltar ao DNS automático", "Use automatic DNS") else tr("DNS manual (opcional)", "Manual DNS (optional)"))
                }
                if (manual) {
                    OutlinedTextField(routeIp, { routeIp = it }, field, shape = shape,
                        label = { Text(tr("IPv4 privado do proxy HTTPS", "Private IPv4 of HTTPS proxy")) },
                        supportingText = { Text(tr("Mantenha o domínio acima. Use aqui o IP do proxy que atende esse domínio, sem porta.", "Keep the domain above. Enter the proxy IP for that domain without a port.")) },
                        enabled = !screen.busy, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                }
            }
            Button({ model.connect(address, if (manual && !plain) routeIp else "") }, field.heightIn(min = 54.dp),
                enabled = !screen.busy && address.isNotBlank()) { Text(tr("Conectar", "Connect")) }
        } else {
            Text("${server.url}  ·  ${server.version}", color = MaterialTheme.colorScheme.primary)
            if (!server.url.isHttps) {
                Text(tr("Conexão sem criptografia. Prefira o pareamento e use somente uma rede de confiança.", "Unencrypted connection. Use pairing on a trusted network."),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            server.localUsername?.let {
                Button(model::localAccess, field.heightIn(min = 54.dp), enabled = !screen.busy) {
                    Text(tr("Continuar como $it", "Continue as $it"))
                }
            }
            if (server.pairing && server.password) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterChip(!pairing, { pairing = false }, { Text(tr("Senha", "Password")) }, enabled = !screen.busy)
                    FilterChip(pairing, { pairing = true }, { Text(tr("Pareamento", "Pairing")) }, enabled = !screen.busy)
                }
            }
            if (!server.pairing && !server.password) {
                if (server.localUsername == null) Text(tr("Este servidor exige login externo e não oferece pareamento.", "This server requires external sign-in and does not support pairing."))
            } else {
                if (pairing) Text(tr("Gere um código de uso único no Aurral já conectado.", "Generate a one-time code in a signed-in Aurral session."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else OutlinedTextField(username, { username = it }, field, label = { Text(tr("Usuário", "Username")) },
                    singleLine = true, enabled = !screen.busy, shape = shape)
                OutlinedTextField(secret, { secret = it }, field,
                    label = { Text(if (pairing) tr("Código de 10 caracteres", "10-character code") else tr("Senha", "Password")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (pairing) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true, enabled = !screen.busy, shape = shape)
                Button({ model.signIn(username, secret, pairing); secret = "" }, field.heightIn(min = 54.dp),
                    enabled = !screen.busy && secret.isNotBlank() && (pairing || username.isNotBlank())) {
                    Text(if (pairing) tr("Parear", "Pair") else tr("Entrar", "Sign in"))
                }
            }
            TextButton(model::back, enabled = !screen.busy) { Text(tr("Trocar servidor", "Change server")) }
        }
        if (screen.busy) LinearProgressIndicator(field)
        screen.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

