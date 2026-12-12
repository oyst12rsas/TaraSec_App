package org.tarasec.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiServerStatusTest {
    private val sample = """
        {"ai": {"ok": true, "ageSeconds": 30, "stale": false,
          "dispatcher": {"state": "ok", "version": "1.4.2"},
          "queue": {"depth": 3, "running": 1, "oldestWaitSeconds": 12.5},
          "models": [{"id": "gemma3:4b", "state": "online", "loaded": true, "contextTokens": 32768, "etaSeconds": null}],
          "lanes": [{"name": "operations", "state": "enabled", "model": "gemma3:4b", "contextTokens": 32768,
                     "calls24h": 90, "failed24h": 2, "cutPrompts24h": 0, "escalated24h": 7,
                     "medianSeconds": 5.0, "p95Seconds": 14.2},
                    {"name": "global_security", "state": "disabled", "calls24h": null}],
          "host": {"cpuPercent": 37.5, "load": [1.2, null, 0.7], "memUsedMb": 9000, "memTotalMb": 32000},
          "gpus": [{"name": "RTX 3060", "utilPercent": 81, "vramUsedMb": 9800, "vramTotalMb": 12288, "powerW": 120.4, "tempC": 66}]}}
    """.trimIndent()

    private fun parse(json: String) = AiServerStatusRules.parse(JSONObject(json))!!

    @Test
    fun ordinaryNodeHasNoAiCard() {
        assertNull(AiServerStatusRules.parse(JSONObject("""{"name": "Gateway", "status": {}}""")))
        assertNull(AiServerStatusRules.parse(null))
    }

    @Test
    fun parsesSnapshot() {
        val s = parse(sample)
        assertTrue(s.ok)
        assertEquals("1.4.2", s.dispatcherVersion)
        assertEquals(3L, s.queueDepth)
        assertEquals("gemma3:4b", s.models.single().id)
        assertEquals(true, s.models.single().loaded)
        assertEquals(2, s.lanes.size)
        assertEquals(12288L, s.gpus.single().vramTotalMb)
        assertEquals(AiHealth.GREEN, AiServerStatusRules.health(s))
    }

    @Test
    fun missingValuesStayUnknown() {
        val s = parse(sample)
        assertNull(s.lanes[1].calls24h)
        assertNull(s.load[1])
        assertEquals("—", AiServerStatusRules.show(s.lanes[1].calls24h))
        assertEquals("—", AiServerStatusRules.show(null, " s"))
        assertEquals("0", AiServerStatusRules.show(0L))
        assertEquals("5 s", AiServerStatusRules.show(5.0, " s"))
        assertEquals("14.2 s", AiServerStatusRules.show(14.2, " s"))
    }

    @Test
    fun brokenSnapshotIsRed() {
        val s = parse("""{"ai": {"ok": false, "error": "ai_status_too_large"}}""")
        assertFalse(s.ok)
        assertEquals("ai_status_too_large", s.error)
        assertEquals(AiHealth.RED, AiServerStatusRules.health(s))
        assertEquals("the AI status file is too large", AiServerStatusRules.errorText(s.error))
    }

    @Test
    fun healthReflectsProblems() {
        val base = parse(sample)
        assertEquals(AiHealth.YELLOW, AiServerStatusRules.health(base.copy(stale = true)))
        assertEquals(AiHealth.RED, AiServerStatusRules.health(base.copy(dispatcherState = "down")))
        assertEquals(AiHealth.YELLOW, AiServerStatusRules.health(base.copy(dispatcherState = "degraded")))
        assertEquals(AiHealth.RED, AiServerStatusRules.health(base.copy(lanes = base.lanes.map { it.copy(state = "failing") })))
        assertEquals(AiHealth.YELLOW, AiServerStatusRules.health(base.copy(models = base.models.map { it.copy(state = "offline") })))
        assertEquals(AiHealth.YELLOW, AiServerStatusRules.health(base.copy(lanes = base.lanes.map { it.copy(cutPrompts24h = 1) })))
        assertEquals(AiHealth.YELLOW, AiServerStatusRules.health(base.copy(gpus = base.gpus.map { it.copy(tempC = 90.0) })))
    }

    @Test
    fun ignoresEntriesWithoutNames() {
        val s = parse("""{"ai": {"ok": true, "models": [{"state": "online"}], "lanes": [{"state": "enabled"}]}}""")
        assertTrue(s.models.isEmpty())
        assertTrue(s.lanes.isEmpty())
        assertEquals("unknown", s.dispatcherState)
    }
}
