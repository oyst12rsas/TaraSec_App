package org.tarasec.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusDotRulesTest {
    private fun status(json: String) = JSONObject(json)

    @Test fun jsonNullIsAMissingNumberNotARedDot() {
        val j = status("""{"dmesg":null,"trfc":"x","usr":2}""")
        assertNull(StatusDotRules.number(j, "dmesg"))
        assertNull(StatusDotRules.number(j, "trfc"))
        assertNull(StatusDotRules.number(j, "absent"))
        assertEquals(2.0, StatusDotRules.number(j, "usr")!!, 0.0)
        assertEquals(DotState.YELLOW, StatusDotRules.intervalDot(StatusDotRules.number(j, "dmesg"), 60.0, 130.0))
    }

    @Test fun kernelLogFollowsCollectionNotEventAge() {
        assertEquals(StatusRow(DotState.GREEN, "collection running; no kernel event recorded"),
            StatusDotRules.kernelLog(status("""{"dmesg":null,"dmesgOk":1}""")))
        assertEquals(StatusRow(DotState.GREEN, "collection running; last kernel event 581 seconds ago"),
            StatusDotRules.kernelLog(status("""{"dmesg":581,"dmesgOk":1}""")))
        assertEquals(DotState.RED, StatusDotRules.kernelLog(status("""{"dmesg":1,"dmesgOk":0}""")).state)
        assertEquals(DotState.YELLOW, StatusDotRules.kernelLog(status("""{"dmesg":1}""")).state)
    }

    @Test fun gatewayForwardingToMainDbIsGreen() {
        val row = StatusDotRules.systemLogging(status(
            """{"rsyslog":"log:1,log4:1,log6:1,rsyslog:active,setup:@100.68.126.0^100.68.126.0^100.68.126.0"}"""))
        assertEquals(StatusRow(DotState.GREEN, "forwarding to 100.68.126.0; firewall logging on"), row)
    }

    @Test fun ordinaryNodeWithoutLogRuleIsGreen() {
        assertEquals(StatusRow(DotState.GREEN, "forwarding to 100.68.126.0"),
            StatusDotRules.systemLogging(status("""{"rsyslog":"log:n/a,rsyslog:active,setup:100.68.126.0"}""")))
    }

    @Test fun globalDbServerDoesNotForward() {
        assertEquals(DotState.GREEN,
            StatusDotRules.systemLogging(status("""{"rsyslog":"log:n/a,rsyslog:n/a,setup:"}""")).state)
    }

    @Test fun problemsAreWarningsLikeGatekeeper() {
        fun dot(v: String) = StatusDotRules.systemLogging(status("""{"rsyslog":"$v"}""")).state
        assertEquals(DotState.YELLOW, dot("log:0,log4:1,log6:0,rsyslog:active,setup:100.68.126.0"))
        assertEquals(DotState.YELLOW, dot("log:1,rsyslog:inactive,setup:100.68.126.0"))
        assertEquals(DotState.YELLOW, dot("log:1,rsyslog:active,setup:"))
        assertEquals(DotState.YELLOW, dot("log:1,rsyslog:active,setup:10.0.0.9"))
        assertEquals(DotState.YELLOW, StatusDotRules.systemLogging(status("""{"rsyslog":null}""")).state)
    }
}
