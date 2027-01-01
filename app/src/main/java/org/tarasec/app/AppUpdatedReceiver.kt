package org.tarasec.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** After an app update: servers already under My units start giving alerts without opening the app or pairing again. */
class AppUpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) OwnerAlerts.ensureScheduled(context)
    }
}
