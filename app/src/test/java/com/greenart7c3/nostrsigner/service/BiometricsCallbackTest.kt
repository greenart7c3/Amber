package com.greenart7c3.nostrsigner.service

import android.content.Intent
import androidx.biometric.BiometricPrompt
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.ui.BiometricsTimeType
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BiometricsCallbackTest {
    private class CallbackHarness {
        var approvedCount = 0
        var fallbackCount = 0
        val errors = mutableListOf<Pair<String, String>>()

        val callback = Biometrics.createAuthenticationCallback(
            onApproved = { approvedCount++ },
            onFallbackToKeyguard = { fallbackCount++ },
            onError = { title, message -> errors += title to message },
            formatError = { err -> "Failed" to "Error: $err" },
        )
    }

    @Test
    fun `unrecognized biometric scan leaves prompt open for retries`() {
        val harness = CallbackHarness()

        harness.callback.onAuthenticationFailed()
        harness.callback.onAuthenticationFailed()

        assertEquals(0, harness.approvedCount)
        assertEquals(0, harness.fallbackCount)
        assertTrue(harness.errors.isEmpty())
    }

    @Test
    fun `retry succeeds after unrecognized biometric scans`() {
        val harness = CallbackHarness()

        harness.callback.onAuthenticationFailed()
        harness.callback.onAuthenticationFailed()
        harness.callback.onAuthenticationSucceeded(mockk<BiometricPrompt.AuthenticationResult>())

        assertEquals(1, harness.approvedCount)
        assertEquals(0, harness.fallbackCount)
        assertTrue(harness.errors.isEmpty())
    }

    @Test
    fun `cancellation after unrecognized scan reports terminal error`() {
        val harness = CallbackHarness()

        harness.callback.onAuthenticationFailed()
        harness.callback.onAuthenticationError(BiometricPrompt.ERROR_USER_CANCELED, "Canceled")

        assertEquals(0, harness.approvedCount)
        assertEquals(0, harness.fallbackCount)
        assertEquals(listOf("Failed" to "Error: Canceled"), harness.errors)
    }

    @Test
    fun `negative button and lockout fall back to keyguard`() {
        val harness = CallbackHarness()

        harness.callback.onAuthenticationError(BiometricPrompt.ERROR_NEGATIVE_BUTTON, "Use PIN")
        harness.callback.onAuthenticationError(BiometricPrompt.ERROR_LOCKOUT, "Too many attempts")

        assertEquals(0, harness.approvedCount)
        assertEquals(2, harness.fallbackCount)
        assertTrue(harness.errors.isEmpty())
    }

    @Test
    fun `null keyguard intent reports error without starting system auth`() {
        val lock = AppLockManager(settingsProvider = { AmberSettings(useAuth = true, biometricsTimeType = BiometricsTimeType.EVERY_TIME) })
        lock.initialize()
        lock.onAppForegrounded()
        lock.recordUnlock()
        var beforeCalls = 0
        var rollbackCalls = 0
        val errors = mutableListOf<Pair<String, String>>()

        Biometrics.launchKeyguardPrompt(
            createIntent = { null },
            launch = { error("should not launch") },
            onBeforeLaunch = {
                beforeCalls++
                lock.beginSystemAuth()
            },
            onLaunchFailed = {
                rollbackCalls++
                lock.endSystemAuth(authenticated = false)
            },
            onError = { title, message -> errors += title to message },
            formatError = { err -> "Failed" to err.toString().ifBlank { "Failed" } },
        )

        assertEquals(0, beforeCalls)
        assertEquals(0, rollbackCalls)
        assertEquals(listOf("Failed" to "Failed"), errors)
        lock.onAppBackgrounded()
        assertTrue(lock.state.value.isLocked)
    }

    @Test
    fun `throwing keyguard launch rolls back system auth so background re-locking still works`() {
        val lock = AppLockManager(settingsProvider = { AmberSettings(useAuth = true, biometricsTimeType = BiometricsTimeType.EVERY_TIME) })
        lock.initialize()
        lock.onAppForegrounded()
        lock.recordUnlock()
        var beforeCalls = 0
        var rollbackCalls = 0
        val errors = mutableListOf<Pair<String, String>>()

        Biometrics.launchKeyguardPrompt(
            createIntent = { mockk<Intent>() },
            launch = { throw IllegalStateException("activity not found") },
            onBeforeLaunch = {
                beforeCalls++
                lock.beginSystemAuth()
            },
            onLaunchFailed = {
                rollbackCalls++
                lock.endSystemAuth(authenticated = false)
            },
            onError = { title, message -> errors += title to message },
            formatError = { err -> "Failed" to "Error: $err" },
        )

        assertEquals(1, beforeCalls)
        assertEquals(1, rollbackCalls)
        assertEquals(listOf("Failed" to "Error: activity not found"), errors)
        assertFalse(lock.state.value.isLocked)
        lock.onAppBackgrounded()
        assertTrue(lock.state.value.isLocked)
    }
}
