package com.greenart7c3.nostrsigner.service

import androidx.biometric.BiometricPrompt
import io.mockk.mockk
import org.junit.Assert.assertEquals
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
}
