package org.crabplay.server

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.ArrayDeque

internal data class LanServer(val name: String, val url: String)

internal fun lanServer(
    name: String,
    addresses: List<InetAddress>,
    port: Int,
    httpsPort: Int?,
): LanServer? {
    if (port !in 1..65535) return null
    val ipv4 = addresses.firstOrNull {
        it is Inet4Address && (it.isSiteLocalAddress || it.isLinkLocalAddress)
    }
    val ipv6 = addresses.firstOrNull {
        it is Inet6Address && (it.address[0].toInt() and 0xfe) == 0xfc
    }
    val host = ipv4?.hostAddress ?: ipv6?.hostAddress?.let { "[$it]" } ?: return null
    val scheme = if (httpsPort == port) "https" else "http"
    val label = name.filterNot { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
    return LanServer(label.trim().take(63).ifEmpty { host }, "$scheme://$host:$port")
}

/** One bounded DNS-SD browse. Never request HTTP resources or credentials during discovery. */
internal class LanServerDiscovery(context: Context) {
    private val manager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val services = mutableMapOf<String, NsdServiceInfo>()
    private val resolved = mutableMapOf<String, LanServer>()
    private val pending = ArrayDeque<Pair<String, NsdServiceInfo>>()
    private val unavailable = CompletableDeferred<Unit>()
    private var resolving: NsdManager.ResolveListener? = null
    private var closed = false

    suspend fun search(): List<LanServer> = withContext(Dispatchers.Main.immediate) {
        if (manager == null) throw IOException("DNS-SD unavailable")
        try {
            for (type in listOf("_crabserver._tcp", "_torrserver._tcp")) {
                val listener = browser(type)
                try {
                    manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
                    listeners.add(listener)
                } catch (_: RuntimeException) {
                    // The other service type may still be available.
                }
            }
            if (listeners.isEmpty() || withTimeoutOrNull(4500L) { unavailable.await() } != null) {
                throw IOException("Could not start DNS-SD")
            }
            resolved.values.distinctBy { it.url }.sortedBy { it.name.lowercase() }
        } finally {
            closed = true
            listeners.forEach { listener ->
                runCatching { manager.stopServiceDiscovery(listener) }
            }
            if (Build.VERSION.SDK_INT >= 34) {
                resolving?.let { runCatching { manager.stopServiceResolution(it) } }
            }
        }
    }

    private fun browser(type: String) = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            main.post {
                listeners.remove(this)
                if (listeners.isEmpty()) unavailable.complete(Unit)
            }
        }

        override fun onServiceFound(info: NsdServiceInfo) {
            main.post {
                val key = "$type/${info.serviceName}"
                if (closed || key in services || services.size >= 32 || pending.size >= 32) return@post
                services[key] = info
                pending.add(key to info)
                resolveNext()
            }
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            main.post {
                val key = "$type/${info.serviceName}"
                services.remove(key)
                resolved.remove(key)
            }
        }
    }

    // Older Android releases only support one resolve request at a time.
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (closed || resolving != null || manager == null) return
        while (pending.isNotEmpty()) {
            val (key, info) = pending.removeFirst()
            if (services[key] !== info) continue

            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = finish(null)
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) = finish(serviceInfo)

                private fun finish(result: NsdServiceInfo?) {
                    main.post {
                        if (closed || resolving !== this) return@post
                        resolving = null
                        if (result != null && services[key] === info) {
                            val hosts = if (Build.VERSION.SDK_INT >= 34) {
                                result.hostAddresses
                            } else {
                                listOfNotNull(result.host)
                            }
                            val https = if (Build.VERSION.SDK_INT >= 21) {
                                result.attributes["https"]?.toString(Charsets.US_ASCII)?.toIntOrNull()
                            } else {
                                null
                            }
                            lanServer(info.serviceName, hosts, result.port, https)?.let { resolved[key] = it }
                        }
                        resolveNext()
                    }
                }
            }
            try {
                resolving = listener
                manager.resolveService(info, listener)
                return
            } catch (_: RuntimeException) {
                resolving = null
            }
        }
    }
}
