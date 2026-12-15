package dev.aurral.android

import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

class PublicHttp : IOException()
class InvalidRoute : IOException()
class InvalidAddress : IOException()
class InvalidCode : IOException()

// Strict dotted decimal. Never resolve a DNS name to decide whether HTTP is safe.
internal fun privateIPv4(value: String): ByteArray? {
    val parts = value.split('.')
    if (parts.size != 4) return null
    val octets = parts.map {
        val n = it.toIntOrNull() ?: return null
        if (n !in 0..255 || n.toString() != it) return null
        n
    }
    val (a, b) = octets
    val local = a == 10 || a == 127 || (a == 172 && b in 16..31) ||
        (a == 192 && b == 168) || (a == 100 && b in 64..127)
    return if (local) ByteArray(4) { octets[it].toByte() } else null
}

internal fun HttpUrl.checkTransport() {
    if (!isHttps && privateIPv4(host) == null && host != "localhost") throw PublicHttp()
}

fun serverUrl(input: String): HttpUrl {
    val value = input.trim()
    if (value.isEmpty() || value.startsWith('/') || '\\' in value || value.any { it.isISOControl() }) {
        throw InvalidAddress()
    }
    val url = (if ("://" in value) value else "https://$value").toHttpUrlOrNull()
        ?: throw InvalidAddress()
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null)
        throw InvalidAddress()
    url.checkTransport()
    return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/') + "/").build()
}

// Only the socket destination changes. The HTTPS host, SNI and certificate checks remain intact.
private data class PrivateDns(val domain: String, val address: String) : Dns {
    private val resolved = InetAddress.getByAddress(domain, privateIPv4(address) ?: throw InvalidRoute())
    override fun lookup(hostname: String): List<InetAddress> {
        if (hostname != domain) throw UnknownHostException()
        return listOf(resolved)
    }
}

internal fun OkHttpClient.forDestination(url: HttpUrl, address: String?): OkHttpClient {
    url.checkTransport()
    if (!address.isNullOrBlank()) {
        if (!url.isHttps || ':' in url.host || url.host.all { it.isDigit() || it == '.' }) throw InvalidRoute()
        return newBuilder().proxy(Proxy.NO_PROXY).dns(PrivateDns(url.host, address.trim())).build()
    }
    return if (url.isHttps) this else newBuilder().proxy(Proxy.NO_PROXY).build()
}
