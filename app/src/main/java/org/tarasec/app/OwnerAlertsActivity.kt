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
import androidx.compose.material3.OutlinedTextField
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
    /** Open reply dialog: the source, the alert id (0 = new message) and the alert title. */
    private var replying by mutableStateOf<Triple<AlertSource, Long, String>?>(null)
    private var replyText by mutableStateOf("")
    private var sending by mutableStateOf(false)

    private val askNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) status = "Notifications are off, so alerts will make no sound. Turn them on in Android settings."
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OwnerAlerts.ensureChannel(this)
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
            runOnUiThread {
                status = lines.joinToString("\n").ifEmpty { "No alert sources yet." }
                version++
            }
        }
    }

    private fun send(source: AlertSource, alertId: Long, text: String) {
        sending = true
        thread(name = "owner-alerts-reply") {
            val error = OwnerAlerts.reply(applicationContext, source, alertId, text)
            runOnUiThread {
                sending = false
                if (error == null) {
                    replying = null
                    replyText = ""
                    status = "Sent to ${source.name}. The answer comes here as a new alert, usually within a few minutes."
                } else {
                    status = "Not sent: $error"
                }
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
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { checkNow() }, enabled = sources.isNotEmpty()) { Text("Check now") }
            }
            if (sources.isEmpty()) {
                Text("No sources yet. On the phone, open the server's dashboard pairing page " +
                    "(for the AI server: /dashboard/pair) and tap \"Open in TaraSec app\".")
            }
            sources.forEach { source ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(source.name, style = MaterialTheme.typography.titleMedium)
                        Text(source.url, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { replying = Triple(source, 0L, "") }) { Text("Message") }
                            OutlinedButton(onClick = { OwnerAlerts.remove(this@OwnerAlertsActivity, source); version++ }) {
                                Text("Remove")
                            }
                        }
                    }
                }
            }
            if (history.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Recent", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { OwnerAlerts.clearHistory(this@OwnerAlertsActivity); version++ }) { Text("Clear all") }
                }
            }
            history.forEach { alert ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        val label = when (alert.level) { "action" -> "Action needed"; "upgrade" -> "Upgrade"; else -> "Info" }
                        Text("$label · ${alert.source} · ${alert.time}", style = MaterialTheme.typography.labelSmall)
                        Text(alert.title, style = MaterialTheme.typography.titleSmall)
                        Text(alert.text, style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val source = OwnerAlerts.sourceOf(this@OwnerAlertsActivity, alert)
                            if (source != null) {
                                TextButton(onClick = { replying = Triple(source, alert.id, alert.title) }) { Text("Reply") }
                            }
                            TextButton(onClick = { OwnerAlerts.dismiss(this@OwnerAlertsActivity, alert); version++ }) { Text("Remove") }
                        }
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
        replying?.let { (source, alertId, title) ->
            AlertDialog(
                onDismissRequest = { if (!sending) replying = null },
                title = { Text(if (alertId == 0L) "Message to ${source.name}" else "Reply: $title") },
                text = {
                    OutlinedTextField(value = replyText, onValueChange = { replyText = it.take(OwnerAlertRules.MAX_REPLY_CHARS) },
                        modifier = Modifier.fillMaxWidth(), minLines = 3, enabled = !sending,
                        placeholder = { Text("Write to Claude on ${source.name}") })
                },
                confirmButton = {
                    TextButton(onClick = { send(source, alertId, replyText) }, enabled = !sending && replyText.isNotBlank()) {
                        Text(if (sending) "Sending…" else "Send")
                    }
                },
                dismissButton = { TextButton(onClick = { replying = null }, enabled = !sending) { Text("Cancel") } })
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
