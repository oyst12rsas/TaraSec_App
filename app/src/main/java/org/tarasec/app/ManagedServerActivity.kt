package org.tarasec.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val MANAGED_SERVER_URL_EXTRA = "org.tarasec.app.MANAGED_SERVER_URL"

/** Management of one special server: its roles and checks, its name, and this phone's access. */
class ManagedServerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val server = ManagedServers.load(this).firstOrNull { it.url == intent.getStringExtra(MANAGED_SERVER_URL_EXTRA) }
        if (server == null) { finish(); return }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Screen(server) } } }
    }

    @Composable
    private fun Screen(server: ManagedServer) {
        var name by remember { mutableStateOf(server.name) }
        var status by remember { mutableStateOf<ServerStatus?>(null) }
        var problem by remember { mutableStateOf("") }
        var checking by remember { mutableStateOf(false) }
        var run by remember { mutableStateOf(0) }
        var newName by remember { mutableStateOf<String?>(null) }
        var removing by remember { mutableStateOf(false) }

        var operations by remember { mutableStateOf<ServerOperations?>(null) }
        var operationsProblem by remember { mutableStateOf("") }
        var keyCode by remember { mutableStateOf("") }
        var answered by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
        var sending by remember { mutableStateOf(false) }
        var testing by remember { mutableStateOf(false) }
        var testResult by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()

        LaunchedEffect(run) {
            checking = true
            val result = withContext(Dispatchers.IO) { runCatching { ManagedServers.status(applicationContext, server) } }
            status = result.getOrNull()     // an old result must not look current after a failure
            problem = result.exceptionOrNull()?.let { it.message ?: "The status is unknown." }.orEmpty()
            if (result.isSuccess) {
                val found = withContext(Dispatchers.IO) {
                    runCatching {
                        ManagedServers.operations(applicationContext, server) to
                            ServerOperationsRules.keyCode(ServerApprovalKey.public(server.url))
                    }
                }
                operations = found.getOrNull()?.first
                keyCode = found.getOrNull()?.second.orEmpty()
                operationsProblem = found.exceptionOrNull()?.let { it.message ?: "The problems are unknown." }
                    ?: if (operations == null) "This server needs an upgrade before it can suggest repairs." else ""
            } else { operations = null; operationsProblem = "" }
            checking = false
        }

        fun decide(ask: ServerAsk, choice: String) {
            if (sending) return
            sending = true
            operationsProblem = ""
            scope.launch {
                val sent = withContext(Dispatchers.IO) { runCatching { ManagedServers.decide(applicationContext, server, ask, choice) } }
                if (sent.isSuccess) answered = answered + (ask.id to choice)
                else operationsProblem = sent.exceptionOrNull()?.message ?: "The answer was not sent."
                sending = false
            }
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(name, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { finish() }) { Text("Back") }
            }
            Text(server.url, style = MaterialTheme.typography.bodySmall)
            if (checking) Text("Checking…")
            if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error)
            status?.let { snapshot ->
                ServerStatusSummary(snapshot)
                snapshot.roles.flatMap { it.checks }.firstNotNullOfOrNull { it.guests }?.let {
                    VmHostPanel(it, snapshot.stale, snapshot.ageSeconds)
                }
            }
            operations?.let { ServerOperationsPanel(it, keyCode, answered, sending || checking, ::decide) }
            if (operationsProblem.isNotEmpty()) Text(operationsProblem, color = MaterialTheme.colorScheme.error)
            Button(enabled = !checking, onClick = { run++ }) { Text("Check status") }
            Text("Warnings on this phone", style = MaterialTheme.typography.titleMedium)
            Text("The app checks this server about every 15 minutes, also when it is closed, and makes a sound when something fails. " +
                "The phone must be able to reach the server, for example through the VPN.", style = MaterialTheme.typography.bodyMedium)
            AlertReadiness()
            Button(enabled = !testing, onClick = {
                testing = true
                testResult = ""
                scope.launch {
                    val sent = withContext(Dispatchers.IO) { runCatching {
                        // The first check of a new server only notes where its alerts are, so it must come before the test.
                        OwnerAlerts.checkAll(applicationContext)
                        ManagedServers.testAlert(applicationContext, server)
                    } }
                    if (sent.isSuccess) OwnerAlerts.scheduleTestCheck(applicationContext)
                    testResult = sent.exceptionOrNull()?.let { it.message ?: "No test alert was sent." }
                        ?: "Sent. Lock the phone: it should make a sound in about two minutes."
                    testing = false
                }
            }) { Text("Send test alert") }
            if (testResult.isNotEmpty()) Text(testResult)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { newName = name }) { Text("Name") }
                TextButton(onClick = { removing = true }) { Text("Remove from phone") }
            }
        }
        newName?.let { typed ->
            AlertDialog(onDismissRequest = { newName = null }, title = { Text("Name this server") },
                text = { OutlinedTextField(value = typed, onValueChange = { newName = it.take(40) }, singleLine = true) },
                confirmButton = { TextButton(enabled = typed.isNotBlank(), onClick = {
                    ManagedServers.rename(this, server.url, typed.trim()); name = typed.trim(); newName = null
                }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { newName = null }) { Text("Cancel") } })
        }
        if (removing) {
            AlertDialog(onDismissRequest = { removing = false }, title = { Text("Remove $name?") },
                text = { Text("This phone forgets the server and its access. To end the access on the server too, " +
                    "run there: sudo tarasec-server devices, then sudo tarasec-server revoke with this phone's id.") },
                confirmButton = { TextButton(onClick = { ManagedServers.remove(this, server.url); finish() }) { Text("Remove") } },
                dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } })
        }
    }
}

@Composable
private fun VmHostPanel(guests: List<VmGuest>, stale: Boolean, age: Long) {
    var showOff by remember { mutableStateOf(false) }
    val stopped = guests.filter { it.state == "shut off" }
    Text("Virtual machines", style = MaterialTheme.typography.titleLarge)
    Text(if (stale) "Last known states · data out of date" else "Collected ${age}s before refresh",
        style = MaterialTheme.typography.bodySmall)
    if (guests.isEmpty()) Text("No virtual machines defined.")
    val groups = listOf(
        "Other states" to guests.filter { it.state != "running" && it.state != "shut off" },
        "Running" to guests.filter { it.state == "running" },
        "Shut off" to stopped
    )
    groups.forEach { (title, items) ->
        if (items.isNotEmpty()) {
            if (title == "Shut off") {
                TextButton(onClick = { showOff = !showOff }) {
                    Text(if (showOff) "Hide shut-off VMs" else "Show ${items.size} shut-off VMs")
                }
            } else Text("$title (${items.size})", style = MaterialTheme.typography.titleMedium)
            if (title != "Shut off" || showOff) items.forEach { guest ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(guest.name, modifier = Modifier.weight(1f))
                    Text(guest.state, color = when {
                        stale -> MaterialTheme.colorScheme.onSurfaceVariant
                        guest.state == "running" -> MaterialTheme.colorScheme.primary
                        guest.state == "shut off" -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.error
                    })
                }
            }
        }
    }
}
