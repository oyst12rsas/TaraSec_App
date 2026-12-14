package org.tarasec.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Says what the user can do about a failed connection, instead of a bare "timed out". */
object ConnectionProblem {
    /**
     * Pure logic, unit tested without Android. Returns null when the error is not a connection
     * failure, so that the caller keeps its own, more specific message.
     */
    fun explain(error: Throwable, url: String, online: Boolean, vpn: Boolean): String? {
        if (error !is IOException) return null
        val host = try { URI(url.trim()).host.orEmpty() } catch (_: Exception) { "" }
        val needsVpn = isVpnAddress(host)
        return when {
            !online && !vpn -> "This phone has no network connection."
            needsVpn && !vpn -> "Your VPN is off. Turn on NetBird on this phone and try again. " +
                "The server at $host can only be reached through it."
            error is SSLException -> "Secure connection to $host failed. Check the server's certificate."
            error is UnknownHostException -> "The address $host was not found. Check the server address."
            // "Connection refused" comes from the server itself, so the network works.
            error is ConnectException && error.message.orEmpty().contains("refused", ignoreCase = true) ->
                "The server at $host is reachable, but the TaraSec service is not running on this address and port."
            error is SocketTimeoutException || error is ConnectException || error is NoRouteToHostException ->
                if (needsVpn) "No answer from $host. The VPN is on, so the server may be off, or NetBird or a firewall does not allow access."
                else "No answer from $host. The server may be off, or you may be on the wrong network."
            else -> "The connection to $host was interrupted. Try again."
        }
    }

    /** NetBird addresses are in 100.64.0.0/10, which is never reachable over the internet. */
    fun isVpnAddress(host: String): Boolean {
        if (host.endsWith(".netbird.selfhosted", ignoreCase = true) || host.endsWith(".netbird.cloud", ignoreCase = true)) return true
        val parts = host.split(".").map { it.toIntOrNull() ?: return false }
        return parts.size == 4 && parts[0] == 100 && parts[1] in 64..127
    }

    /** The message to show for [error], or [fallback] when there is nothing better to say. */
    @Suppress("DEPRECATION") // Required to detect a VPN that is not the default network.
    fun message(context: Context, error: Throwable, url: String, fallback: String): String {
        val own = error.message ?: fallback
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return own
        val networks = manager.allNetworks.mapNotNull { manager.getNetworkCapabilities(it) }
        return explain(error, url,
            online = networks.any { !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) },
            vpn = networks.any { it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }) ?: own
    }
}
