package org.tarasec.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Demo1RouteTest {
    private val vpn = Demo1Route.PhonePath(vpnActive = true, mobileDataDefault = false)
    private val plain = Demo1Route.PhonePath(vpnActive = false, mobileDataDefault = false)

    @Test
    fun sameGatewayNameMeansThroughHotspot() {
        assertEquals(Demo1Route.Verdict.THROUGH_HOTSPOT, Demo1Route.verdict("student", "Student"))
    }

    @Test
    fun differentGatewayMeansBypass() {
        assertEquals(Demo1Route.Verdict.BYPASSES_HOTSPOT, Demo1Route.verdict("student", "wt-gw1"))
    }

    @Test
    fun missingNamesAreUnverified() {
        assertEquals(Demo1Route.Verdict.UNVERIFIED, Demo1Route.verdict("student", null))
        assertEquals(Demo1Route.Verdict.UNVERIFIED, Demo1Route.verdict("", "wt-gw1"))
    }

    @Test
    fun bypassWarningNamesGatewayAndVpn() {
        val text = Demo1Route.warning(Demo1Route.Verdict.BYPASSES_HOTSPOT, vpn, "student", "100.68.165.190", "wt-gw1")!!
        assertTrue(text.contains("wt-gw1"))
        assertTrue(text.contains("100.68.165.190"))
        assertTrue(text.contains("VPN"))
    }

    @Test
    fun unverifiedWarnsOnlyWithVpnOrMobileData() {
        assertNull(Demo1Route.warning(Demo1Route.Verdict.UNVERIFIED, plain, "student", "", null))
        assertTrue(Demo1Route.warning(Demo1Route.Verdict.UNVERIFIED, vpn, "student", "", null)!!.contains("VPN"))
        val mobile = Demo1Route.PhonePath(vpnActive = false, mobileDataDefault = true)
        assertTrue(Demo1Route.warning(Demo1Route.Verdict.UNVERIFIED, mobile, "student", "", null)!!.contains("mobile data"))
    }

    @Test
    fun noWarningThroughHotspot() {
        assertNull(Demo1Route.warning(Demo1Route.Verdict.THROUGH_HOTSPOT, vpn, "student", "100.68.1.2", "student"))
    }
}
