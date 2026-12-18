package org.tarasec.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address

object LocalGateway {
    @Suppress("DEPRECATION") // Required to inspect a connected non-default Wi-Fi network.
    fun wifiNetwork(context: Context): android.net.Network? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        for (network in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val props = cm.getLinkProperties(network) ?: continue
            val gateway = props.routes
                .asSequence()
                .filter { it.isDefaultRoute }
                .mapNotNull { it.gateway }
                .firstOrNull { it is Inet4Address }
                ?.hostAddress
            if (!gateway.isNullOrBlank()) return network
        }
        return null
    }

    @Suppress("DEPRECATION")
    fun baseUrl(context: Context): String? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val network = wifiNetwork(context) ?: return null
        val props = cm.getLinkProperties(network) ?: return null
        val gateway = props.routes
            .asSequence()
            .filter { it.isDefaultRoute }
            .mapNotNull { it.gateway }
            .firstOrNull { it is Inet4Address }
            ?.hostAddress
        return gateway?.let { "http://$it:8080" }
    }
}
