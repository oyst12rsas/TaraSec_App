package org.tarasec.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Routing identity for Demo 1, not just the Wi-Fi router's address. Different
 * networks can have the same LAN gateway and WireGuard can change the route
 * while the physical Wi-Fi remains connected.
 */
internal data class DemoNetworkPath(
    val defaultNetworkHandle: Long?,
    val links: List<DemoNetworkLink>,
    val localGatewayBase: String?
) {
    companion object {
        @Suppress("DEPRECATION") // Include non-default Wi-Fi underneath a VPN.
        fun capture(context: Context): DemoNetworkPath {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val active = manager.activeNetwork
            val links = (manager.allNetworks.toList() + listOfNotNull(active)).distinct()
                .mapNotNull { network ->
                    val caps = manager.getNetworkCapabilities(network)
                    val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                    val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                    if (network != active && !wifi && !vpn) return@mapNotNull null
                    val properties = manager.getLinkProperties(network)
                    DemoNetworkLink(
                        network.networkHandle,
                        wifi,
                        vpn,
                        properties?.interfaceName,
                        properties?.linkAddresses.orEmpty().map { it.toString() }.sorted(),
                        properties?.routes.orEmpty().map { it.toString() }.sorted()
                    )
                }.sortedBy { it.handle }
            return DemoNetworkPath(active?.networkHandle, links, LocalGateway.baseUrl(context))
        }
    }
}

internal data class DemoNetworkLink(
    val handle: Long,
    val wifi: Boolean,
    val vpn: Boolean,
    val interfaceName: String?,
    val addresses: List<String>,
    val routes: List<String>
)
