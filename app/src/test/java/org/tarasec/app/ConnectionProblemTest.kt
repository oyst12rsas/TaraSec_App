package org.tarasec.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException

class ConnectionProblemTest {
    private val server = "http://100.68.1.2:8080"
    private val timeout = SocketTimeoutException("timeout")

    private fun explain(e: Throwable, url: String = server, online: Boolean = true, vpn: Boolean = true) =
        ConnectionProblem.explain(e, url, online, vpn).orEmpty()

    @Test fun noAnswerWithoutVpnNamesBothWaysToConnect() {
        for (e in listOf(timeout, ConnectException("failed to connect"))) {
            val text = explain(e, vpn = false)
            assertTrue(text, text.contains("NetBird (VPN) is off") && text.contains("gateway or hotspot"))
        }
    }

    @Test fun vpnIsNotBlamedWhenTheServerWasReachedThroughAGateway() {
        assertFalse(explain(ConnectException("Connection refused"), vpn = false).contains("VPN"))
    }

    @Test fun vpnIsNotBlamedWhenItIsOnOrNotNeeded() {
        assertTrue(explain(timeout).contains("VPN is on"))
        assertFalse(explain(timeout, "http://192.168.1.1:8080", vpn = false).contains("VPN is"))
    }

    @Test fun refusedMeansReachable() {
        assertTrue(explain(ConnectException("Connection refused")).contains("reachable"))
    }

    /** The shape Android's HTTP client gives: the reason is only in the cause. */
    @Test fun refusedIsFoundInsideAndroidsError() {
        val error = ConnectException("Failed to connect to /100.68.1.2:80")
        error.initCause(ConnectException("failed to connect to /100.68.1.2 (port 80): connect failed: ECONNREFUSED (Connection refused)"))
        assertTrue(explain(error).contains("reachable"))
        assertTrue(explain(ConnectException("Failed to connect to /100.68.1.2:80")).contains("No answer"))
    }

    @Test fun offline() = assertEquals("This phone has no network connection.", explain(timeout, online = false, vpn = false))

    @Test fun serverRepliesKeepTheirOwnMessage() {
        assertNull(ConnectionProblem.explain(IllegalStateException("manager_not_approved"), server, true, false))
    }

    @Test fun netBirdAddresses() {
        for (host in listOf("100.64.0.1", "100.127.255.1", "flowise.netbird.selfhosted")) assertTrue(host, ConnectionProblem.isVpnAddress(host))
        for (host in listOf("100.63.0.1", "100.128.0.1", "10.0.0.1", "tarasec.org", "")) assertFalse(host, ConnectionProblem.isVpnAddress(host))
    }

    @Test fun hotspotSignInPageIsNotBlamedOnTheServer() {
        val url = "http://100.68.1.2/script/unitGatewayLink.php"
        for (to in listOf("http://192.168.50.1:2050/opennds_preauth/?fas=abc", "http://status.client/", "https://login.example/", null)) {
            val e = ConnectionProblem.redirect(url, to, 307)
            assertEquals("$to", to != null, e is NetworkSignInRequired)
        }
        // The hotspot's own address was entered.
        assertTrue(ConnectionProblem.redirect("http://192.168.50.1/script/unitGatewayLink.php", "http://192.168.50.1:2050/x", 307) is NetworkSignInRequired)
    }

    @Test fun serverThatRequiresHttpsSaysSo() {
        val e = ConnectionProblem.redirect("http://100.68.1.2/script/x.php", "https://100.68.1.2/script/x.php", 301)
        assertFalse(e is NetworkSignInRequired)
        assertTrue(e.message.orEmpty().contains("https://100.68.1.2"))
    }
}
