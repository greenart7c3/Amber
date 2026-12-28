package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.BackgroundPortalOutcome
import com.greenart7c3.nostrsigner.desktop.core.FlatpakBackgroundPortal
import org.freedesktop.dbus.types.Variant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlatpakBackgroundPortalTest {
    @Test
    fun buildsExpectedPortalRequestObjectPath() {
        assertEquals(
            "/org/freedesktop/portal/desktop/request/1_42/amber_token",
            FlatpakBackgroundPortal.expectedRequestPath(":1.42", "amber_token"),
        )
    }

    @Test
    fun senderValidationFailsClosedWhenExpectedOwnerMissingOrMismatched() {
        assertTrue(FlatpakBackgroundPortal.isExpectedPortalSender(":1.15", ":1.15"))
        assertFalse(FlatpakBackgroundPortal.isExpectedPortalSender(":1.16", ":1.15"))
        assertFalse(FlatpakBackgroundPortal.isExpectedPortalSender(null, ":1.15"))
        assertFalse(FlatpakBackgroundPortal.isExpectedPortalSender(":1.15", null))
        assertFalse(FlatpakBackgroundPortal.isExpectedPortalSender(":1.15", "  "))
    }

    @Test
    fun requestOptionsIncludeCommandLineWhenEnablingAndOmitWhenDisabling() {
        val enableOptions = FlatpakBackgroundPortal.requestOptions(
            token = "tok1",
            enabled = true,
            command = listOf("amber"),
        )
        assertEquals("tok1", enableOptions["handle_token"]?.value)
        assertEquals(true, enableOptions["autostart"]?.value)
        assertEquals(false, enableOptions["dbus-activatable"]?.value)
        assertEquals(listOf("amber"), enableOptions["commandline"]?.value)
        assertEquals("as", enableOptions["commandline"]?.sig)
        assertTrue((enableOptions["reason"]?.value as? String).orEmpty().isNotBlank())

        val disableOptions = FlatpakBackgroundPortal.requestOptions(
            token = "tok2",
            enabled = false,
            command = listOf("amber"),
        )
        assertEquals("tok2", disableOptions["handle_token"]?.value)
        assertEquals(false, disableOptions["autostart"]?.value)
        assertEquals(false, disableOptions["dbus-activatable"]?.value)
        assertNull(disableOptions["commandline"])
    }

    @Test
    fun parsesPortalResponsesForGrantedDeniedAndMalformedResults() {
        assertEquals(
            BackgroundPortalOutcome.GRANTED,
            FlatpakBackgroundPortal.parseResponse(
                responseCode = 0,
                results = mapOf("autostart" to Variant(true)),
                expectedEnabled = true,
            ),
        )
        assertEquals(
            BackgroundPortalOutcome.GRANTED,
            FlatpakBackgroundPortal.parseResponse(
                responseCode = 0,
                results = mapOf("autostart" to Variant(false)),
                expectedEnabled = false,
            ),
        )
        assertEquals(
            BackgroundPortalOutcome.DENIED,
            FlatpakBackgroundPortal.parseResponse(
                responseCode = 0,
                results = mapOf("autostart" to Variant(false)),
                expectedEnabled = true,
            ),
        )
        assertEquals(
            BackgroundPortalOutcome.DENIED,
            FlatpakBackgroundPortal.parseResponse(
                responseCode = 1,
                results = mapOf("autostart" to Variant(true)),
                expectedEnabled = true,
            ),
        )
        assertEquals(
            BackgroundPortalOutcome.FAILED,
            FlatpakBackgroundPortal.parseResponse(
                responseCode = 0,
                results = emptyMap(),
                expectedEnabled = true,
            ),
        )
    }

    @Test
    fun returnsFailedCleanlyWhenSessionBusSocketDoesNotExist() {
        val previous = FlatpakBackgroundPortal.busAddress
        try {
            FlatpakBackgroundPortal.busAddress = "unix:path=/nonexistent/amber-bg-portal-test.sock"
            val outcome = FlatpakBackgroundPortal.setAutostart(enabled = true, timeoutMs = 500L)
            assertEquals(BackgroundPortalOutcome.FAILED, outcome)
            assertFalse(outcome == BackgroundPortalOutcome.GRANTED)
        } finally {
            FlatpakBackgroundPortal.busAddress = previous
        }
    }
}
