package dev.aurral.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import java.io.*
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import javax.net.ssl.*

internal data class LanEndpoint(val ip: String, val port: Int, val id: String)

internal class LanWire(val handle: suspend (peerId: String, ip: String, request: JSONObject) -> Pair<JSONObject, File?>) : Closeable {
    private val certificate = HeldCertificate.Builder().build()
    val id: String = fingerprint(certificate.certificate)
    private val executor = Executors.newFixedThreadPool(21)
    private val slots = java.util.concurrent.Semaphore(20)
    private val sockets = java.util.Collections.synchronizedSet(mutableSetOf<SSLSocket>())
    private val context: SSLContext = SSLContext.getInstance("TLS").apply {
        val keys = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("peer", certificate.keyPair.private, charArrayOf(), arrayOf(certificate.certificate))
        }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, charArrayOf()) }
        init(km.keyManagers, arrayOf<TrustManager>(object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) { require(chain.isNotEmpty()) }
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) { require(chain.isNotEmpty()) }
        }), SecureRandom())
    }
    private val server = (context.serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply { enabledProtocols = arrayOf("TLSv1.2"); needClientAuth = true }
    val port: Int = server.localPort
    init {
        executor.execute {
            while (!server.isClosed) {
                val socket = try { (server.accept() as SSLSocket).apply { enabledProtocols = arrayOf("TLSv1.2") } } catch (_: IOException) { break }
                if (!allowed(socket.inetAddress) || !slots.tryAcquire()) { socket.close(); continue }
                sockets.add(socket)
                executor.execute {
                    try {
                        socket.use {
                            it.soTimeout = 30000
                            it.startHandshake()
                            val peer = fingerprint(it.session.peerCertificates.first() as X509Certificate)
                            val input = DataInputStream(BufferedInputStream(it.inputStream))
                            val request = readJson(input)
                            val result = runBlocking(Dispatchers.IO) { handle(peer, it.inetAddress.hostAddress ?: "", request) }
                            val out = DataOutputStream(BufferedOutputStream(it.outputStream))
                            writeJson(out, result.first)
                            val file = result.second
                            val size = file?.length() ?: -1L
                            require(size in -1..MAX_FILE)
                            out.writeLong(size)
                            if (file != null) file.inputStream().use { source -> source.copyTo(out) }
                            out.flush()
                        }
                    } catch (_: Exception) { } finally { sockets.remove(socket); slots.release() }
                }
            }
        }
    }
    suspend fun call(to: LanEndpoint, request: JSONObject, receive: File? = null): JSONObject = withContext(Dispatchers.IO) {
        require(to.ip.matches(Regex("[0-9.]+")))
        val address = InetAddress.getByName(to.ip)
        require(allowed(address) && to.port in 1..65535 && to.id.matches(Regex("[0-9a-f]{64}")))
        val socket = (context.socketFactory.createSocket() as SSLSocket).apply { enabledProtocols = arrayOf("TLSv1.2") }
        sockets.add(socket)
        try {
            socket.use {
                it.connect(InetSocketAddress(address, to.port), 3000)
                it.soTimeout = if (receive==null) 4000 else 30000
                it.startHandshake()
                require(fingerprint(it.session.peerCertificates.first() as X509Certificate) == to.id) { "Peer identity mismatch" }
                val out = DataOutputStream(BufferedOutputStream(it.outputStream))
                writeJson(out, request); out.flush()
                val input = DataInputStream(BufferedInputStream(it.inputStream))
                val response = readJson(input)
                val size = input.readLong()
                require(size in -1..MAX_FILE)
                if (receive != null) {
                    require(size >= 0) { "Missing file" }
                    receive.outputStream().use { dest ->
                        var remaining = size
                        val buffer = ByteArray(8192)
                        while (remaining > 0) {
                            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                            if (n < 0) throw EOFException()
                            dest.write(buffer, 0, n); remaining -= n
                        }
                    }
                }
                response
            }
        } catch (e: Exception) { receive?.delete(); throw e } finally { sockets.remove(socket) }
    }
    override fun close() {
        server.close()
        synchronized(sockets) { sockets.toList().forEach { runCatching { it.close() } } }
        executor.shutdownNow()
    }
    private companion object {
        const val MAX_JSON = 1024 * 1024
        const val MAX_FILE = 200L * 1024 * 1024
        fun fingerprint(cert: X509Certificate): String = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it.toInt() and 255) }
        fun allowed(address: InetAddress): Boolean {
            if (address !is Inet4Address) return false
            val b = address.address.map { it.toInt() and 255 }
            return b[0] == 127 || b[0] == 10 || (b[0] == 172 && b[1] in 16..31) || (b[0] == 192 && b[1] == 168)
        }
        fun readJson(input: DataInputStream): JSONObject {
            val length = input.readInt(); require(length in 1..MAX_JSON)
            val data = ByteArray(length); input.readFully(data)
            return JSONObject(String(data, Charsets.UTF_8))
        }
        fun writeJson(out: DataOutputStream, json: JSONObject) {
            val data = json.toString().toByteArray(Charsets.UTF_8); require(data.size in 1..MAX_JSON)
            out.writeInt(data.size); out.write(data)
        }
    }
}
