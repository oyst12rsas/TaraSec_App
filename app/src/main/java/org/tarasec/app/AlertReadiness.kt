package org.tarasec.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.activity.ComponentActivity

/** Asks for permission to notify, and says what on this phone would keep a warning from being heard in time. */
@Composable
fun AlertReadiness() {
    val context = LocalContext.current
    var blocked by remember { mutableStateOf(OwnerAlerts.blocked(context)) }
    var limited by remember { mutableStateOf(OwnerAlerts.batteryLimited(context)) }
    fun refresh() { blocked = OwnerAlerts.blocked(context); limited = OwnerAlerts.batteryLimited(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    LaunchedEffect(Unit) {
        // Android shows the question only until it has been answered; after that the button below is the way.
        if (Build.VERSION.SDK_INT >= 33 && blocked != null) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    // The owner comes back from Android's settings.
    val lifecycle = (context as? ComponentActivity)?.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocked?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = {
                open(context, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text("Turn on notifications") }
        }
        if (limited) {
            Text("Android may delay warnings for hours while the phone lies still. To get them in time, let TaraSec run without battery limits.",
                style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { open(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) {
                Text("Battery settings")
            }
        }
    }
}

private fun open(context: Context, intent: Intent) {
    try { context.startActivity(intent) } catch (_: android.content.ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}
