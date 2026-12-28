package dev.aurral.android

import android.app.Application
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

class Aurral : Application() {
    override fun onCreate() {
        super.onCreate()
        api.blocked = streaming.getBoolean("offline", false)
        english = getSharedPreferences("appearance", 0).getBoolean("english", false)
    }

    internal val filters by lazy { QueueFilters(this) }
    internal val jumpy by lazy { JumpyShuffle(this) }
    internal val updates by lazy { Updates(this) }
    internal val streaming by lazy { getSharedPreferences("streaming",0) }
    internal val sleep by lazy { SleepTimer() }
    internal val playbackSource = PlaybackSource(this)
    val api = AurralApi()
    internal val ahead by lazy { LookAhead(this) }
    internal val mixing by lazy { MixingPreference(this) }
    internal val lounge by lazy { Lounge(this) }
    internal val center = DownloadCenter()
    internal val transfers = BackgroundDownloads(this)
    internal val playlistSync by lazy { PlaylistSync(this) }
    internal val listening = ListeningSync(this)
    @Volatile internal var validated: Pair<Session,List<Pair<Track,Long>>>? = null
    internal val downloaded = kotlinx.coroutines.flow.MutableStateFlow<Map<String,java.io.File>>(emptyMap())
    internal val playlistAliases = java.util.concurrent.ConcurrentHashMap<String,String>()
    internal var radio: RadioEngine? = null
    @Volatile internal var beat = 0f
    @Volatile internal var listenForBeat = false
    @Volatile var session: Session? = null
        set(value) {
            if (field === value) return
            lounge.reset()
            transfers.cancel()
            field?.let { DownloadRecovery(this,it).clear() }
            center.clear()
            validated = null
            downloaded.value = emptyMap()
            playlistAliases.clear()
            field = value
            playlistSync.bind(value)
            value?.let { DownloadRecovery(this,it).schedulePending() }
            api.routes = value?.let { ServerRoutes(this,it) }
            api.assets = value?.let { Assets(this,it).apply { offline = api.blocked } }
        }
}

class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("access", Context.MODE_PRIVATE)
    private val progress = context.getSharedPreferences("playback-position", Context.MODE_PRIVATE)
    private val alias = "aurral-session"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    fun save(session: Session) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val json = JSONObject().put("url", session.url.toString())
            .put("username", session.username).put("token", session.token).put("routeIp", session.routeIp)
        val encrypted = cipher.iv + cipher.doFinal(json.toString().toByteArray())
        check(prefs.edit().putString("session", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit())
    }

    fun read(): Session? {
        val stored = prefs.getString("session", null) ?: return null
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val json = JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
        return Session(serverUrl(json.getString("url")), json.getString("username"), json.optString("token").ifBlank { null },
            json.optString("routeIp").ifBlank { null })
    }

    fun clear() {
        prefs.edit().clear().commit()
        progress.edit().clear().apply()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }
}
