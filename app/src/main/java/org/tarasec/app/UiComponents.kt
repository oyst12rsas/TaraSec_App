package org.tarasec.app

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun TaraSectionCard(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            content()
        }
    }
}

@Composable
fun TaraStatusRow(label: String, value: String, detail: String? = null) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(value, style = MaterialTheme.typography.labelLarge)
        }
        if (!detail.isNullOrBlank()) {
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun TaraSectionHeading(title: String, explanation: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        if (!explanation.isNullOrBlank()) {
            Text(explanation, style = MaterialTheme.typography.bodySmall)
        }
    }
}

enum class TaraMenuDestination {
    MY_ACCESS,
    MY_UNITS,
    FIND_INTERNET,
    STATUS_UNITS, // Retained for existing intents; accessed inside node management.
    SECURITY_DEMO,
    AI_ASSISTANCE, // Retained for existing intents; accessed inside node management.
    CONTRIBUTE,
    RESEARCH,
    SETUP_HOTSPOTS,
    BOT_SETUP
}

const val UNIT_MANAGEMENT_KEY_EXTRA = "org.tarasec.app.UNIT_MANAGEMENT_KEY"
const val UNIT_MANAGEMENT_REQUEST_EXTRA = "org.tarasec.app.UNIT_MANAGEMENT_REQUEST"
const val UNIT_MANAGEMENT_NAME_EXTRA = "org.tarasec.app.UNIT_MANAGEMENT_NAME"
/** Address of a full TaraSec server to request management of directly, without linking it first. */
const val MANAGEMENT_ADDRESS_EXTRA = "org.tarasec.app.MANAGEMENT_ADDRESS"

const val CONSOLE_DESTINATION_EXTRA = "org.tarasec.app.CONSOLE_DESTINATION"

private val taraMenuItems = listOf(
    TaraMenuDestination.MY_ACCESS to "My access",
    TaraMenuDestination.MY_UNITS to "My units",
    TaraMenuDestination.FIND_INTERNET to "Find Internet access",
    TaraMenuDestination.SECURITY_DEMO to "Security Demo",
    TaraMenuDestination.CONTRIBUTE to "Contribute / TaraSec AI",
    TaraMenuDestination.RESEARCH to "Research",
    TaraMenuDestination.BOT_SETUP to "Setup"
)

@Composable
fun TaraHamburgerMenu(onSelect: (TaraMenuDestination) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Box {
        TextButton(onClick = { expanded = true }) {
            Text("☰", style = MaterialTheme.typography.headlineSmall)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            taraMenuItems.forEach { (destination, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        if (destination == TaraMenuDestination.BOT_SETUP) {
                            context.startActivity(Intent(context, BotSetupActivity::class.java))
                        } else if (destination == TaraMenuDestination.CONTRIBUTE) {
                            context.startActivity(Intent(context, ContributeActivity::class.java))
                        } else {
                            onSelect(destination)
                        }
                    }
                )
            }
            // Only owners who have paired a server get alerts, so only they see the entry.
            if (OwnerAlerts.sources(context).isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text("Alerts") },
                    onClick = {
                        expanded = false
                        context.startActivity(Intent(context, OwnerAlertsActivity::class.java))
                    }
                )
            }
            DropdownMenuItem(
                text = { Text("About Us") },
                onClick = {
                    expanded = false
                    context.startActivity(Intent(context, AboutUsActivity::class.java))
                }
            )
        }
    }
}
