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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BotSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { BotSetupScreen(::finish) } } }
    }
}

@Composable
private fun BotSetupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = (context as ComponentActivity).lifecycle
    val scope = rememberCoroutineScope()
    var cccAddress by remember { mutableStateOf(AppBotClient.address(context)) }
    var nickname by remember { mutableStateOf(AppBotClient.nickname(context)) }
    var active by remember { mutableStateOf(AppBotClient.isActive(context)) }
    var foreground by remember { mutableStateOf(lifecycle.currentState == Lifecycle.State.RESUMED) }
    var requestCount by remember { mutableStateOf(0) }
    var taggingStatus by remember { mutableStateOf("unknown") }
    var sourceIp by remember { mutableStateOf("") }
    var gatewayClient by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) foreground = true
            if (event == Lifecycle.Event.ON_PAUSE) foreground = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(active, foreground, cccAddress) {
        if (active && foreground) {
            while (true) {
                requestCount++
                val result = withContext(Dispatchers.IO) {
                    runCatching { AppBotClient.poll(context.applicationContext, cccAddress) }
                }
                result.onSuccess {
                    taggingStatus = it.taggingStatus
                    sourceIp = it.sourceIp
                    gatewayClient = listOf(it.gatewayAddress, it.gatewayClientIp).filter { value -> value.isNotBlank() }.joinToString(" / ")
                    val commandMessage = withContext(Dispatchers.IO) {
                        AppBotClient.processPendingCommand(context.applicationContext, cccAddress, it)
                    }
                    message = commandMessage
                        ?: "Connected to CCC. Polling every 15 seconds while this screen is open."
                }.onFailure {
                    taggingStatus = "unknown"
                    message = it.message ?: "CCC request failed."
                }
                delay(15_000)
            }
        }
    }

    fun activateBot() {
        if (busy) return
        busy = true
        message = "Activating bot…"
        AppBotClient.saveAddress(context, cccAddress)
        scope.launch {
            requestCount++
            val result = withContext(Dispatchers.IO) {
                runCatching { AppBotClient.activate(context.applicationContext, cccAddress) }
            }
            result.onSuccess {
                AppBotClient.setActive(context, true)
                active = true
                taggingStatus = it.taggingStatus
                sourceIp = it.sourceIp
                gatewayClient = listOf(it.gatewayAddress, it.gatewayClientIp).filter { value -> value.isNotBlank() }.joinToString(" / ")
                message = "Bot enabled with your consent. No commands or password attempts are sent."
            }.onFailure { message = it.message ?: "Could not activate the bot." }
            busy = false
        }
    }

    fun deactivateBot() {
        if (busy) return
        busy = true
        active = false
        AppBotClient.setActive(context, false)
        message = "Deactivating bot…"
        scope.launch {
            requestCount++
            val result = withContext(Dispatchers.IO) {
                runCatching { AppBotClient.deactivate(context.applicationContext, cccAddress) }
            }
            result.onSuccess {
                taggingStatus = it.taggingStatus
                sourceIp = it.sourceIp
                gatewayClient = listOf(it.gatewayAddress, it.gatewayClientIp).filter { value -> value.isNotBlank() }.joinToString(" / ")
                message = "Bot deactivated. It will not poll until you enable it again."
            }.onFailure { message = "Bot is off on this phone. CCC confirmation failed: ${it.message ?: "unknown error"}" }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Setup · Bot", style = MaterialTheme.typography.headlineMedium)
            TextButton(onClick = onBack) { Text("Back") }
        }
        Text("Configure the CCC address and explicitly enable this phone as a test bot.")
        OutlinedTextField(
            value = cccAddress,
            onValueChange = { cccAddress = it; AppBotClient.saveAddress(context, it) },
            label = { Text("CCC IP address") },
            singleLine = true,
            enabled = !active && !busy,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = nickname,
            onValueChange = { value ->
                if (value.length <= 40) {
                    nickname = value
                    AppBotClient.saveNickname(context, value)
                }
            },
            label = { Text("Bot nickname") },
            supportingText = { Text("Shown on the CCC pentest status page; up to 40 characters.") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = active,
                onCheckedChange = { checked -> if (checked) activateBot() else deactivateBot() },
                enabled = !busy && cccAddress.isNotBlank()
            )
            Text(if (active) "Bot enabled (polling only on this screen)" else "Enable bot and start polling")
        }
        Text("Requests sent this session: $requestCount", style = MaterialTheme.typography.titleMedium)
        Text("Gateway reported tagging: ${taggingStatus.replaceFirstChar { it.uppercase() }}", style = MaterialTheme.typography.titleMedium)
        if (gatewayClient.isNotBlank()) Text("Wi-Fi gateway / phone IP: $gatewayClient", style = MaterialTheme.typography.bodySmall)
        if (sourceIp.isNotBlank()) Text("CCC observed source (may be NAT): $sourceIp", style = MaterialTheme.typography.bodySmall)
        if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
    }
}
