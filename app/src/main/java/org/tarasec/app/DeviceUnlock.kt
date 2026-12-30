package org.tarasec.app

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.fragment.app.FragmentActivity

/** Which phone locks may open the app, and what to show when the phone has none. */
internal object DeviceUnlock {
    /**
     * Android 10 (API 29) and lower do not support BIOMETRIC_STRONG with DEVICE_CREDENTIAL: the
     * check can fail even when a PIN is set. BIOMETRIC_WEAK with DEVICE_CREDENTIAL works there.
     */
    fun authenticators(sdk: Int = Build.VERSION.SDK_INT): Int =
        (if (sdk < 30) BIOMETRIC_WEAK else BIOMETRIC_STRONG) or DEVICE_CREDENTIAL

    fun isReady(activity: FragmentActivity): Boolean =
        BiometricManager.from(activity).canAuthenticate(authenticators()) == BiometricManager.BIOMETRIC_SUCCESS

    fun showSetupNeeded(activity: FragmentActivity, message: String) {
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            addView(TextView(activity).apply {
                text = message
                textSize = 18f
            })
            addView(Button(activity).apply {
                text = "Open security settings"
                setOnClickListener {
                    runCatching { activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
                        .onFailure { runCatching { activity.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
                }
            })
        }
        activity.setContentView(FrameLayout(activity).apply {
            fitsSystemWindows = true
            addView(content)
        })
    }
}
