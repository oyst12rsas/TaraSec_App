package org.tarasec.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/**
 * Lists owner alerts and their sources. Also receives tarasec://notifications/pair links;
 * a link is only saved after the owner confirms it, because any web page can open one.
 */
class OwnerAlertsActivity : ComponentActivity() {
    private var pending by mutableStateOf<AlertPairing?>(null)
    private var invalidLink by mutableStateOf(false)
    private var status by mutableStateOf("")
    private var version by mutableStateOf(0)
    private var servers by mutableStateOf<Map<String, ServerStatus>>(emptyMap())

    private val askNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) status = "Notifications are off, so alerts will make no sound. Turn them on in Android settings."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OwnerAlerts.ensureChannel(this)
        OwnerAlerts.ensureScheduled(this)
        // A recreated activity (rotation, permission prompt, process restore) still carries the
        // original pairing link; handling it again would ask to add the same source a second time.
        if (savedInstanceState == null) handle(intent)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val link = intent?.data?.toString() ?: return
        intent.data = null  // consumed: never offer the same link twice
        val pairing = OwnerAlertRules.parsePairLink(link)
        invalidLink = pairing == null
        if (pairing != null && OwnerAlerts.isPaired(this, pairing)) {
            // Re-adding would also reset the read position and skip unread alerts.
            status = "Already receiving alerts from ${pairing.source.name}."
            return
        }
        pending = pairing
    }

    private fun confirm(pairing: AlertPairing) {
        OwnerAlerts.add(this, pairing)
        pending = null
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        checkNow()
    }

    private fun checkNow() {
        status = "Checking…"
        thread(name = "owner-alerts-now") {
            val lines = OwnerAlerts.checkAll(applicationContext)
            val found = OwnerAlerts.sources(applicationContext).mapNotNull { source ->
                OwnerAlerts.serverStatus(applicationContext, source)?.let { source.url to it }
            }.toMap()
            runOnUiThread {
                servers = found
                status = lines.joinToString("\n").ifEmpty { "No alert sources yet." }
                version++
            }
        }
    }

    @Composable
    private fun Screen() {
        @Suppress("UNUSED_EXPRESSION") version // recompose after checks
        val sources = OwnerAlerts.sources(this)
        val history = OwnerAlerts.history(this)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Alerts", style = MaterialTheme.typography.headlineSmall)
            Text("Your TaraSec servers tell you here when you need to do something. The app checks every 15 minutes " +
                "and plays a sound for new messages.", style = MaterialTheme.typography.bodyMedium)
            if (sources.isNotEmpty()) AlertReadiness()
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { checkNow() }, enabled = sources.isNotEmpty()) { Text("Check now") }
            }
            if (sources.isEmpty()) {
                Text("No sources yet. Add a server under My units, and its warnings come here by themselves.")
            }
            sources.forEach { source ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(source.name, style = MaterialTheme.typography.titleMedium)
                        Text(source.url, style = MaterialTheme.typography.bodySmall)
                        servers[source.url]?.let { ServerStatusSummary(it) }
                        if (source.managed) Text("Connected under My units", style = MaterialTheme.typography.bodySmall)
                        else OutlinedButton(onClick = { OwnerAlerts.remove(this@OwnerAlertsActivity, source); version++ }) {
                            Text("Remove")
                        }
                    }
                }
            }
            if (history.isNotEmpty()) Text("Recent", style = MaterialTheme.typography.titleMedium)
            history.forEach { alert ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        val label = when (alert.level) { "action" -> "Action needed"; "upgrade" -> "Upgrade"; else -> "Info" }
                        Text("$label · ${alert.source} · ${alert.time}", style = MaterialTheme.typography.labelSmall)
                        Text(alert.title, style = MaterialTheme.typography.titleSmall)
                        Text(alert.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        pending?.let { pairing ->
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text("Add alert source?") },
                text = { Text("Receive alerts from \"${pairing.source.name}\" at ${pairing.source.url}. " +
                    "Only accept this if you just created the link on your own server's dashboard.") },
                confirmButton = { TextButton(onClick = { confirm(pairing) }) { Text("Add") } },
                dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } })
        }
        if (invalidLink) {
            AlertDialog(
                onDismissRequest = { invalidLink = false },
                title = { Text("Link not accepted") },
                text = { Text("This alert pairing link is not valid. Create a new one on the server's dashboard.") },
                confirmButton = { TextButton(onClick = { invalidLink = false }) { Text("OK") } })
        }
    }
}
