package dev.aurral.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl

internal class ServerRoutes(private val app: Aurral, val owner: Session) {
    private val prefs = app.getSharedPreferences("routes-" + owner.ownerKey, 0)
    private val checking = Mutex()
    private val originalLocal = privateIPv4(owner.url.host) != null || owner.routeIp != null
    var local = prefs.getString("local", if (originalLocal) owner.url.toString() else "").orEmpty()
        private set
    var remote = prefs.getString("remote", if (originalLocal) "" else owner.url.toString()).orEmpty()
        private set
    val active = MutableStateFlow(
        prefs.getString("active",null)?.takeIf { it in listOf(local,remote) }?.let(::serverUrl) ?: owner.url
    )
    val configured get() = prefs.contains("local")

    fun save(first: String, second: String) {
        val lan = first.takeIf { it.isNotBlank() }?.let(::serverUrl)
        val wan = second.takeIf { it.isNotBlank() }?.let(::serverUrl)
        require(lan != wan && (wan == null || wan.isHttps || wan == owner.url))
        local = lan?.toString().orEmpty()
        remote = wan?.toString().orEmpty()
        prefs.edit().putString("local",local).putString("remote",remote).putString("active",(lan ?: wan).toString()).apply()
        active.value = lan ?: requireNotNull(wan)
    }

    fun route(url: HttpUrl): HttpUrl {
        val base = owner.url
        val target = active.value
        if (target == base || base.scheme != url.scheme || base.host != url.host || base.port != url.port ||
            !url.encodedPath.startsWith(base.encodedPath)) return url
        return target.newBuilder().encodedPath(target.encodedPath + url.encodedPath.removePrefix(base.encodedPath))
            .encodedQuery(url.encodedQuery).build()
    }

    suspend fun verify(): Boolean = checking.withLock {
        val candidates = listOf(local,remote).filter { it.isNotBlank() }
        var rejected: HttpError? = null
        for (address in candidates) {
            if (app.api.blocked || app.session !== owner) return false
            val url = serverUrl(address)
            val probe = Session(url,owner.username,owner.token,owner.routeIp.takeIf { url == owner.url })
            try {
                val ok = withTimeoutOrNull(if (candidates.size > 1 && address == local) 1800L else 3500L) {
                    app.api.verify(probe, direct = true)
                    true
                }
                if (ok == true && address in listOf(local,remote)) {
                    if (active.value != url || !prefs.contains("active")) prefs.edit().putString("active",address).apply()
                    active.value = url
                    return true
                }
            } catch (error: HttpError) {
                if (error.status in listOf(401,403)) rejected = error
            } catch (_: IOException) { /* Try the other configured address. */ }
        }
        rejected?.let { throw it }
        false
    }
}

@Composable
internal fun ServerAddresses(disconnected: Boolean, reconnect: () -> Unit) {
    val app = LocalContext.current.applicationContext as Aurral
    val routes = app.api.routes ?: return
    val active by routes.active.collectAsState()
    var local by remember(routes) { mutableStateOf(routes.local) }
    var remote by remember(routes) { mutableStateOf(routes.remote) }
    var invalid by remember { mutableStateOf(false) }
    val label = if (active.toString() == routes.local) tr("Local","Local") else tr("Remoto","Remote")
    Text(if (disconnected) "Offline" else "$label · ${active.toString().trimEnd('/')}", color = MaterialTheme.colorScheme.primary)
    if (!active.isHttps) Text(tr("HTTP sem criptografia. Use apenas em redes privadas de confiança.",
        "Unencrypted HTTP. Use only on trusted private networks."), color = MaterialTheme.colorScheme.error)
    OutlinedTextField(local,{local=it},Modifier.fillMaxWidth(),singleLine=true,label={Text(tr("Endereço local","Local address"))})
    OutlinedTextField(remote,{remote=it},Modifier.fillMaxWidth(),singleLine=true,label={Text(tr("Endereço remoto","Remote address"))})
    Text(tr("Use endereços do mesmo servidor. Ambos recebem sua credencial de sessão.",
        "Use addresses for the same server. Both receive your session credentials."))
    if (invalid) Text(tr("Confira os endereços. Use HTTPS no remoto.","Check the addresses. Use HTTPS remotely."),color=MaterialTheme.colorScheme.error)
    Button({
        invalid = runCatching { routes.save(local,remote) }.isFailure
        if (!invalid) {
            local = routes.local
            remote = routes.remote
            reconnect()
        }
    }) { Text(tr("Salvar e conectar","Save and connect")) }
}
