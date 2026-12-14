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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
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

        LaunchedEffect(run) {
            checking = true
            val result = withContext(Dispatchers.IO) { runCatching { ManagedServers.status(applicationContext, server) } }
            status = result.getOrNull()     // an old result must not look current after a failure
            problem = result.exceptionOrNull()?.let { it.message ?: "The status is unknown." }.orEmpty()
            checking = false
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
            status?.let { ServerStatusSummary(it) }
            Button(enabled = !checking, onClick = { run++ }) { Text("Check status") }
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
