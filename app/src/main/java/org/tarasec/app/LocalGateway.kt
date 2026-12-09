package org.tarasec.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address

object LocalGateway {
    @Suppress("DEPRECATION") // Required to inspect a connected non-default Wi-Fi network.
    fun baseUrl(context: Context): String? {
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
            if (!gateway.isNullOrBlank()) return "http://$gateway:8080"
        }
        return null
    }

    /** What Android reports about the phone's paths, for the Demo 1 route warning. */
    @Suppress("DEPRECATION") // allNetworks: a VPN is not always the active network.
    fun phonePath(context: Context): Demo1Route.PhonePath {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Demo1Route.PhonePath(vpnActive = false, mobileDataDefault = false)
        val vpn = cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        val active = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val mobile = active != null && active.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !active.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !active.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        return Demo1Route.PhonePath(vpnActive = vpn, mobileDataDefault = mobile)
    }
}
