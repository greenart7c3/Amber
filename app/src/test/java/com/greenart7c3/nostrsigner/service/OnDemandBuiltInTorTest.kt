package com.greenart7c3.nostrsigner.service

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.models.TorMode
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDemandBuiltInTorTest {
    @Test
    fun `concurrent workers keep Tor alive until the last worker finishes`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val firstEntered = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val secondEntered = CompletableDeferred<Unit>()
            val releaseSecond = CompletableDeferred<Unit>()
            var starts = 0
            var stops = 0
            val lease = OnDemandBuiltInTor(
                scope = scope,
                isOfflineFlavor = { false },
                isBuiltInTorMode = { true },
                isAppInForeground = { false },
                startTor = {
                    starts++
                    true
                },
                isIdleToStop = { true },
                stopTor = { stops++ },
            )

            val first = async(start = CoroutineStart.UNDISPATCHED) {
                lease.withTor(onTorUnavailable = { "unavailable" }) {
                    firstEntered.complete(Unit)
                    releaseFirst.await()
                    "first"
                }
            }
            firstEntered.await()

            val second = async(start = CoroutineStart.UNDISPATCHED) {
                lease.withTor(onTorUnavailable = { "unavailable" }) {
                    secondEntered.complete(Unit)
                    releaseSecond.await()
                    "second"
                }
            }
            secondEntered.await()

            assertTrue(lease.hasActiveUsers())
            releaseFirst.complete(Unit)
            assertEquals("first", first.await())
            assertTrue(lease.hasActiveUsers())
            assertEquals(0, stops)

            releaseSecond.complete(Unit)
            assertEquals("second", second.await())
            assertFalse(lease.hasActiveUsers())
            assertEquals(2, starts)
            assertEquals(1, stops)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `does not stop Tor when not idle`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var stops = 0
            val lease = OnDemandBuiltInTor(
                scope = scope,
                isOfflineFlavor = { false },
                isBuiltInTorMode = { true },
                isAppInForeground = { false },
                startTor = { true },
                isIdleToStop = { false },
                stopTor = { stops++ },
            )

            assertEquals("ok", lease.withTor(onTorUnavailable = { "fail" }) { "ok" })
            assertFalse(lease.hasActiveUsers())
            assertEquals(0, stops)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `returns onTorUnavailable and stops Tor when start fails`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var stops = 0
            var blockRan = false
            val lease = OnDemandBuiltInTor(
                scope = scope,
                isOfflineFlavor = { false },
                isBuiltInTorMode = { true },
                isAppInForeground = { false },
                startTor = { false },
                isIdleToStop = { true },
                stopTor = { stops++ },
            )

            val result = lease.withTor(onTorUnavailable = { "retry" }) {
                blockRan = true
                "ok"
            }

            assertEquals("retry", result)
            assertFalse(blockRan)
            assertFalse(lease.hasActiveUsers())
            assertEquals(1, stops)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cancelling withTor still runs suspending idle check and stops Tor`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val entered = CompletableDeferred<Unit>()
            var idleChecks = 0
            var stops = 0
            val lease = OnDemandBuiltInTor(
                scope = scope,
                isOfflineFlavor = { false },
                isBuiltInTorMode = { true },
                isAppInForeground = { false },
                startTor = { true },
                isIdleToStop = {
                    delay(1)
                    idleChecks++
                    true
                },
                stopTor = { stops++ },
            )

            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                lease.withTor(onTorUnavailable = {}) {
                    entered.complete(Unit)
                    awaitCancellation()
                }
            }
            entered.await()
            assertTrue(lease.hasActiveUsers())

            job.cancel()
            job.join()

            assertFalse(lease.hasActiveUsers())
            assertEquals(1, idleChecks)
            assertEquals(1, stops)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ensureForeground deduplicates launches and stopIfIdleInBackground cancels in-flight startup`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var foreground = true
            var starts = 0
            var stops = 0
            val cancelled = CompletableDeferred<Unit>()
            val lease = OnDemandBuiltInTor(
                scope = scope,
                isOfflineFlavor = { false },
                isBuiltInTorMode = { true },
                isAppInForeground = { foreground },
                startTor = {
                    starts++
                    try {
                        awaitCancellation()
                    } catch (e: CancellationException) {
                        cancelled.complete(Unit)
                        throw e
                    }
                },
                isIdleToStop = { true },
                stopTor = { stops++ },
            )

            lease.ensureForeground()
            lease.ensureForeground()
            assertEquals(1, starts)

            lease.stopIfIdleInBackground()
            assertEquals(0, stops)
            assertFalse(cancelled.isCompleted)

            foreground = false
            lease.stopIfIdleInBackground()
            cancelled.await()
            assertEquals(1, stops)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `skips Tor lifecycle when built-in Tor is disabled or offline`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var starts = 0
            var stops = 0
            val lease = OnDemandBuiltInTor(
                scope = scope,
                isOfflineFlavor = { false },
                isBuiltInTorMode = { false },
                isAppInForeground = { false },
                startTor = {
                    starts++
                    true
                },
                isIdleToStop = { true },
                stopTor = { stops++ },
            )

            assertEquals("direct", lease.withTor(onTorUnavailable = { "fail" }) { "direct" })
            assertEquals(0, starts)
            assertEquals(0, stops)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `BackupApplicationsWorker skips work when killSwitch is enabled`() = runBlocking {
        val amber = mockk<Amber>(relaxed = true)
        val torLease = mockk<OnDemandBuiltInTor>(relaxed = true)
        every { amber.onDemandBuiltInTor } returns torLease
        every { amber.settings } returns AmberSettings(torMode = TorMode.BUILTIN, killSwitch = MutableStateFlow(true))
        val context = mockk<Context> { every { applicationContext } returns amber }
        val params = mockk<WorkerParameters>(relaxed = true)

        mockkObject(BuildFlavorChecker, SavedAccounts)
        try {
            every { BuildFlavorChecker.isOfflineFlavor() } returns false
            val result = BackupApplicationsWorker(context, params).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            verify(exactly = 0) { SavedAccounts.all(any()) }
            coVerify(exactly = 0) { torLease.withTor<Any>(any(), any()) }
        } finally {
            unmockkObject(BuildFlavorChecker, SavedAccounts)
        }
    }

    @Test
    fun `UpdateCheckWorker skips work when killSwitch is enabled`() = runBlocking {
        val amber = mockk<Amber>(relaxed = true)
        val torLease = mockk<OnDemandBuiltInTor>(relaxed = true)
        every { amber.onDemandBuiltInTor } returns torLease
        every { amber.settings } returns AmberSettings(
            torMode = TorMode.BUILTIN,
            autoCheckUpdates = true,
            killSwitch = MutableStateFlow(true),
        )
        val context = mockk<Context> { every { applicationContext } returns amber }
        val params = mockk<WorkerParameters>(relaxed = true)

        mockkObject(BuildFlavorChecker)
        try {
            every { BuildFlavorChecker.isOfflineFlavor() } returns false
            every { BuildFlavorChecker.isFdroidBuild() } returns false
            val result = UpdateCheckWorker(context, params).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            verify(exactly = 0) { amber.isUpdateCheckDue() }
            coVerify(exactly = 0) { torLease.withTor<Any>(any(), any()) }
        } finally {
            unmockkObject(BuildFlavorChecker)
        }
    }

    @Test
    fun `LocalBunkerRelayServer startIfEnabled returns null when local bunker setting is disabled`() {
        val settingsStore = object : SettingsStore {
            override var settings = AmberSettings(localBunkerServer = false)
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        val server = LocalBunkerRelayServer(
            appContext = mockk(relaxed = true),
            settingsStore = settingsStore,
            accountRepository = mockk<AccountRepository>(relaxed = true),
            relayClient = mockk<RelayClient>(relaxed = true),
        )

        assertNull(server.startIfEnabled())
    }
}
