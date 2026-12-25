package com.greenart7c3.nostrsigner.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinAttemptTrackerTest {
    private class MemoryPinAttemptStorage : PinAttemptStorage {
        var attempts = 0
        var until = 0L

        override fun failedAttempts(): Int = attempts

        override fun lockedUntilMs(): Long = until

        override fun save(failedAttempts: Int, lockedUntilMs: Long) {
            attempts = failedAttempts
            until = lockedUntilMs
        }

        override fun clear() {
            attempts = 0
            until = 0L
        }
    }

    private var now = 1_700_000_000_000L
    private val storage = MemoryPinAttemptStorage()

    private fun tracker() = PinAttemptTracker(storage = storage, nowMs = { now })

    @Test
    fun `first four wrong attempts return wrong without triggering lockout`() {
        val t = tracker()

        for (attempt in 1..4) {
            val result = t.verify("0000", "1234")
            assertEquals(PinVerifyResult.Wrong(attempt), result)
            assertEquals(0L, t.remainingLockoutMs())
        }
    }

    @Test
    fun `progressive cooldowns escalate from fifth through ninth and beyond`() {
        val t = tracker()
        repeat(4) { t.verify("0000", "1234") }

        val expectedBackoffs = listOf(
            30_000L,
            60_000L,
            5 * 60_000L,
            15 * 60_000L,
            30 * 60_000L,
            30 * 60_000L,
        )

        for (backoff in expectedBackoffs) {
            val result = t.verify("0000", "1234")
            assertEquals(PinVerifyResult.LockedOut(backoff), result)
            assertEquals(backoff, t.remainingLockoutMs())
            now += backoff
            assertEquals(0L, t.remainingLockoutMs())
        }
    }

    @Test
    fun `lockout rejects even the correct pin until cooldown expires`() {
        val t = tracker()
        repeat(5) { t.verify("0000", "1234") }

        now += 10_000L
        assertEquals(PinVerifyResult.LockedOut(20_000L), t.verify("1234", "1234"))

        now += 20_000L
        assertEquals(PinVerifyResult.Matched, t.verify("1234", "1234"))
        assertEquals(0, storage.attempts)
        assertEquals(0L, storage.until)
    }

    @Test
    fun `lockout state persists across fresh tracker instances`() {
        val first = tracker()
        repeat(5) { first.verify("0000", "1234") }

        now += 5_000L
        val restarted = PinAttemptTracker(storage = storage, nowMs = { now })
        assertEquals(25_000L, restarted.remainingLockoutMs())
        assertEquals(PinVerifyResult.LockedOut(25_000L), restarted.verify("1234", "1234"))
    }

    @Test
    fun `reset clears failed attempts and lockout`() {
        val t = tracker()
        repeat(5) { t.verify("0000", "1234") }
        assertTrue(t.remainingLockoutMs() > 0L)

        t.reset()

        assertEquals(0L, t.remainingLockoutMs())
        assertEquals(0, storage.attempts)
        assertEquals(PinVerifyResult.Matched, t.verify("1234", "1234"))
    }

    @Test
    fun `backward clock jump clamps remaining lockout to current tier maximum`() {
        val t = tracker()
        repeat(5) { t.verify("0000", "1234") }

        now -= 365L * 24 * 60 * 60 * 1000L

        assertEquals(30_000L, t.remainingLockoutMs())
        now += 10_000L
        assertEquals(20_000L, t.remainingLockoutMs())
        now += 20_000L
        assertEquals(0L, t.remainingLockoutMs())
    }

    @Test
    fun `formatLockoutDuration rounds up partial seconds and pads seconds`() {
        assertEquals("0:01", PinAttemptTracker.formatLockoutDuration(1L))
        assertEquals("0:01", PinAttemptTracker.formatLockoutDuration(500L))
        assertEquals("0:30", PinAttemptTracker.formatLockoutDuration(29_001L))
        assertEquals("1:00", PinAttemptTracker.formatLockoutDuration(60_000L))
        assertEquals("5:05", PinAttemptTracker.formatLockoutDuration(305_000L))
        assertEquals("30:00", PinAttemptTracker.formatLockoutDuration(30 * 60_000L))
    }

    @Test
    fun `null stored pin or empty entered pin never matches`() {
        val t = tracker()
        assertEquals(PinVerifyResult.Wrong(1), t.verify("1234", null))
        assertEquals(PinVerifyResult.Wrong(2), t.verify("", ""))
    }
}
