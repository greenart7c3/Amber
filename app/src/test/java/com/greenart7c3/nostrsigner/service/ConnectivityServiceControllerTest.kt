package com.greenart7c3.nostrsigner.service

import android.content.Context
import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.AccountPrefKeys
import com.greenart7c3.nostrsigner.FakePreferences
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationListDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.hasProxyRelays
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectivityServiceControllerTest {
    private val appContext = mockk<Context>(relaxed = true)
    private val accountA = AccountInfo("npub1a", hasPrivKey = true)
    private val accountB = AccountInfo("npub1b", hasPrivKey = true)

    private fun repositoryWith(remoteByAccount: Map<String, Boolean>): Pair<AccountRepository, Map<String, ApplicationListDao>> {
        val daosByAccount = remoteByAccount.mapValues { (_, hasRemote) ->
            mockk<ApplicationListDao>(relaxed = true) {
                coEvery { hasActiveRemoteApplications(any()) } returns hasRemote
            }
        }
        val repo = mockk<AccountRepository> {
            every { daos(any()) } answers {
                val npub = firstArg<String>()
                relaxedApplicationDaos(applicationListDao = daosByAccount.getValue(npub))
            }
        }
        return repo to daosByAccount
    }

    @Test
    fun `offline flavor never reports active connections and never starts or stops service`() = runBlocking {
        val (repo, _) = repositoryWith(mapOf(accountA.npub to true))
        var starts = 0
        var stops = 0
        var stopCallbacks = 0
        val controller = ConnectivityServiceController(
            appContext = appContext,
            accountRepository = repo,
            isOfflineFlavor = { true },
            isServiceRunning = { false },
            savedAccounts = { listOf(accountA) },
            hasProxyRelays = { _, _ -> true },
            scheduleServiceStart = { starts++ },
            cancelPendingStartAndStopService = { stops++ },
            onStoppedWithoutConnections = { stopCallbacks++ },
        )

        assertFalse(controller.hasActiveBackgroundConnections())
        controller.sync()
        assertEquals(0, starts)
        assertEquals(0, stops)
        assertEquals(0, stopCallbacks)
    }

    @Test
    fun `zero accounts stops service if running and never starts it`() = runBlocking {
        val (repo, _) = repositoryWith(emptyMap())
        var running = true
        var starts = 0
        var stops = 0
        val stopWasRunning = mutableListOf<Boolean>()
        val controller = ConnectivityServiceController(
            appContext = appContext,
            accountRepository = repo,
            isOfflineFlavor = { false },
            isServiceRunning = { running },
            savedAccounts = { emptyList() },
            hasProxyRelays = { _, _ -> false },
            scheduleServiceStart = { starts++ },
            cancelPendingStartAndStopService = { stops++ },
            onStoppedWithoutConnections = { stopWasRunning.add(it) },
        )

        assertFalse(controller.hasActiveBackgroundConnections())
        controller.sync()
        assertEquals(0, starts)
        assertEquals(1, stops)
        assertEquals(listOf(true), stopWasRunning)

        running = false
        controller.sync()
        assertEquals(0, starts)
        assertEquals(2, stops)
        assertEquals(listOf(true, false), stopWasRunning)
    }

    @Test
    fun `native-only or expired apps keep service off and stop a running service`() = runBlocking {
        val (repo, daos) = repositoryWith(mapOf(accountA.npub to false))
        var running = true
        var starts = 0
        var stops = 0
        val controller = ConnectivityServiceController(
            appContext = appContext,
            accountRepository = repo,
            isOfflineFlavor = { false },
            isServiceRunning = { running },
            nowSeconds = { 1_700_000_000L },
            savedAccounts = { listOf(accountA) },
            hasProxyRelays = { _, _ -> false },
            scheduleServiceStart = { starts++ },
            cancelPendingStartAndStopService = { stops++ },
        )

        assertFalse(controller.hasActiveBackgroundConnections())
        controller.sync()
        assertEquals(0, starts)
        assertEquals(1, stops)
        coVerify { daos.getValue(accountA.npub).hasActiveRemoteApplications(1_700_000_000L) }
    }

    @Test
    fun `active remote application starts service once and avoids duplicate starts while running`() = runBlocking {
        val (repo, _) = repositoryWith(mapOf(accountA.npub to true))
        var running = false
        var starts = 0
        var stops = 0
        val controller = ConnectivityServiceController(
            appContext = appContext,
            accountRepository = repo,
            isOfflineFlavor = { false },
            isServiceRunning = { running },
            savedAccounts = { listOf(accountA) },
            hasProxyRelays = { _, _ -> false },
            scheduleServiceStart = { starts++ },
            cancelPendingStartAndStopService = { stops++ },
        )

        assertTrue(controller.hasActiveBackgroundConnections())
        controller.sync()
        assertEquals(1, starts)
        assertEquals(0, stops)

        running = true
        controller.sync()
        assertEquals(1, starts)
        assertEquals(0, stops)
    }

    @Test
    fun `proxy account with relays starts service without requiring remote applications`() = runBlocking {
        val (repo, daos) = repositoryWith(mapOf(accountA.npub to false))
        var starts = 0
        val controller = ConnectivityServiceController(
            appContext = appContext,
            accountRepository = repo,
            isOfflineFlavor = { false },
            isServiceRunning = { false },
            savedAccounts = { listOf(accountA) },
            hasProxyRelays = { _, npub -> npub == accountA.npub },
            scheduleServiceStart = { starts++ },
            cancelPendingStartAndStopService = {},
        )

        assertTrue(controller.hasActiveBackgroundConnections())
        controller.sync()
        assertEquals(1, starts)
        coVerify(exactly = 0) { daos.getValue(accountA.npub).hasActiveRemoteApplications(any()) }
    }

    @Test
    fun `multi-account checks all saved accounts and stops only when last account has no remote apps`() = runBlocking {
        var secondHasRemote = true
        val daoA = mockk<ApplicationListDao>(relaxed = true) {
            coEvery { hasActiveRemoteApplications(any()) } returns false
        }
        val daoB = mockk<ApplicationListDao>(relaxed = true) {
            coEvery { hasActiveRemoteApplications(any()) } coAnswers { secondHasRemote }
        }
        val repo = mockk<AccountRepository> {
            every { daos(accountA.npub) } returns relaxedApplicationDaos(applicationListDao = daoA)
            every { daos(accountB.npub) } returns relaxedApplicationDaos(applicationListDao = daoB)
        }
        var running = false
        var starts = 0
        var stops = 0
        val controller = ConnectivityServiceController(
            appContext = appContext,
            accountRepository = repo,
            isOfflineFlavor = { false },
            isServiceRunning = { running },
            savedAccounts = { listOf(accountA, accountB) },
            hasProxyRelays = { _, _ -> false },
            scheduleServiceStart = {
                starts++
                running = true
            },
            cancelPendingStartAndStopService = {
                stops++
                running = false
            },
        )

        controller.sync()
        assertEquals(1, starts)
        assertEquals(0, stops)

        secondHasRemote = false
        controller.sync()
        assertEquals(1, starts)
        assertEquals(1, stops)
    }

    @Test
    fun `concurrent sync calls are serialized`() = runBlocking {
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        var calls = 0
        val dao = mockk<ApplicationListDao>(relaxed = true) {
            coEvery { hasActiveRemoteApplications(any()) } coAnswers {
                calls++
                if (calls == 1) {
                    firstEntered.complete(Unit)
                    releaseFirst.await()
                    true
                } else {
                    false
                }
            }
        }
        val repo = mockk<AccountRepository> {
            every { daos(accountA.npub) } returns relaxedApplicationDaos(applicationListDao = dao)
        }
        val events = mutableListOf<String>()
        val controller = ConnectivityServiceController(
            appContext = appContext,
            accountRepository = repo,
            isOfflineFlavor = { false },
            isServiceRunning = { false },
            savedAccounts = { listOf(accountA) },
            hasProxyRelays = { _, _ -> false },
            scheduleServiceStart = { events.add("start") },
            cancelPendingStartAndStopService = { events.add("stop") },
        )

        val first = async(start = CoroutineStart.UNDISPATCHED) { controller.sync() }
        firstEntered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { controller.sync() }
        assertEquals(1, calls)

        releaseFirst.complete(Unit)
        first.await()
        second.await()

        assertEquals(listOf("start", "stop"), events)
    }

    @Test
    fun `stop in flight followed by sync with active connection reschedules even while isRunning is still true`() = runBlocking {
        var hasRemote = false
        val dao = mockk<ApplicationListDao>(relaxed = true) {
            coEvery { hasActiveRemoteApplications(any()) } coAnswers { hasRemote }
        }
        val repo = mockk<AccountRepository> {
            every { daos(accountA.npub) } returns relaxedApplicationDaos(applicationListDao = dao)
        }
        var starts = 0
        var stops = 0
        val controller = ConnectivityServiceController(
            appContext = appContext,
            accountRepository = repo,
            isOfflineFlavor = { false },
            isServiceRunning = { true },
            savedAccounts = { listOf(accountA) },
            hasProxyRelays = { _, _ -> false },
            scheduleServiceStart = { starts++ },
            cancelPendingStartAndStopService = { stops++ },
        )

        controller.sync()
        assertEquals(1, stops)
        assertEquals(0, starts)

        hasRemote = true
        controller.sync()
        assertEquals(1, starts)

        controller.sync()
        assertEquals(1, starts)
    }

    @Test
    fun `shouldContinueRunning marks stopRequested so subsequent sync reschedules while isRunning is still true`() = runBlocking {
        var hasRemote = false
        val dao = mockk<ApplicationListDao>(relaxed = true) {
            coEvery { hasActiveRemoteApplications(any()) } coAnswers { hasRemote }
        }
        val repo = mockk<AccountRepository> {
            every { daos(accountA.npub) } returns relaxedApplicationDaos(applicationListDao = dao)
        }
        var starts = 0
        val controller = ConnectivityServiceController(
            appContext = appContext,
            accountRepository = repo,
            isOfflineFlavor = { false },
            isServiceRunning = { true },
            savedAccounts = { listOf(accountA) },
            hasProxyRelays = { _, _ -> false },
            scheduleServiceStart = { starts++ },
            cancelPendingStartAndStopService = {},
        )

        assertFalse(controller.shouldContinueRunning())

        hasRemote = true
        controller.sync()
        assertEquals(1, starts)

        assertTrue(controller.shouldContinueRunning())
        controller.sync()
        assertEquals(1, starts)
    }

    @Test
    fun `hasProxyRelays requires both remote pubkey and valid relay url`() {
        mockkStatic(android.util.Log::class)
        try {
            every { android.util.Log.d(any(), any()) } returns 0
            val prefs = FakePreferences()
            val ctx = mockk<Context> {
                every { getSharedPreferences(any(), any()) } returns prefs
            }

            assertFalse(hasProxyRelays(ctx, accountA.npub))

            prefs.values[AccountPrefKeys.PROXY_REMOTE_PUBKEY.key] = "ab".repeat(32)
            assertFalse(hasProxyRelays(ctx, accountA.npub))

            prefs.values[AccountPrefKeys.PROXY_RELAYS.key] = "   , not a url"
            assertFalse(hasProxyRelays(ctx, accountA.npub))

            prefs.values[AccountPrefKeys.PROXY_RELAYS.key] = "wss://relay.example.com/"
            assertTrue(hasProxyRelays(ctx, accountA.npub))

            prefs.values[AccountPrefKeys.PROXY_REMOTE_PUBKEY.key] = "   "
            assertFalse(hasProxyRelays(ctx, accountA.npub))
        } finally {
            unmockkStatic(android.util.Log::class)
        }
    }
}
