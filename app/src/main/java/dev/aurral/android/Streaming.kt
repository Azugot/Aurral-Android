package dev.aurral.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import okhttp3.HttpUrl

internal enum class StreamNetwork(val key: String) { WIFI("wifi"), MOBILE("mobile") }
internal val streamRates = listOf(0, 64, 96, 128, 192, 256, 320)

internal fun streamNetwork(cellular: Boolean, wifi: Boolean, metered: Boolean) = when {
    cellular -> StreamNetwork.MOBILE
    wifi -> StreamNetwork.WIFI
    metered -> StreamNetwork.MOBILE
    else -> StreamNetwork.WIFI
}

internal fun Context.streamNetwork(): StreamNetwork {
    val manager = getSystemService(ConnectivityManager::class.java)
    val caps = manager?.getNetworkCapabilities(manager.activeNetwork)
    return streamNetwork(
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true
    )
}

internal fun Context.streamRate(network: StreamNetwork): Int =
    getSharedPreferences("streaming", Context.MODE_PRIVATE).getInt(network.key, 0)
        .takeIf { it in streamRates } ?: 0

internal fun HttpUrl.forPlayback(rate: Int): HttpUrl =
    if (rate <= 0 || rate !in streamRates) this
    else newBuilder().setQueryParameter("maxBitRate", rate.toString()).build()
