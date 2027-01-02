package org.tarasec.app

import android.content.Intent
import android.os.Bundle
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.util.concurrent.Executor

/** Security gate in front of TaraSec. */
class SecureLauncherActivity : FragmentActivity() {
    private lateinit var executor: Executor
    private var prompt: BiometricPrompt? = null
    private var waitingForDeviceLock = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        executor = ContextCompat.getMainExecutor(this)
        OwnerAlerts.ensureScheduled(applicationContext)
        authenticate()
    }

    override fun onResume() {
        super.onResume()
        // Back from Settings: try again without having to restart the app.
        if (waitingForDeviceLock && DeviceUnlock.isReady(this)) authenticate()
    }

    private fun authenticate() {
        waitingForDeviceLock = !DeviceUnlock.isReady(this)
        if (waitingForDeviceLock) {
            DeviceUnlock.showSetupNeeded(this,
                "TaraSec can only be opened on a phone with a screen lock. Set up a PIN, password or pattern to continue.")
            return
        }

        prompt = BiometricPrompt(this, executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    // The browser link only resumes the app. The pending management
                    // challenge still has to be exchanged and verified by the node.
                    val managementReturn = intent?.action == Intent.ACTION_VIEW &&
                        intent?.data?.scheme == "tarasec" && intent?.data?.host == "management-return"
                    if (!managementReturn && !isTaskRoot) {
                        // The launcher was opened on top of an existing TaraSec task.
                        // Authentication unlocks that task; finishing this gate reveals
                        // the exact screen and in-memory server session underneath it.
                        finish()
                        return
                    }

                    val destination = if (managementReturn) MainActivity::class.java else SubscriberHomeActivity::class.java
                    val next = Intent(this@SecureLauncherActivity, destination)
                    if (managementReturn) {
                        // Preserve the existing Compose state and pairing verifier.
                        // No URI query parameters or external extras are forwarded.
                        next.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    startActivity(next)
                    finish()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                        setContentView(android.widget.TextView(this@SecureLauncherActivity).apply {
                            text = "TaraSec unlock failed: $errString\n\nClose and reopen TaraSec to try again."
                            setPadding(48, 96, 48, 48)
                            textSize = 18f
                        })
                    } else {
                        finish()
                    }
                }
            }
        )

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock TaraSec")
            .setSubtitle("Use fingerprint, face, or your device PIN/password")
            .setAllowedAuthenticators(DeviceUnlock.authenticators())
            .build()
        prompt?.authenticate(info)
    }
}
