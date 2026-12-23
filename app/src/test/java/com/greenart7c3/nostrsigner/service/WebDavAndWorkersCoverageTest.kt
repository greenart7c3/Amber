package com.greenart7c3.nostrsigner.service

import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.AccountPreferences
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.AppDatabase
import com.greenart7c3.nostrsigner.database.BunkerEventDao
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.database.LogRetentionManager
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.okhttp.HttpClientManager
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebDavAndWorkersCoverageTest {
    private lateinit var amber: Amber
    private lateinit var workManager: WorkManager
    private lateinit var workerParams: WorkerParameters
    private lateinit var settingsStore: SettingsStore
    private lateinit var relayClient: RelayClient

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(
                AmberLog,
                BuildFlavorChecker,
                SavedAccounts,
                AccountPreferences,
                AccountStorage,
                ApplicationBackup,
                LogRetentionManager,
                WorkManager.Companion,
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkObject(
                AmberLog,
                BuildFlavorChecker,
                SavedAccounts,
                AccountPreferences,
                AccountStorage,
                ApplicationBackup,
                LogRetentionManager,
                WorkManager.Companion,
            )
        }
    }

    @Before
    fun setUp() {
        clearMocks(
            AmberLog,
            BuildFlavorChecker,
            SavedAccounts,
            AccountPreferences,
            AccountStorage,
            ApplicationBackup,
            LogRetentionManager,
            WorkManager.Companion,
            answers = true,
            recordedCalls = true,
        )
        HttpClientManager.clearProxy()

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { BuildFlavorChecker.isFdroidBuild() } returns false

        workManager = mockk(relaxed = true)
        every { WorkManager.getInstance(any()) } returns workManager
        workerParams = mockk(relaxed = true)
        amber = mockk(relaxed = true) {
            every { applicationContext } returns this
        }
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings(torMode = TorMode.DISABLED, proxyPort = 9050)
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        relayClient = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        HttpClientManager.clearProxy()
    }

    private fun stubClient(code: Int, bodyText: String = "", message: String = "OK"): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(message)
                .body(bodyText.toResponseBody("application/octet-stream".toMediaType()))
                .build()
        }
        .build()

    @Test
    fun `WebDavService createClient configures direct NAS timeouts and Tor proxy enforcement`() {
        assertFalse(webDavUsesProxy(isPrivateAddress = true, torMode = TorMode.BUILTIN))
        assertFalse(webDavUsesProxy(isPrivateAddress = false, torMode = TorMode.DISABLED))
        assertTrue(webDavUsesProxy(isPrivateAddress = false, torMode = TorMode.BUILTIN))

        val service = WebDavService(settingsStore, relayClient)
        val localClient = service.createClient("https://192.168.1.5/dav")
        assertEquals(30_000, localClient.connectTimeoutMillis)
        assertEquals(60_000, localClient.readTimeoutMillis)
        assertFalse(localClient.followSslRedirects)

        settingsStore.settings = settingsStore.settings.copy(torMode = TorMode.BUILTIN)
        every { relayClient.isSocksProxyAlive("127.0.0.1", 9050) } returns false
        assertTrue(runCatching { service.createClient("https://dav.example.com/dav") }.isFailure)

        every { relayClient.isSocksProxyAlive("127.0.0.1", 9050) } returns true
        assertTrue(runCatching { service.createClient("https://dav.example.com/dav") }.isFailure)

        HttpClientManager.setDefaultProxyOnPort(9050)
        val torClient = service.createClient("https://dav.example.com/dav")
        assertNotNull(torClient.proxy)
        assertEquals(30_000, torClient.connectTimeoutMillis)
    }

    @Test
    fun `WebDavService upload download and testConnection handle all status codes and errors`() {
        val service = spyk(WebDavService(settingsStore, relayClient))

        every { service.createClient(any()) } returns stubClient(201)
        assertTrue(service.uploadFile("https://dav.example.com/dav", "u", "p", "a.json", "data").isSuccess)

        every { service.createClient(any()) } returns stubClient(500, message = "Err")
        assertTrue(service.uploadFile("https://dav.example.com/dav", "u", "p", "a.json", "data").isFailure)

        every { service.createClient(any()) } returns stubClient(200, bodyText = "downloaded")
        assertEquals("downloaded", service.downloadLatestFile("https://dav.example.com/dav", "u", "p", "a.json").getOrThrow())

        every { service.createClient(any()) } returns stubClient(404, message = "Not Found")
        assertTrue(service.downloadLatestFile("https://dav.example.com/dav", "u", "p", "a.json").isFailure)

        every { service.createClient(any()) } returns stubClient(207)
        assertTrue(service.testConnection("https://dav.example.com/dav/", "u", "p").isSuccess)

        every { service.createClient(any()) } returns stubClient(405)
        assertTrue(service.testConnection("https://dav.example.com/dav", "u", "p").isSuccess)

        every { service.createClient(any()) } returns stubClient(401)
        val authErr = service.testConnection("https://dav.example.com/dav", "u", "p").exceptionOrNull()
        assertTrue(authErr?.message?.contains("Authentication failed") == true)

        every { service.createClient(any()) } returns stubClient(503, message = "Down")
        assertTrue(service.testConnection("https://dav.example.com/dav", "u", "p").isFailure)

        every { service.createClient(any()) } throws IllegalArgumentException("bad url")
        assertTrue(service.uploadFile("http://bad", "u", "p", "a.json", "data").isFailure)
        assertTrue(service.downloadLatestFile("http://bad", "u", "p", "a.json").isFailure)
        assertTrue(service.testConnection("http://bad", "u", "p").isFailure)
    }

    @Test
    fun `BackupApplicationsWorker doWork schedule and cancel handle offline locked and enabled accounts`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val worker = BackupApplicationsWorker(amber, workerParams)

        every { BuildFlavorChecker.isOfflineFlavor() } returns true
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        BackupApplicationsWorker.schedule(amber)
        BackupApplicationsWorker.cancel(amber)
        verify(exactly = 0) { workManager.enqueueUniquePeriodicWork(any(), any(), any()) }
        verify(exactly = 0) { workManager.cancelUniqueWork(any()) }

        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { SavedAccounts.all(any()) } returns listOf(AccountInfo(acc.npub, false), AccountInfo("npub1disabled", false))
        every { AccountPreferences.getBackupApplications(any(), acc.npub) } returns true
        every { AccountPreferences.getBackupApplications(any(), "npub1disabled") } returns false
        coEvery { AccountStorage.load(any(), acc.npub) } returns acc
        coEvery { ApplicationBackup.publishBackup(acc.npub, acc, any(), any(), any()) } returns true
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        coVerify(exactly = 1) { ApplicationBackup.publishBackup(acc.npub, acc, any(), any(), any()) }

        coEvery { ApplicationBackup.publishBackup(acc.npub, acc, any(), any(), any()) } throws SecurityException("locked")
        assertEquals(ListenableWorker.Result.retry(), worker.doWork())

        coEvery { ApplicationBackup.publishBackup(acc.npub, acc, any(), any(), any()) } throws IllegalStateException("other")
        assertEquals(ListenableWorker.Result.success(), worker.doWork())

        BackupApplicationsWorker.schedule(amber)
        BackupApplicationsWorker.cancel(amber)
        verify(exactly = 1) { workManager.enqueueUniquePeriodicWork("BackupApplicationsWorker", any(), any()) }
        verify(exactly = 1) { workManager.cancelUniqueWork("BackupApplicationsWorker") }
    }

    @Test
    fun `ClearLogsWorker prunes deletes expired apps refreshes filters catches errors and schedules`() = runTest {
        val daos = relaxedApplicationDaos()
        val bunkerEventDao = mockk<BunkerEventDao>(relaxed = true)
        val appDb = mockk<AppDatabase>(relaxed = true) { every { bunkerEventDao() } returns bunkerEventDao }
        val logDao = mockk<LogDao>(relaxed = true)
        val logDb = mockk<LogDatabase>(relaxed = true) { every { dao() } returns logDao }

        every { amber.accountDatabases.getDatabase("npub1a") } returns appDb
        every { amber.accountDatabases.daos("npub1a") } returns daos
        every { amber.accountDatabases.getLogDatabase("npub1a") } returns logDb
        every { amber.accountDatabases.getDatabase("npub1err") } throws IllegalStateException("db broken")
        every { SavedAccounts.all(any()) } returns listOf(AccountInfo("npub1a", false), AccountInfo("npub1err", false))
        coEvery { LogRetentionManager.prune(any(), any(), any()) } returns Unit
        coEvery { bunkerEventDao.deleteOld(any()) } returns 5
        coEvery { daos.permissionMaintenanceDao.deleteOldApplications(any()) } returns 2

        val worker = ClearLogsWorker(amber, workerParams)
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        coVerify(exactly = 1) { daos.permissionMaintenanceDao.updateExpiredPermissions(any()) }
        coVerify(exactly = 1) { logDao.insertLogIfEnabled(match { it.type == "deleteApplications" }) }
        coVerify(exactly = 1) { amber.relayClient.checkForNewRelaysAndUpdateAllFilters(any()) }

        ClearLogsWorker.schedule(amber)
        verify(exactly = 1) { workManager.enqueueUniqueWork("ClearLogsWorkerOneTime", any(), any<androidx.work.OneTimeWorkRequest>()) }
        verify(exactly = 1) { workManager.enqueueUniquePeriodicWork("ClearLogsWorker", any(), any()) }
    }

    @Test
    fun `UpdateCheckWorker handles offline fdroid disabled setting checking state error and schedule`() = runTest {
        val worker = UpdateCheckWorker(amber, workerParams)

        every { BuildFlavorChecker.isFdroidBuild() } returns true
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        UpdateCheckWorker.schedule(amber)
        verify(exactly = 0) { workManager.enqueueUniquePeriodicWork(any(), any(), any()) }

        every { BuildFlavorChecker.isFdroidBuild() } returns false
        every { amber.settings } returns AmberSettings(autoCheckUpdates = false)
        assertEquals(ListenableWorker.Result.success(), worker.doWork())

        every { amber.settings } returns AmberSettings(autoCheckUpdates = true)
        every { amber.zapstoreUpdater } returns null
        assertEquals(ListenableWorker.Result.success(), worker.doWork())

        val checkingFlow = MutableStateFlow(false)
        val updater = mockk<ZapstoreUpdater>(relaxed = true) {
            every { isChecking } returns checkingFlow
        }
        every { amber.zapstoreUpdater } returns updater
        coEvery { amber.maybeCheckForUpdates() } answers { checkingFlow.value = false }
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        coVerify(exactly = 1) { amber.maybeCheckForUpdates() }

        coEvery { amber.maybeCheckForUpdates() } throws IllegalStateException("net err")
        assertEquals(ListenableWorker.Result.success(), worker.doWork())

        UpdateCheckWorker.schedule(amber)
        verify(exactly = 1) { workManager.enqueueUniquePeriodicWork("UpdateCheckWorker", any(), any()) }
    }
}
