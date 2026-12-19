package dev.aurral.android

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import java.io.Closeable
import java.net.Inet4Address
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class LanRoom(val name: String, val endpoint: LanEndpoint)

@Suppress("DEPRECATION")
internal class LanDiscovery(context: Context) : Closeable {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val lock = wifi.createMulticastLock("aurral-discovery").apply { setReferenceCounted(false) }
    private val mutableRooms = MutableStateFlow<List<LanRoom>>(emptyList())
    val rooms: StateFlow<List<LanRoom>> = mutableRooms.asStateFlow()
    private val mutableError = MutableStateFlow("")
    val error: StateFlow<String> = mutableError.asStateFlow()
    private val pending = ArrayDeque<NsdServiceInfo>()
    private val found = mutableSetOf<String>()
    private val resolved = mutableMapOf<String, LanRoom>()
    private var resolving = false
    private var closed = false
    private var discovery: NsdManager.DiscoveryListener? = null
    private var registration: NsdManager.RegistrationListener? = null
    private val type = "_aurral._tcp."

    private var restarting = false

    @Synchronized fun refresh() {
        if (closed || restarting) return
        val current = discovery ?: return browse()
        restarting = true
        try {
            nsd.stopServiceDiscovery(current)
        } catch (_: Exception) {
            restarting = false
            fail("Could not refresh discovery")
        }
    }

    @Synchronized private fun stopped(listener: NsdManager.DiscoveryListener) {
        if (closed || listener !== discovery) return
        discovery = null
        if (!restarting) return
        restarting = false
        found.clear()
        pending.clear()
        resolved.clear()
        mutableRooms.value=emptyList()
        mutableError.value=""
        browse()
    }

    @Synchronized fun browse() {
        if (closed || discovery != null) return
        try {
            if (!lock.isHeld) lock.acquire()
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit
                override fun onDiscoveryStopped(serviceType: String) = stopped(this)
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = synchronized(this@LanDiscovery) {
                    if (this === discovery) {
                        discovery = null
                        restarting = false
                        fail("Discovery failed ($errorCode)")
                    }
                }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = synchronized(this@LanDiscovery) {
                    if (this === discovery) {
                        restarting = false
                        fail("Stopping discovery failed ($errorCode)")
                    }
                }
                override fun onServiceFound(serviceInfo: NsdServiceInfo) = synchronized(this@LanDiscovery) {
                    if (this === discovery && !closed && found.add(serviceInfo.serviceName)) { pending.addLast(serviceInfo); resolveNext() }
                }
                override fun onServiceLost(serviceInfo: NsdServiceInfo) = synchronized(this@LanDiscovery) {
                    if (this !== discovery) return@synchronized
                    found.remove(serviceInfo.serviceName)
                    pending.removeAll { it.serviceName == serviceInfo.serviceName }
                    resolved.remove(serviceInfo.serviceName)
                    mutableRooms.value = resolved.values.toList()
                }
            }
            discovery = listener
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) { discovery = null; if (lock.isHeld) lock.release(); fail("Discovery failed: ${e.message}") }
    }

    @Synchronized private fun resolveNext() {
        if (closed || resolving || pending.isEmpty()) return
        val owner = discovery
        val service = pending.removeFirst()
        resolving = true
        try {
            nsd.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = synchronized(this@LanDiscovery) {
                    resolving = false
                    if (!closed) { if (owner === discovery) found.remove(service.serviceName); resolveNext() }
                }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) = synchronized(this@LanDiscovery) {
                    resolving = false
                    if (!closed && owner === discovery && service.serviceName in found) {
                        val ip = if (android.os.Build.VERSION.SDK_INT >= 34)
                            serviceInfo.hostAddresses.filterIsInstance<Inet4Address>().firstOrNull()
                        else serviceInfo.host as? Inet4Address
                        val id = serviceInfo.attributes["id"]?.toString(Charsets.UTF_8)?.lowercase()
                        if (ip != null && id != null && id.matches(Regex("[0-9a-f]{64}")) && serviceInfo.port in 1..65535) {
                            resolved[service.serviceName] = LanRoom(serviceInfo.serviceName, LanEndpoint(ip.hostAddress ?: "", serviceInfo.port, id))
                            mutableRooms.value = resolved.values.toList()
                        }
                    }
                    resolveNext()
                }
            })
        } catch (e: Exception) { resolving = false; found.remove(service.serviceName); fail("Resolve failed: ${e.message}"); resolveNext() }
    }

    @Synchronized fun advertise(name: String, port: Int, id: String) {
        if (closed) return
        registration?.let { try { nsd.unregisterService(it) } catch (_: Exception) {} }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { fail("Registration failed ($errorCode)") }
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { fail("Unregistration failed ($errorCode)") }
        }
        registration = listener
        try {
            val info = NsdServiceInfo().apply { serviceName = name; serviceType = type; this.port = port; setAttribute("id", id) }
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) { registration = null; fail("Registration failed: ${e.message}") }
    }

    private fun fail(message: String) { mutableError.value = message }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        discovery?.let { try { nsd.stopServiceDiscovery(it) } catch (_: Exception) {} }
        registration?.let { try { nsd.unregisterService(it) } catch (_: Exception) {} }
        discovery = null; registration = null
        pending.clear(); found.clear(); resolved.clear(); mutableRooms.value = emptyList()
        if (lock.isHeld) lock.release()
    }
}
