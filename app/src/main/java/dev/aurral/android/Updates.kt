package dev.aurral.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

internal const val PROJECT = "https://github.com/Azugot/Aurral-Android"
private const val RELEASES = "https://api.github.com/repos/Azugot/Aurral-Android/releases?per_page=20"
private val versionPattern = Regex("""v?(\d{1,6})\.(\d{1,6})\.(\d{1,6})(-dev)?""")
private fun versionKey(value: String): Long? {
    val parts = versionPattern.matchEntire(value)?.groupValues ?: return null
    return ((parts[1].toLong() * 1_000_000 + parts[2].toLong()) * 1_000_000 +
        parts[3].toLong()) * 2 + if (parts[4].isEmpty()) 1 else 0
}

internal fun newerTag(installed: String, releases: JSONArray): String? {
    val current = versionKey(installed) ?: return null
    return (0 until releases.length()).mapNotNull { i ->
        val release = releases.optJSONObject(i) ?: return@mapNotNull null
        if (release.optBoolean("draft") || (release.optBoolean("prerelease") && !installed.endsWith("-dev"))) return@mapNotNull null
        val tag = release.text("tag_name")
        val key = versionKey(tag) ?: return@mapNotNull null
        if (key > current) key to tag else null
    }.maxByOrNull { it.first }?.second
}

internal data class UpdateState(val tag: String? = null, val checking: Boolean = false,
    val failed: Boolean = false, val checked: Boolean = false, val notifyUser: Boolean = false)

internal class Updates(context: Context) {
    private val appContext = context.applicationContext
    private val application = context.applicationContext as? Aurral
    var downloadProgress by mutableStateOf<Float?>(null)
        private set
    var installError by mutableStateOf(false)
        private set
    var readyFile by mutableStateOf<File?>(null)
        private set
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    val installed = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    private val saved = prefs.getString("latest", null)?.takeIf { (versionKey(it) ?: -1) > (versionKey(installed) ?: Long.MAX_VALUE) }
    private val state = MutableStateFlow(UpdateState(tag = saved))
    val status = state.asStateFlow()
    var automatic by mutableStateOf(prefs.getBoolean("automatic", true))
        private set

    // Keep GitHub on a separate client without Aurral authentication, cache or DNS overrides.
    private val github by lazy { OkHttpClient.Builder().followRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS).build() }

    // Only release assets hosted by GitHub are accepted; APK identity is checked independently.
    suspend fun download() {
        if (application?.api?.blocked == true || downloadProgress != null) return
        val tag = state.value.tag ?: return
        installError = false
        readyFile = null
        downloadProgress = 0f
        try {
            val file = withContext(Dispatchers.IO) {
                if (versionKey(tag) == null) throw IOException()
                val url = "$PROJECT/releases/download/$tag/Aurral-Android-$tag.apk"
                val client = github.newBuilder().followRedirects(true).followSslRedirects(false)
                    .callTimeout(5, TimeUnit.MINUTES).build()
                val dir = File(appContext.cacheDir, "updates").apply { mkdirs() }
                val temp = File(dir, "partial.apk")
                val output = File(dir, "update.apk")
                output.delete()
                try {
                    client.newCall(Request.Builder().url(url).header("User-Agent", "Aurral-Android/$installed").build()).execute().use { response ->
                        if (!response.isSuccessful || response.request.url.scheme != "https") throw IOException()
                        val body = response.body ?: throw IOException()
                        val length = body.contentLength()
                        if (length > 250_000_000L) throw IOException()
                        body.byteStream().use { input -> temp.outputStream().use { out ->
                            val buffer = ByteArray(65536)
                            var total = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > 250_000_000L || application?.api?.blocked == true) throw IOException()
                                out.write(buffer, 0, count)
                                if (length > 0) withContext(Dispatchers.Main) { downloadProgress = total.toFloat() / length }
                            }
                        } }
                    }
                    val pm = appContext.packageManager
                    @Suppress("DEPRECATION")
                    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
                    @Suppress("DEPRECATION")
                    val archive = pm.getPackageArchiveInfo(temp.absolutePath, flags) ?: throw IOException()
                    @Suppress("DEPRECATION")
                    val current = pm.getPackageInfo(appContext.packageName, flags)
                    @Suppress("DEPRECATION")
                    val archiveCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
                    @Suppress("DEPRECATION")
                    val currentCode = if (Build.VERSION.SDK_INT >= 28) current.longVersionCode else current.versionCode.toLong()
                    @Suppress("DEPRECATION")
                    val installedSigners = if (Build.VERSION.SDK_INT >= 28) current.signingInfo?.apkContentsSigners else current.signatures
                    @Suppress("DEPRECATION")
                    val archiveSigners = if (Build.VERSION.SDK_INT >= 28) archive.signingInfo?.apkContentsSigners else archive.signatures
                    if (archive.versionName != tag.removePrefix("v") || archive.packageName != appContext.packageName || archiveCode <= currentCode ||
                        installedSigners.isNullOrEmpty() || archiveSigners.isNullOrEmpty() ||
                        installedSigners.toSet() != archiveSigners.toSet()) throw IOException()
                    if (!temp.renameTo(output)) throw IOException()
                    output
                } finally { temp.delete() }
            }
            readyFile = file
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { installError = true }
        finally { downloadProgress = null }
    }

    var autoInstall by mutableStateOf(prefs.getBoolean("autoInstall",false))
        private set
    var installRequested by mutableStateOf(false)
    var result by mutableStateOf<String?>(null)

    init {
        val target = prefs.getString("installing",null)
        if (target == installed) {
            result = tr("Atualizado para $installed","Updated to $installed")
            prefs.edit().remove("installing").apply()
            File(appContext.cacheDir,"updates/update.apk").delete()
        }
    }

    fun setAutoUpdate(enabled: Boolean) {
        autoInstall = enabled
        prefs.edit().putBoolean("autoInstall",enabled).apply()
    }

    fun requestInstall() {
        result = null
        installRequested = true
    }

    @Suppress("DEPRECATION")
    fun installer(): Intent {
        val file = requireNotNull(readyFile)
        require(file.isFile)
        val uri = FileProvider.getUriForFile(appContext,"${appContext.packageName}.updates",file)
        prefs.edit().putString("installing",state.value.tag?.removePrefix("v")).apply()
        return Intent(Intent.ACTION_INSTALL_PACKAGE,uri)
            .putExtra(Intent.EXTRA_RETURN_RESULT,true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun toggle(value: Boolean) {
        automatic = value
        prefs.edit().putBoolean("automatic", value).apply()
    }

    fun acknowledge() {
        prefs.edit().putString("seen", state.value.tag).apply()
        state.value = state.value.copy(notifyUser = false)
    }

    suspend fun check(manual: Boolean = false) {
        if (application?.api?.blocked == true) return
        val now = System.currentTimeMillis()
        val elapsed = now - prefs.getLong("attempt", 0L)
        if (downloadProgress != null || state.value.checking || (!manual && (!automatic || elapsed in 0 until TimeUnit.DAYS.toMillis(1)))) return
        state.value = state.value.copy(checking = true, failed = false)
        try {
            val tag = withContext(Dispatchers.IO) {
                val request = Request.Builder().url(RELEASES).header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "Aurral-Android/$installed").build()
                github.newCall(request).execute().use {
                    val body = it.body ?: throw IOException()
                    if (!it.isSuccessful || body.source().request(2_097_153)) throw IOException()
                    newerTag(installed, JSONArray(body.string()))
                }
            }
            if (tag != state.value.tag) readyFile = null
            prefs.edit().putLong("attempt", now).putString("latest", tag).apply()
            state.value = UpdateState(tag, checked = true, notifyUser = !manual && automatic && tag != null &&
                tag != prefs.getString("seen", null))
            if (!manual && autoInstall && state.value.notifyUser) {
                download()
                if (readyFile != null && autoInstall && state.value.notifyUser) {
                    acknowledge()
                    requestInstall()
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            prefs.edit().putLong("attempt", now).apply()
            state.value = state.value.copy(failed = true)
        } finally { state.value = state.value.copy(checking = false) }
    }
}

@Composable
internal fun UpdateNotice(updates: Updates) {
    val status by updates.status.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        updates.result = when (it.resultCode) {
            android.app.Activity.RESULT_OK -> tr("Atualização instalada.","Update installed.")
            android.app.Activity.RESULT_CANCELED -> tr("Instalação cancelada.","Installation cancelled.")
            else -> tr("O Android não instalou a atualização.","Android could not install the update.")
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) updates.requestInstall()
        else updates.result = tr("Permita a instalação nas configurações do Android.","Allow installation in Android settings.")
    }
    LaunchedEffect(updates.installRequested) {
        if (!updates.installRequested) return@LaunchedEffect
        updates.installRequested = false
        try {
            if (context.packageManager.canRequestPackageInstalls()) installer.launch(updates.installer())
            else permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${context.packageName}")))
        } catch (_: Exception) {
            updates.result = tr("Não foi possível abrir o instalador.","Could not open the installer.")
        }
    }
    updates.result?.let { message ->
        AlertDialog({ updates.result=null },text={Text(message)},confirmButton={
            TextButton({updates.result=null}) { Text("OK") }
        })
    }
    if (status.notifyUser && status.tag != null) AlertDialog(updates::acknowledge,
        title = { Text(tr("Atualização disponível","Update available")) },
        text = {
            Column {
                Text("Aurral Android ${status.tag}")
                updates.downloadProgress?.let { progress -> LinearProgressIndicator(progress={progress}) }
                if (updates.installError) Text(tr("Falha ao baixar ou validar o APK.","Download or APK validation failed."))
            }
        },
        confirmButton = { TextButton({
            scope.launch {
                if (updates.readyFile == null) updates.download()
                if (updates.readyFile != null && updates.status.value.notifyUser) {
                    updates.acknowledge()
                    updates.requestInstall()
                }
            }
        },enabled=updates.downloadProgress == null) { Text(tr("Atualizar","Update")) } },
        dismissButton = { TextButton(updates::acknowledge) { Text(tr("Agora não","Not now")) } })
}

@Composable
internal fun About() {
    val context = LocalContext.current
    val updates = (context.applicationContext as Aurral).updates
    val status by updates.status.collectAsState()
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    Text("Aurral Android · ${updates.installed}", style = MaterialTheme.typography.titleLarge)
    Text(tr("Eu queria usar o Aurral no celular, ter um app nativo e ouvir música mesmo sem internet. Foi assim que este projeto nasceu.",
        "I wanted to use Aurral on my phone, but didn’t want it to be a web app. I also wanted an offline player, so here we are."))
    OutlinedButton({ uri.openUri(PROJECT) }, Modifier.fillMaxWidth()) { Text(tr("Aurral Android no GitHub", "Aurral Android on GitHub")) }
    OutlinedButton({ uri.openUri("https://github.com/lklynet/aurral") }, Modifier.fillMaxWidth()) { Text(tr("Aurral no GitHub", "Aurral on GitHub")) }
    HorizontalDivider()
    ListItem(headlineContent = { Text(tr("Verificação automática", "Automatic checks")) },
        supportingContent = { Text(tr("Ao abrir o app, no máximo uma vez por dia.", "When opening the app, at most once a day.")) },
        trailingContent = { Switch(updates.automatic, updates::toggle) })
    if (updates.automatic) ListItem(headlineContent={ Text(tr("Atualizar automaticamente","Update automatically")) },
        supportingContent={ Text(tr("Baixa o APK e abre o instalador do Android.","Downloads the APK and opens the Android installer.")) },
        trailingContent={ Switch(updates.autoInstall,updates::setAutoUpdate) })
    if (status.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status.failed) Text(tr("Não foi possível consultar o GitHub.", "Could not reach GitHub."), color = MaterialTheme.colorScheme.error)
    else if (status.checked && status.tag == null) Text(tr("Você está na versão mais recente.", "You’re up to date."))
    status.tag?.let { tag ->
        if (updates.readyFile == null) Button({ scope.launch { updates.download() } }, Modifier.fillMaxWidth(), enabled = updates.downloadProgress == null) {
            Text(tr("Baixar atualização $tag", "Download update $tag"))
        }
        TextButton({ uri.openUri("$PROJECT/releases/tag/$tag") }) { Text(tr("Ver versão no GitHub", "View release on GitHub")) }
    }
    updates.downloadProgress?.let { progress ->
        LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        Text(tr("Baixando atualização…", "Downloading update…"))
    }
    if (updates.installError) Text(tr("Não foi possível baixar ou validar a atualização. Confira sua conexão e a assinatura do APK.",
        "Could not download or validate the update. Check your connection and the APK signature."), color = MaterialTheme.colorScheme.error)
    if (updates.readyFile != null) {
        Text(tr("APK verificado. O Android solicitará sua aprovação para instalar. Se necessário, permita instalações desta fonte e volte aqui.",
            "APK verified. Android will ask you to approve installation. If needed, allow installs from this source and return here."))
        Button({ updates.requestInstall() }, Modifier.fillMaxWidth()) { Text(tr("Instalar atualização", "Install update")) }
    }
    OutlinedButton({ scope.launch { updates.check(manual = true) } }, Modifier.fillMaxWidth(), enabled = !status.checking) {
        Text(tr("Verificar atualizações", "Check for updates"))
    }
}
