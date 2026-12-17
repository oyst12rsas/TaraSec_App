package org.tarasec.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerStatusRulesTest {
    private val reply = """{"schema":"tarasec.server_status.v1","name":"box","state":"fail","stale":false,"age_seconds":20,
        "roles":[{"title":"Mail server","checks":[
          {"title":"SMTP","state":"fail","detail":"no answer"},{"title":"Queue","state":"odd","detail":"empty"}]}]}"""

    @Test fun readsRolesAndChecks() {
        val status = ServerStatusRules.parse(JSONObject(reply))!!
        assertEquals("Status: Failed", ServerStatusRules.headline(status))
        assertEquals("Mail server", status.roles.single().title)
        assertEquals(listOf("fail", "unknown"), status.roles.single().checks.map { it.state })
    }

    @Test fun oldOrUndatedResultsAreNotShownAsCurrent() {
        val status = ServerStatusRules.parse(JSONObject(reply).put("state", "ok").put("stale", true).put("age_seconds", 1200))!!
        assertTrue(ServerStatusRules.headline(status).contains("20 min ago"))
        assertTrue(ServerStatusRules.parse(JSONObject("""{"schema":"tarasec.server_status.v1"}"""))!!.stale)
    }

    @Test fun okLinesAreHiddenExceptThoseMarkedAlways() {
        val status = ServerStatusRules.parse(JSONObject("""{"schema":"tarasec.server_status.v1","state":"warn","stale":false,
            "roles":[{"title":"AI dispatcher","checks":[
              {"title":"Dispatcher","state":"ok","detail":"active"},
              {"title":"AI requests","state":"ok","detail":"2,205 in 24 h","always":true},
              {"title":"AI answer quality","state":"warn","detail":"96% without an issue","always":true}]},
             {"title":"Server","checks":[{"title":"Disk","state":"ok","detail":"40%"}]}]}"""))!!
        val shown = ServerStatusRules.shown(status)
        assertEquals(listOf("AI dispatcher"), shown.map { it.title })
        assertEquals(listOf("AI requests", "AI answer quality"), shown.single().checks.map { it.title })
        assertEquals(2, ServerStatusRules.hiddenOk(status))
        // Out of date: nothing is known to be ok, so everything is shown.
        assertEquals(4, ServerStatusRules.shown(status.copy(stale = true)).sumOf { it.checks.size })
    }

    @Test fun refusesOtherFormats() {
        assertNull(ServerStatusRules.parse(JSONObject("""{"items":[],"latest":3}""")))
    }
}
