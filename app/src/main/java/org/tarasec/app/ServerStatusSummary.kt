package org.tarasec.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/** Status of a special managed server (taransvar docs/MANAGED_SERVER.md), format tarasec.server_status.v1. */
data class ServerCheck(val title: String, val state: String, val detail: String)

data class ServerRole(val title: String, val checks: List<ServerCheck>)

data class ServerStatus(val state: String, val stale: Boolean, val ageSeconds: Long, val roles: List<ServerRole>)

/** Pure logic, unit tested without Android. */
object ServerStatusRules {
    private val STATES = setOf("ok", "warn", "fail", "unknown")

    private fun state(o: JSONObject) = o.optString("state").takeIf { it in STATES } ?: "unknown"

    private fun objects(array: JSONArray?, limit: Int): List<JSONObject> =
        if (array == null) emptyList() else (0 until minOf(array.length(), limit)).mapNotNull { array.optJSONObject(it) }

    /** Null if the reply is not a status in the known format. */
    fun parse(json: JSONObject): ServerStatus? {
        if (json.optString("schema") != "tarasec.server_status.v1") return null
        val roles = objects(json.optJSONArray("roles"), 20).map { role ->
            ServerRole(role.optString("title").take(60), objects(role.optJSONArray("checks"), 40).map {
                ServerCheck(it.optString("title").take(60), state(it), it.optString("detail").take(200))
            })
        }
        // A missing "stale" is treated as stale: old results must not look current.
        return ServerStatus(state(json), json.optBoolean("stale", true), json.optLong("age_seconds", 0), roles)
    }

    fun label(state: String): String = when (state) {
        "ok" -> "OK"
        "warn" -> "Check"
        "fail" -> "Failed"
        else -> "Unknown"
    }

    fun headline(status: ServerStatus): String =
        if (status.stale) "Status is out of date: the checks stopped ${status.ageSeconds / 60} min ago"
        else "Status: ${label(status.state)}"
}

private fun stateColor(state: String, stale: Boolean): Color = when {
    stale -> Color(0xFF757575)
    state == "ok" -> Color(0xFF2E7D32)
    state == "warn" -> Color(0xFFB26A00)
    state == "fail" -> Color(0xFFC62828)
    else -> Color(0xFF757575)
}

@Composable
fun ServerStatusSummary(status: ServerStatus) {
    Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(ServerStatusRules.headline(status), style = MaterialTheme.typography.titleSmall,
            color = stateColor(status.state, status.stale))
        status.roles.forEach { role ->
            Text(role.title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 6.dp))
            role.checks.forEach { check ->
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(color = stateColor(check.state, status.stale))) {
                        append("● ${ServerStatusRules.label(check.state)}")
                    }
                    append("  ${check.title}: ${check.detail}")
                }, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
