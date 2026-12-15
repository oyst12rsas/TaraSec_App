package org.tarasec.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagedServerOperationsTest {
    private val reply = """{"schema":"tarasec.server_operations.v1","mode":"approve","stale":false,"allowed_key":null,
        "cases":[{"key":"service:a.service","title":"Service a.service has failed","detail":"d","status":"open","needs_person":false,
          "suggestions":["Restart a.service"],"attempts":[{"at":5,"title":"Restart a.service","outcome":"failed","exit_code":1}]},
          {"key":"check:system.disk","title":"Server: Disk","detail":"","status":"solved","needs_person":false,"suggestions":[],"attempts":[]}],
        "asks":[{"id":"i","key":"service:a.service","title":"Restart a.service","argv":["/usr/bin/systemctl","restart","a.service"],
          "effect":"e","created":1,"expires":2}]}"""

    /** The same values are in taransvar tests/server_operations_test.py. */
    @Test fun hashAndKeyCodeMatchTheServer() {
        assertEquals("a81bd71229f6f6dc7bda3772cc4ad20d8ead6040d2c49d52ca4d5a91356875fa",
            ServerOperationsRules.argvHash(listOf("/usr/bin/systemctl", "restart", "æ.service")))
        val head = "3059301306072a8648ce3d020106082a8648ce3d03010703420004".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals("AEY5-3KLF-J7XY-NVLY", ServerOperationsRules.keyCode(head + ByteArray(64) { it.toByte() }))
    }

    @Test fun parsesCasesAndQuestions() {
        val result = ServerOperationsRules.parse(JSONObject(reply))!!
        assertNull(result.allowedKey)
        assertEquals(listOf(false, true), result.cases.map { it.solved })
        assertEquals("Restart a.service: did not work", ServerOperationsRules.outcome(result.cases[0].lastAttempt!!))
        assertEquals(listOf("/usr/bin/systemctl", "restart", "a.service"), result.asks.single().argv)
        assertEquals("AB", ServerOperationsRules.parse(JSONObject(reply).put("allowed_key", "AB"))!!.allowedKey)
    }

    @Test fun otherRepliesAreRefused() {
        assertNull(ServerOperationsRules.parse(JSONObject("{}")))
        assertNull(ServerOperationsRules.parse(JSONObject(reply).put("asks", org.json.JSONArray("[{}]"))))
    }

    @Test fun everyPartOfAnAnswerIsSigned() {
        val ask = ServerOperationsRules.parse(JSONObject(reply))!!.asks.single()
        val text = ServerOperationsRules.decisionText("pin", ask, "run")
        assertTrue(text.startsWith("tarasec-decision-v1\npin\ni\n") && text.endsWith("\nrun"))
        assertFalse(text == ServerOperationsRules.decisionText("pin", ask.copy(argv = listOf("/usr/bin/systemctl", "restart a.service")), "run"))
    }

    @Test fun argumentsWithSpacesAreShownAsOne() {
        assertEquals("/bin/x 'a b' c", ServerOperationsRules.commandText(listOf("/bin/x", "a b", "c")))
    }
}
