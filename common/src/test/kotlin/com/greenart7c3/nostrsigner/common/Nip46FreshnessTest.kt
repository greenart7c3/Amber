package com.greenart7c3.nostrsigner.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Nip46FreshnessTest {
    private val now = 1_800_000_000L

    @Test
    fun `a request within five minutes either way is fresh`() {
        assertNull(nip46StaleReason("e", now, null, now))
        assertNull(nip46StaleReason("e", now - NIP46_FRESHNESS_WINDOW, null, now))
        assertNull(nip46StaleReason("e", now + NIP46_FRESHNESS_WINDOW, null, now))
    }

    @Test
    fun `stale replays and future-dated requests are dropped`() {
        assertEquals("Event e is too old: 301s ago", nip46StaleReason("e", now - 301, null, now))
        assertEquals("Event e is in the future: 301s ahead", nip46StaleReason("e", now + 301, null, now))
    }

    @Test
    fun `an expired request is dropped, an unexpired one kept`() {
        assertEquals("Event e has expired", nip46StaleReason("e", now, now - 1, now))
        assertNull(nip46StaleReason("e", now, now + 60, now))
    }

    @Test
    fun `pending TTL caps at ten minutes and respects shorter event expiration`() {
        assertEquals(600L, NIP46_PENDING_TTL_SECONDS)
        assertEquals(now + 600L, nip46PendingExpiresAt(now))
        assertEquals(now + 600L, nip46PendingExpiresAt(now, eventExpiration = null))
        assertEquals(now + 120L, nip46PendingExpiresAt(now, eventExpiration = now + 120L))
        assertEquals(now + 600L, nip46PendingExpiresAt(now, eventExpiration = now + 3600L))
    }

    @Test
    fun `isNip46PendingExpired treats null as never expiring and expires at or past deadline`() {
        assertFalse(isNip46PendingExpired(null, now))
        assertFalse(isNip46PendingExpired(now + 1, now))
        assertTrue(isNip46PendingExpired(now, now))
        assertTrue(isNip46PendingExpired(now - 1, now))
    }

    @Test
    fun `switch_relays answers the relays as a JSON array, or null for no change`() {
        assertEquals("""["wss://a.example","wss://b.example"]""", switchRelaysResult(listOf("wss://a.example", "wss://b.example")))
        assertNull(switchRelaysResult(emptyList()))
    }
}
