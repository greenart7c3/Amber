package com.greenart7c3.nostrsigner.relays

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayStatusSummaryTest {
    private fun row(
        name: String,
        connected: Boolean = true,
        sent: Long = 0,
        failed: Long = 0,
        errors: Long = 0,
    ) = RelayStatusRow(name, connected, sent, failed, errors)

    @Test
    fun healthyRelaysAreCountedButNotListed() {
        val summary = summarizeRelayStatus(listOf(row("a", sent = 3), row("b", sent = 2)))

        assertEquals(5L, summary.sent)
        assertEquals(0L, summary.failed)
        assertEquals(0L, summary.errors)
        assertTrue(summary.listed.isEmpty())
        assertEquals(0, summary.notListed)
    }

    @Test
    fun offlineRelaysComeFirstThenTheMostProblems() {
        val summary = summarizeRelayStatus(
            listOf(
                row("few-errors", errors = 1),
                row("healthy", sent = 4),
                row("many-failures", failed = 2, errors = 3),
                row("offline", connected = false),
            ),
        )

        assertEquals(listOf("offline", "many-failures", "few-errors"), summary.listed.map { it.name })
        assertEquals(2L, summary.failed)
        assertEquals(4L, summary.errors)
    }

    @Test
    fun relaysBeyondTheLimitAreCountedAsNotListed() {
        val rows = (1..9).map { row("relay$it", connected = false) }

        val summary = summarizeRelayStatus(rows, maxListed = 6)

        assertEquals(6, summary.listed.size)
        assertEquals(3, summary.notListed)
    }
}
