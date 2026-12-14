package org.tarasec.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ManagedServerRulesTest {
    private val code = "ABCDEFGH234567AB"
    private val nonce = "00".repeat(16)
    private val pin = "sha256/" + "A".repeat(43) + "="
    private val token = "t".repeat(43)

    @Test fun plainAddressUsesTheStandardPort() {
        for (typed in listOf("100.68.1.2", " 100.68.1.2 ", "http://100.68.1.2", "http://100.68.1.2:8080/", "https://100.68.1.2/"))
            assertEquals(typed, ManagedServerTarget("https://100.68.1.2:8450", ""), ManagedServerRules.target(typed))
        assertEquals("https://192.168.1.5:9000", ManagedServerRules.target("192.168.1.5:9000")?.url)
    }

    @Test fun pastedPairingAddressCarriesTheCode() {
        assertEquals(ManagedServerTarget("https://100.68.1.2:8450", "ABCD-EFGH"),
            ManagedServerRules.target("https://100.68.1.2:8450/pair?code=ABCD-EFGH"))
    }

    @Test fun otherInputIsRefused() {
        for (typed in listOf("", "not an address", "ftp://100.68.1.2", "https://a@100.68.1.2", "https://100.68.1.2/other"))
            assertNull(typed, ManagedServerRules.target(typed))
    }

    @Test fun codeIsAcceptedHoweverItIsTyped() {
        assertEquals(code, ManagedServerRules.code("abcd-efgh 2345-67ab"))
        assertNull(ManagedServerRules.code("ABCD-EFGH"))
    }

    /** The same value is in taransvar tests/managed_server_test.py. */
    @Test fun proofMatchesTheServer() {
        assertEquals("653847145c646522b49f3ddcffad7ce4f5b72bd7d4de49dc8c2863871834bbf6",
            ManagedServerRules.proof(code, "app", nonce, pin))
    }

    @Test fun onlyAServerThatKnowsTheCodeIsAccepted() {
        val reply = JSONObject().put("token", token).put("name", "AI server")
            .put("proof", "981192b58bbacc8882335e977269130c3f5494916c564cf7a12a0b2a60777dd5")
        assertEquals(token, ManagedServerRules.acceptReply(code, nonce, pin, reply))
        assertThrows(IllegalStateException::class.java) { ManagedServerRules.acceptReply("B$code".take(16), nonce, pin, reply) }
        assertThrows(IllegalStateException::class.java) { ManagedServerRules.acceptReply(code, nonce, pin, reply.put("name", "Other")) }
    }
}
