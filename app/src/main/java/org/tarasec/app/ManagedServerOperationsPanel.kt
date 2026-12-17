package org.tarasec.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/** Cases of a special server, and the repairs the owner can approve. */
@Composable
fun ServerOperationsPanel(
    operations: ServerOperations,
    keyCode: String,
    answered: Map<String, String>,
    busy: Boolean,
    onDecide: (ServerAsk, String) -> Unit
) {
    var confirming by remember { mutableStateOf<ServerAsk?>(null) }
    val allowed = operations.allowedKey != null && operations.allowedKey == keyCode

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Server operations", style = MaterialTheme.typography.titleMedium)
        when (operations.mode) {
            "off" -> {
                Text("Off. To find problems and suggest repairs, run on the server:")
                Command("sudo tarasec-server operations inspect")
                return@Column
            }
            "starting" -> { Text("Starting. Check again in a minute."); return@Column }
            "inspect" -> {
                Text("Inspect only: problems are shown, nothing is changed. To be able to approve repairs here, run on the server:")
                Command("sudo tarasec-server operations approve")
            }
            "auto" -> Text("Auto: the server repairs problems by itself and tells you. Restarting the whole server still waits for your approval here.")
        }
        if (operations.stale) Text("The server operations have stopped. This list may be old.", color = MaterialTheme.colorScheme.error)
        if (operations.mode in ServerOperationsRules.APPROVING && !allowed) {
            Text("This phone may not approve repairs yet. To allow it, run on the server:")
            Command("sudo tarasec-server allow $keyCode")
        }
        val open = operations.cases.filterNot { it.solved }
        if (open.isEmpty()) Text("No open problems.")
        open.forEach { case ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(case.title, style = MaterialTheme.typography.titleSmall)
                    if (case.detail.isNotBlank()) Text(case.detail)
                    case.lastAttempt?.let { Text(ServerOperationsRules.outcome(it), style = MaterialTheme.typography.bodySmall) }
                    val asks = operations.asks.filter { it.caseKey == case.key }
                    if (case.needsPerson) Text("No automatic repair. A person has to look at this.")
                    else if (asks.isEmpty() && case.suggestions.isNotEmpty())
                        Text("Suggested: " + case.suggestions.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                    asks.forEach { ask ->
                        Text(ask.title)
                        val answer = answered[ask.id]
                        if (answer != null) Text(if (answer == "run") "Approved. The server runs it within a minute." else "Answer sent.")
                        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = allowed && !busy && !operations.stale, onClick = { confirming = ask }) { Text("Approve…") }
                            OutlinedButton(enabled = allowed && !busy, onClick = { onDecide(ask, "no") }) { Text("Not now") }
                            TextButton(enabled = allowed && !busy, onClick = { onDecide(ask, "never") }) { Text("Never") }
                        }
                    }
                }
            }
        }
        val solved = operations.cases.filter { it.solved }
        if (solved.isNotEmpty()) Text("Solved this week: " + solved.joinToString(", ") { it.title }, style = MaterialTheme.typography.bodySmall)
    }
    confirming?.let { ask ->
        AlertDialog(onDismissRequest = { confirming = null }, title = { Text("${ask.title}?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ask.effect)
                    Text("This command is run as administrator on the server:")
                    Command(ServerOperationsRules.commandText(ask.argv))
                }
            },
            confirmButton = { TextButton(onClick = { confirming = null; onDecide(ask, "run") }) { Text("Approve") } },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("Cancel") } })
    }
}

@Composable
private fun Command(text: String) = SelectionContainer { Text(text, fontFamily = FontFamily.Monospace) }
