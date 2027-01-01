package org.tarasec.app

import org.junit.Assert.*
import org.junit.Test

class OwnerAlertRulesTest {
    private val pin = "sha256/" + "A".repeat(43) + "="
    private val token = "t".repeat(43)
    private fun link(url: String = "https://100.68.1.2:8443/notifications", t: String = token, p: String = pin,
                     extra: String = "&name=flowise") =
        "tarasec://notifications/pair?url=" + java.net.URLEncoder.encode(url, "UTF-8") +
            "&token=$t&pin=" + java.net.URLEncoder.encode(p, "UTF-8") + extra

    @Test fun acceptsServerPairLink() {
        val pairing = OwnerAlertRules.parsePairLink(link())!!
        assertEquals("flowise", pairing.source.name)
        assertEquals("https://100.68.1.2:8443/notifications", pairing.source.url)
        assertEquals(pin, pairing.source.pin)
        assertEquals(token, pairing.token)
    }

    @Test fun rejectsUnsafeOrMalformedLinks() {
        for (bad in listOf(
            link(url = "http://100.68.1.2:8443/notifications"),          // not HTTPS
            link(url = "https://user@host/notifications"),               // credentials in URL
            link(url = "https://host/other"),                            // wrong path
            link(url = "https://host/notifications?x=1"),                // query
            link(t = "short"),                                           // weak token
            link(p = "sha1/abc"),                                        // wrong pin format
            link().replace("tarasec://notifications/pair", "tarasec://identity/pair"),
            "https://example.com/pair", "not a link"
        )) assertNull(bad, OwnerAlertRules.parsePairLink(bad))
    }

    @Test fun invalidNameFallsBackToHost() {
        assertEquals("host", OwnerAlertRules.parsePairLink(link(url = "https://host/notifications", extra = "&name=%3Cscript%3E"))!!.source.name)
    }

    @Test fun pinMatchesServerFormat() {
        // Same as Python: "sha256/" + base64(sha256(der))
        assertEquals("sha256/ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=", OwnerAlertRules.pinOf("abc".toByteArray()))
    }

    @Test fun serversFromMyUnitsAreSourcesWithoutPairingAgain() {
        val paired = AlertSource("old", "https://100.68.1.2:8450/notifications", pin, lastId = 9)
        val both = ManagedServer("https://100.68.1.2:8450", "same server", pin)
        val known = ManagedServer("https://100.68.1.3:8450", "mail", pin)
        val new = ManagedServer("https://100.68.1.4:8450", "ai", pin)
        val all = OwnerAlertRules.allSources(listOf(paired), listOf(both, known, new),
            mapOf("https://100.68.1.3:8450/notifications" to 7L))
        assertEquals(listOf("old", "mail", "ai"), all.map { it.name })      // checked once when connected both ways
        assertEquals(listOf(9L, 7L, -1L), all.map { it.lastId })            // a new one starts at its newest alert
        assertEquals(listOf(false, true, true), all.map { it.managed })
        assertEquals("https://100.68.1.4:8450/notifications", all[2].url)
    }

    @Test fun onlyNewerAlertsInOrder() {
        val source = AlertSource("flowise", "https://h/notifications", pin, lastId = 5)
        val items = listOf(7L, 5L, 6L, 3L).map { OwnerAlert(it, "", "action", "t$it", "") }
        val (fresh, position) = OwnerAlertRules.newAlerts(source, items, latest = 7)
        assertEquals(listOf(6L, 7L), fresh.map { it.id })
        assertEquals(7L, position)
    }
}
