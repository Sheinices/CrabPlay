package org.crabplay.server

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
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

internal fun privateAddress(addresses: List<InetAddress>): String? =
    addresses.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

/** A mobile carrier and a VPN can also assign private IPs. Only consider physical LANs. */
internal fun Context.homeAddresses(): Flow<String?> = callbackFlow {
    val manager = getSystemService(ConnectivityManager::class.java)
    val request = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .build()
    val addresses = linkedMapOf<Network, String>()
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
            addresses[network] = address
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
