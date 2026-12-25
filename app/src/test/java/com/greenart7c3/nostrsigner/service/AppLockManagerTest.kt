package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.ui.BiometricsTimeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockManagerTest {
    private var now = 1_000_000L
    private var settings = AmberSettings()

    private fun manager() = AppLockManager(
        settingsProvider = { settings },
        nowMs = { now },
    )

    @Test
    fun `cold start stays unlocked when neither auth nor pin is enabled`() {
        settings = AmberSettings(useAuth = false, usePin = false)
        val lock = manager()

        lock.initialize()

        assertFalse(lock.state.value.isLocked)
        assertEquals(0L, lock.state.value.lockEpoch)
    }

    @Test
    fun `cold start locks when pin or biometrics is enabled`() {
        settings = AmberSettings(usePin = true, biometricsTimeType = BiometricsTimeType.EVERY_TIME)
        val pinLock = manager()
        pinLock.initialize()
        assertTrue(pinLock.state.value.isLocked)
        assertEquals(1L, pinLock.state.value.lockEpoch)

        settings = AmberSettings(useAuth = true, biometricsTimeType = BiometricsTimeType.EVERY_TIME)
        val bioLock = manager()
        bioLock.initialize()
        assertTrue(bioLock.state.value.isLocked)
        assertEquals(1L, bioLock.state.value.lockEpoch)
    }

    @Test
    fun `every time locks immediately on background and does not double bump epoch on second signal`() {
        settings = AmberSettings(usePin = true, biometricsTimeType = BiometricsTimeType.EVERY_TIME, lastBiometricsTime = now)
        val lock = manager()
        lock.initialize()
        lock.onAppForegrounded()
        lock.recordUnlock()
        assertFalse(lock.state.value.isLocked)
        val unlockedEpoch = lock.state.value.lockEpoch

        lock.onAppBackgrounded()
        assertTrue(lock.state.value.isLocked)
        assertEquals(unlockedEpoch + 1, lock.state.value.lockEpoch)

        lock.onAppBackgrounded()
        assertEquals(unlockedEpoch + 1, lock.state.value.lockEpoch)

        lock.onAppForegrounded()
        assertTrue(lock.state.value.isLocked)
        assertEquals(unlockedEpoch + 1, lock.state.value.lockEpoch)
    }

    @Test
    fun `rotation without backgrounding does not re-lock under every time`() {
        settings = AmberSettings(usePin = true, biometricsTimeType = BiometricsTimeType.EVERY_TIME, lastBiometricsTime = now)
        val lock = manager()
        lock.initialize()
        lock.onAppForegrounded()
        lock.recordUnlock()

        lock.onAppForegrounded()

        assertFalse(lock.state.value.isLocked)
    }

    @Test
    fun `backgrounding while already locked bumps epoch once so prompt re-triggers on return`() {
        settings = AmberSettings(useAuth = true, biometricsTimeType = BiometricsTimeType.EVERY_TIME)
        val lock = manager()
        lock.initialize()
        lock.onAppForegrounded()
        assertEquals(1L, lock.state.value.lockEpoch)

        lock.onAppBackgrounded()
        lock.onAppBackgrounded()
        assertTrue(lock.state.value.isLocked)
        assertEquals(2L, lock.state.value.lockEpoch)

        lock.onAppForegrounded()
        assertTrue(lock.state.value.isLocked)
        assertEquals(2L, lock.state.value.lockEpoch)
    }

    @Test
    fun `timed intervals respect boundary elapsed milliseconds and backward clock skew`() {
        val intervals = listOf(
            BiometricsTimeType.ONE_MINUTE to 60_000L,
            BiometricsTimeType.FIVE_MINUTES to 300_000L,
            BiometricsTimeType.TEN_MINUTES to 600_000L,
        )

        for ((type, intervalMs) in intervals) {
            val unlockTime = 1_000_000L
            now = unlockTime
            settings = AmberSettings(usePin = true, biometricsTimeType = type, lastBiometricsTime = unlockTime)
            val lock = manager()
            lock.initialize()
            assertFalse(lock.state.value.isLocked)
            lock.onAppForegrounded()

            lock.onAppBackgrounded()
            assertFalse(lock.state.value.isLocked)

            now = unlockTime + intervalMs - 1L
            lock.onAppForegrounded()
            assertFalse(lock.state.value.isLocked)

            lock.onAppBackgrounded()
            now = unlockTime + intervalMs
            lock.onAppForegrounded()
            assertTrue(lock.state.value.isLocked)

            lock.recordUnlock()
            settings = settings.copy(lastBiometricsTime = now)
            lock.onAppBackgrounded()
            now -= 1L
            lock.onAppForegrounded()
            assertTrue(lock.state.value.isLocked)
        }
    }

    @Test
    fun `beginSystemAuth suppresses background locking until endSystemAuth completes`() {
        settings = AmberSettings(useAuth = true, biometricsTimeType = BiometricsTimeType.EVERY_TIME, lastBiometricsTime = now)
        val lock = manager()
        lock.initialize()
        lock.onAppForegrounded()
        lock.recordUnlock()
        val epochBefore = lock.state.value.lockEpoch

        lock.beginSystemAuth()
        lock.onAppBackgrounded()
        lock.onAppForegrounded()

        assertFalse(lock.state.value.isLocked)
        assertEquals(epochBefore, lock.state.value.lockEpoch)

        lock.endSystemAuth(authenticated = false)
        assertFalse(lock.state.value.isLocked)

        lock.onAppBackgrounded()
        assertTrue(lock.state.value.isLocked)
    }

    @Test
    fun `endSystemAuth unlocks when keyguard authentication succeeds from locked state`() {
        settings = AmberSettings(useAuth = true, biometricsTimeType = BiometricsTimeType.EVERY_TIME)
        val lock = manager()
        lock.initialize()
        assertTrue(lock.state.value.isLocked)

        lock.beginSystemAuth()
        lock.onAppBackgrounded()
        lock.endSystemAuth(authenticated = true)

        assertFalse(lock.state.value.isLocked)
    }

    @Test
    fun `syncWithSettings unlocks when all lock options are disabled`() {
        settings = AmberSettings(usePin = true, biometricsTimeType = BiometricsTimeType.EVERY_TIME)
        val lock = manager()
        lock.initialize()
        assertTrue(lock.state.value.isLocked)

        settings = AmberSettings(usePin = false, useAuth = false)
        lock.syncWithSettings()

        assertFalse(lock.state.value.isLocked)
    }

    @Test
    fun `shouldAuthenticate handles backward clock skew and disabled state`() {
        assertFalse(AppLockManager.shouldAuthenticate(AmberSettings(useAuth = false, usePin = false), now = 100L))
        assertTrue(
            AppLockManager.shouldAuthenticate(
                AmberSettings(usePin = true, biometricsTimeType = BiometricsTimeType.TEN_MINUTES, lastBiometricsTime = 200L),
                now = 199L,
            ),
        )
    }
}
