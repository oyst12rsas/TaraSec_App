package org.tarasec.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun DemoBulkRoutingPanel(baseUrl: String, selectedServiceIp: String) {
    var status by remember(baseUrl) { mutableStateOf<Demo4BulkStatus?>(null) }
    var refresh by remember(baseUrl) { mutableStateOf(0) }
    var loading by remember(baseUrl) { mutableStateOf(true) }

    LaunchedEffect(baseUrl, refresh) {
        loading = true
        status = withContext(Dispatchers.IO) { DemoBulkRoutingClient.status(baseUrl) }
        loading = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Demo 4 policy test", style = MaterialTheme.typography.titleMedium)
        Text(
            "A simulated infection uses TaraSec’s standard device state. The gateway must tag " +
                "the test request and the assessed egress must report the policy decision."
        )

        Text("Routing readiness", style = MaterialTheme.typography.titleSmall)
        val current = status
        val selected = current?.servers?.filter { it.sourceIp == selectedServiceIp }.orEmpty()
        when {
            loading -> Text("Checking this server…")
            current == null || !current.reachable -> Text(
                "Assessment service unavailable. " + current?.message.orEmpty(),
                color = MaterialTheme.colorScheme.error
            )
            selected.isEmpty() -> Text("This server has no traffic-table assessment.")
            selected.size > 1 -> Text(
                "Multiple assessments match this server.",
                color = MaterialTheme.colorScheme.error
            )
            else -> {
                val server = selected.single()
                TaraStatusRow(
                    server.name,
                    if (server.ready) "Routing ready" else "Routing setup incomplete"
                )
                Text(
                    "Assessment v${server.version} · ${server.policyState} · " +
                        "${server.flowCount} observations",
                    style = MaterialTheme.typography.bodySmall
                )
                if (server.missing.isNotEmpty()) {
                    Text(
                        "Still required: " + server.missing.joinToString { readinessLabel(it) },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        Button(
            modifier = Modifier.fillMaxWidth(),
            enabled = !loading,
            onClick = { refresh++ }
        ) { Text("Refresh readiness") }

        Text("Policy evidence", style = MaterialTheme.typography.titleSmall)
        TaraStatusRow("Clean request on the main route", "Unverified")
        TaraStatusRow("Tag on the assessed route", "Unverified")
        TaraStatusRow("Tag-based block at the assessed egress", "Unverified")
        TaraStatusRow("Fresh request after clearing infection", "Unverified")
        Text(
            "This server API reports routing readiness only. Running the policy test from " +
                "this screen requires gateway tag observations and an egress policy event " +
                "matched to the same request.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private fun readinessLabel(code: String): String = when (code) {
    "fresh_assessment" -> "current traffic assessment"
    "local_policy_approval" -> "local approval"
    "customer_vpn" -> "assessed VPN"
    "fail_closed_policy" -> "fail-closed routing"
    "netbird_control_plane" -> "NetBird control plane"
    else -> code.replace('_', ' ')
}
