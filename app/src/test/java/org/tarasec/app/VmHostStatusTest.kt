package org.tarasec.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VmHostStatusTest {
    @Test fun readsOnlyVmHostGuestsAndDefaultsToStale() {
        val data = """{"schema":"tarasec.server_status.v1","roles":[
            {"name":"vm-host","checks":[{"guests":[{"name":"audi","state":"running"}]}]},
            {"name":"system","checks":[{"guests":[]}]}
        ]}"""
        val result = requireNotNull(ServerStatusRules.parse(JSONObject(data)))
        assertTrue(result.stale)
        assertEquals(listOf(VmGuest("audi", "running")), result.roles.first().checks.single().guests)
        assertNull(result.roles.last().checks.single().guests)
    }
}
