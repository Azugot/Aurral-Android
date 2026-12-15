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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken

private val palette = lightColorScheme(
    primary = Color(0xFF4D4C68), onPrimary = Color.White,
    secondary = Color(0xFF686481), secondaryContainer = Color(0xFFE4DEEE),
    onSecondaryContainer = Color(0xFF38364D), background = Color(0xFFF4F1E6),
    surface = Color(0xFFF4F1E6), surfaceVariant = Color(0xFFEAE6DA),
    surfaceContainer = Color(0xFFF1EDE3), surfaceContainerHigh = Color(0xFFFAF8EF),
    surfaceContainerHighest = Color(0xFFEAE6DA), onSurfaceVariant = Color(0xFF67657B),
    onBackground = Color(0xFF37364E), onSurface = Color(0xFF37364E),
    outline = Color(0xFF817C91), outlineVariant = Color(0xFFD7D3CC)
)

internal val night = darkColorScheme(
    primary = Color(0xFFDBD7F8), onPrimary = Color(0xFF302D46),
    secondary = Color(0xFFD1CDE7), secondaryContainer = Color(0xFF413D59),
    onSecondaryContainer = Color(0xFFF4F1FF), background = Color(0xFF211E16),
    surface = Color(0xFF211E16), surfaceVariant = Color(0xFF353126),
    surfaceContainer = Color(0xFF29251D), surfaceContainerHigh = Color(0xFF322E26),
    surfaceContainerHighest = Color(0xFF403B32), onSurfaceVariant = Color(0xFFBEB9C9),
    onBackground = Color(0xFFE8E4F6), onSurface = Color(0xFFE8E4F6),
    outline = Color(0xFF9F9AA9), outlineVariant = Color(0xFF585347)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("appearance", MODE_PRIVATE)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(0),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(0)
        )
        setContent {
            val model: LibraryModel = viewModel()
            val screen by model.screen.collectAsStateWithLifecycle()
            var dark by remember { mutableStateOf(prefs.getBoolean("dark",true)) }
            SideEffect {
                val bars = androidx.core.view.WindowCompat.getInsetsController(window,window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
            MaterialTheme(colorScheme = if (dark) night else palette) {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
                        if (screen.session == null) Login(screen, model)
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
            title = { Text("Player indisponível") },
            confirmButton = { TextButton(onClick = { failed = false; attempt++ }) { Text("Tentar de novo") } }
        )
        return player
    }
}

@Composable
private fun Login(screen: Screen, model: LibraryModel) {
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.wave), null)
            Spacer(Modifier.width(12.dp))
            Text("Aurral", fontWeight = FontWeight.Bold, fontSize = 26.sp)
        }
        Spacer(Modifier.height(18.dp))
        Text(if (server == null) "Conecte seu servidor" else "Entre na sua conta",
            style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
        if (server == null) {
            Text("Use o domínio HTTPS ou um IP privado com http:// e a porta do Aurral.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(address, { address = it }, field, shape = shape,
                label = { Text("Endereço do servidor") }, placeholder = { Text("https://musica.exemplo.com") },
                enabled = !screen.busy, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            val plain = address.trim().startsWith("http://", ignoreCase = true)
            if (plain) {
                Text("HTTP não cifra os dados. Use apenas em uma rede privada de confiança.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                TextButton({ manual = !manual }, enabled = !screen.busy) {
                    Text(if (manual) "Voltar ao DNS automático" else "DNS manual (opcional)")
                }
                if (manual) {
                    OutlinedTextField(routeIp, { routeIp = it }, field, shape = shape,
                        label = { Text("IPv4 privado do proxy HTTPS") },
                        supportingText = { Text("Mantenha o domínio acima. Use aqui o IP do proxy que atende esse domínio, sem porta.") },
                        enabled = !screen.busy, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                }
            }
            Button({ model.connect(address, if (manual && !plain) routeIp else "") }, field.heightIn(min = 54.dp),
                enabled = !screen.busy && address.isNotBlank()) { Text("Conectar") }
        } else {
            Text("${server.url}  ·  ${server.version}", color = MaterialTheme.colorScheme.primary)
            if (!server.url.isHttps) {
                Text("Conexão sem criptografia. Prefira o pareamento e use somente uma rede de confiança.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            server.localUsername?.let {
                Button(model::localAccess, field.heightIn(min = 54.dp), enabled = !screen.busy) {
                    Text("Continuar como $it")
                }
            }
            if (server.pairing && server.password) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterChip(!pairing, { pairing = false }, { Text("Senha") }, enabled = !screen.busy)
                    FilterChip(pairing, { pairing = true }, { Text("Pareamento") }, enabled = !screen.busy)
                }
            }
            if (!server.pairing && !server.password) {
                if (server.localUsername == null) Text("Este servidor exige login externo e não oferece pareamento.")
            } else {
                if (pairing) Text("Gere um código de uso único no Aurral já conectado.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else OutlinedTextField(username, { username = it }, field, label = { Text("Usuário") },
                    singleLine = true, enabled = !screen.busy, shape = shape)
                OutlinedTextField(secret, { secret = it }, field,
                    label = { Text(if (pairing) "Código de 10 caracteres" else "Senha") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (pairing) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true, enabled = !screen.busy, shape = shape)
                Button({ model.signIn(username, secret, pairing); secret = "" }, field.heightIn(min = 54.dp),
                    enabled = !screen.busy && secret.isNotBlank() && (pairing || username.isNotBlank())) {
                    Text(if (pairing) "Parear" else "Entrar")
                }
            }
            TextButton(model::back, enabled = !screen.busy) { Text("Trocar servidor") }
        }
        if (screen.busy) LinearProgressIndicator(field)
        screen.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

