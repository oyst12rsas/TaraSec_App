package org.tarasec.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DemoNetworkPathTest {
    private val wifi = DemoNetworkLink(
        1L, true, false, "wlan0", listOf("192.168.50.10/24"),
        listOf("0.0.0.0/0 -> 192.168.50.1")
    )
    private val vpn = DemoNetworkLink(
        3L, false, true, "tun0", listOf("10.100.0.150/32"),
        listOf("100.68.0.0/16")
    )
    private val hotspot = DemoNetworkPath(1L, listOf(wifi), "http://192.168.50.1:8080")

    @Test
    fun switchingWifiWithSameLanGatewayInvalidatesPath() {
        val ordinaryWifi = hotspot.copy(defaultNetworkHandle = 2L, links = listOf(wifi.copy(handle = 2L)))
        assertNotEquals(hotspot, ordinaryWifi)
    }

    @Test
    fun enablingAndDisablingWireGuardInvalidatesPath() {
        val withVpn = hotspot.copy(defaultNetworkHandle = 3L, links = listOf(wifi, vpn))
        assertNotEquals(hotspot, withVpn)
        assertNotEquals(withVpn, hotspot)
    }

    @Test
    fun vpnRouteChangeOnSameNetworkInvalidatesPath() {
        val withVpn = hotspot.copy(defaultNetworkHandle = 3L, links = listOf(wifi, vpn))
        val changed = withVpn.copy(links = listOf(wifi, vpn.copy(routes = listOf("100.68.149.164/32"))))
        assertNotEquals(withVpn, changed)
    }

    @Test
    fun switchingToMobileDataInvalidatesPath() {
        val mobile = DemoNetworkLink(4L, false, false, "rmnet0", listOf("10.1.2.3/32"), emptyList())
        assertNotEquals(hotspot, DemoNetworkPath(4L, listOf(mobile), null))
    }

    @Test
    fun repeatedEquivalentCallbacksDoNotInvalidatePath() {
        assertEquals(hotspot, hotspot.copy(links = listOf(wifi.copy())))
    }
}
