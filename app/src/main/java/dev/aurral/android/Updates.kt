package dev.aurral.android

import android.content.Context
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
    private val application = context.applicationContext as? Aurral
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
        if (state.value.checking || (!manual && (!automatic || elapsed in 0 until TimeUnit.DAYS.toMillis(1)))) return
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
            prefs.edit().putLong("attempt", now).putString("latest", tag).apply()
            state.value = UpdateState(tag, checked = true, notifyUser = !manual && automatic && tag != null &&
                tag != prefs.getString("seen", null))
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
    val uri = LocalUriHandler.current
    if (status.notifyUser && status.tag != null) AlertDialog(updates::acknowledge,
        title = { Text(tr("Atualização disponível", "Update available")) },
        text = { Text("Aurral Android ${status.tag}\n" + tr(
            "Para atualizar sem desinstalar, use um APK com a mesma assinatura.",
            "To update in place, use an APK with the same signing certificate.")) },
        confirmButton = { TextButton({ updates.acknowledge(); uri.openUri("$PROJECT/releases/tag/${status.tag}") }) {
            Text(tr("Ver no GitHub", "View on GitHub"))
        } }, dismissButton = { TextButton(updates::acknowledge) { Text(tr("Agora não", "Not now")) } })
}

@Composable
internal fun About() {
    val updates = (LocalContext.current.applicationContext as Aurral).updates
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
    if (status.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status.failed) Text(tr("Não foi possível consultar o GitHub.", "Could not reach GitHub."), color = MaterialTheme.colorScheme.error)
    else if (status.checked && status.tag == null) Text(tr("Você está na versão mais recente.", "You’re up to date."))
    status.tag?.let { tag ->
        Button({ uri.openUri("$PROJECT/releases/tag/$tag") }, Modifier.fillMaxWidth()) {
            Text(tr("Ver versão $tag", "View release $tag"))
        }
    }
    OutlinedButton({ scope.launch { updates.check(manual = true) } }, Modifier.fillMaxWidth(), enabled = !status.checking) {
        Text(tr("Verificar atualizações", "Check for updates"))
    }
}
