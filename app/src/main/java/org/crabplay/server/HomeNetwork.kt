package org.crabplay.server

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import java.net.Inet4Address
import java.net.InetAddress

internal sealed interface LanState {
    data object Off : LanState
    data object Waiting : LanState
    data object UpdateRequired : LanState
    data object Failed : LanState
    data class Listening(val url: String) : LanState
}

internal data class HomeAddress(val network: Network, val ip: String)

internal fun privateAddress(addresses: List<InetAddress>): String? =
    addresses.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

/** A mobile carrier and a VPN can also assign private IPs. Only consider physical LANs. */
internal fun Context.homeAddresses(): Flow<HomeAddress?> = callbackFlow {
    val manager = getSystemService(ConnectivityManager::class.java)
    val request = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .build()
    val addresses = linkedMapOf<Network, HomeAddress>()
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            // Before Oreo Android does not always deliver the initial link properties.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                manager.getLinkProperties(network)?.let { onLinkPropertiesChanged(network, it) }
            }
        }

        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
            val address = privateAddress(properties.linkAddresses.map { it.address })
            if (address == null) {
                onLost(network)
                return
            }
            addresses[network] = HomeAddress(network, address)
            trySend(addresses.values.first())
        }

        override fun onLost(network: Network) {
            addresses.remove(network)
            trySend(addresses.values.firstOrNull())
        }
    }

    trySend(null)
    manager.registerNetworkCallback(request, callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.conflate().distinctUntilChanged()

/** Publish only while the server is actually listening on this home network. */
internal suspend fun Context.announceServer(home: HomeAddress, serverPort: Int, version: String) {
    val manager = getSystemService(NsdManager::class.java) ?: return
    val listener = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) = Unit
        override fun onServiceUnregistered(info: NsdServiceInfo) = Unit

        override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {
            Log.w("CrabService", "Bonjour registration failed ($code)")
        }

        override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {
            Log.w("CrabService", "Bonjour withdrawal failed ($code)")
        }
    }

    try {
        val service = NsdServiceInfo().apply {
            serviceName = "CrabPlay"
            serviceType = "_crabserver._tcp"
            port = serverPort
            if (Build.VERSION.SDK_INT >= 33) network = home.network
            setAttribute("version", version)
            setAttribute("path", "/")
        }
        manager.registerService(service, NsdManager.PROTOCOL_DNS_SD, listener)
    } catch (error: RuntimeException) {
        // An unavailable discovery service must not interrupt streaming by IP.
        Log.w("CrabService", "Bonjour unavailable", error)
        return
    }

    try {
        awaitCancellation()
    } finally {
        runCatching { manager.unregisterService(listener) }
            .onFailure { Log.w("CrabService", "Cannot withdraw Bonjour service", it) }
    }
}
