package org.tarasec.app

import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceUnlockTest {
    @Test
    fun android10AndLowerUseTheCombinationTheySupport() {
        for (sdk in 26..29) assertEquals(BIOMETRIC_WEAK or DEVICE_CREDENTIAL, DeviceUnlock.authenticators(sdk))
    }

    @Test
    fun android11AndLaterStillRequireStrongBiometricOrDeviceLock() {
        for (sdk in listOf(30, 33, 36)) assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, DeviceUnlock.authenticators(sdk))
    }
}
