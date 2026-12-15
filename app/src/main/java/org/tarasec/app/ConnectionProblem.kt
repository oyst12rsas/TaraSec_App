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

/** The network, not the server, answered. Trying other services on the same address is pointless until the user signs in. */
class NetworkSignInRequired(message: String) : IllegalStateException(message)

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
            error is SSLException -> "Secure connection to $host failed. Check the server's certificate."
            error is UnknownHostException -> "The address $host was not found. Check the server address."
            // "Connection refused" comes from the server itself, so the network works.
            error is ConnectException && refused(error) ->
                "The server at $host is reachable, but the TaraSec service is not running on this address and port."
            error is SocketTimeoutException || error is ConnectException || error is NoRouteToHostException ->
                // A TaraSec gateway or hotspot can lead to these addresses without a VPN on the phone,
                // so a missing VPN is only the likely cause when nothing answered.
                if (needsVpn && !vpn) "No answer from $host. NetBird (VPN) is off on this phone, and the network you are on does not " +
                    "lead to this server. Turn on NetBird, or connect to a TaraSec gateway or hotspot that can reach it."
                else if (needsVpn) "No answer from $host. The VPN is on, so the server may be off, or NetBird or a firewall does not allow access."
                else "No answer from $host. The server may be off, or this phone is not on the network where the server is. " +
                    "Connect to its Wi-Fi, hotspot or local network, or use its VPN address."
            else -> "The connection to $host was interrupted. Try again."
        }
    }

    /**
     * The TaraSec services never redirect, so a redirect comes from something in front of them. A hotspot where
     * this phone has not signed in answers every http address with a redirect (openNDS: 307) to its sign-in page.
     */
    fun redirect(url: String, location: String?, code: Int): IllegalStateException {
        val from = URI(url)
        val to = try { from.resolve(location.orEmpty().substringBefore('?').substringBefore('#').trim()) } catch (_: Exception) { null }
        val sameHost = to?.host != null && to.host.equals(from.host, ignoreCase = true)
        return when {
            sameHost && from.scheme == "http" && to?.scheme == "https" ->
                IllegalStateException("The server at ${from.host} only accepts secure connections. Enter the address as https://${from.host}")
            from.scheme == "http" && (!sameHost || to?.port != from.port) -> NetworkSignInRequired(
                "The network you are on answered instead of ${from.host} (HTTP $code). This usually means the Wi-Fi or hotspot wants you to " +
                    "sign in first. Open http://neverssl.com in the browser, sign in, then try again. If the server is reached by VPN, also check that NetBird is on.")
            else -> IllegalStateException("The server at ${from.host} sent the app to another page (HTTP $code), so its status could not be read.")
        }
    }

    /** Android only says "Failed to connect to ..." itself; the reason is in an inner error. */
    private fun refused(error: Throwable): Boolean = generateSequence(error) { it.cause }.take(8)
        .flatMap { sequenceOf(it) + it.suppressed.asSequence() }
        .any { it.message.orEmpty().let { text -> text.contains("refused", true) || text.contains("ECONNREFUSED") } }

    /** NetBird addresses are in 100.64.0.0/10: reached by VPN, or through a gateway that is on the VPN. */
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
