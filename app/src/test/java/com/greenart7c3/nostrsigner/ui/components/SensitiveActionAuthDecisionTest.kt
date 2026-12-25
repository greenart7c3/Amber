package com.greenart7c3.nostrsigner.ui.components

import com.greenart7c3.nostrsigner.models.AmberSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class SensitiveActionAuthDecisionTest {
    @Test
    fun `prefers amber pin whenever usePin is enabled regardless of device lock or useAuth`() {
        val cases = listOf(
            Triple(true, false, false),
            Triple(true, true, false),
            Triple(true, false, true),
            Triple(true, true, true),
        )
        for ((usePin, isDeviceSecure, useAuth) in cases) {
            val decision = resolveSensitiveActionAuth(
                settings = AmberSettings(usePin = usePin, useAuth = useAuth),
                isDeviceSecure = isDeviceSecure,
            )
            assertEquals(SensitiveActionAuthDecision.PIN, decision)
        }
    }

    @Test
    fun `uses biometric when usePin is disabled and device is secure`() {
        assertEquals(
            SensitiveActionAuthDecision.BIOMETRIC,
            resolveSensitiveActionAuth(AmberSettings(usePin = false, useAuth = false), isDeviceSecure = true),
        )
        assertEquals(
            SensitiveActionAuthDecision.BIOMETRIC,
            resolveSensitiveActionAuth(AmberSettings(usePin = false, useAuth = true), isDeviceSecure = true),
        )
    }

    @Test
    fun `auto approves only when usePin is disabled and device is not secure`() {
        assertEquals(
            SensitiveActionAuthDecision.AUTO_APPROVE,
            resolveSensitiveActionAuth(AmberSettings(usePin = false, useAuth = false), isDeviceSecure = false),
        )
        assertEquals(
            SensitiveActionAuthDecision.AUTO_APPROVE,
            resolveSensitiveActionAuth(AmberSettings(usePin = false, useAuth = true), isDeviceSecure = false),
        )
    }
}
