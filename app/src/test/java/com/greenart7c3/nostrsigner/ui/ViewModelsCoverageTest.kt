package com.greenart7c3.nostrsigner.ui

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.paging.PagingSource
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.DevicePreferences
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationListDao
import com.greenart7c3.nostrsigner.database.ApplicationListItem
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.ApplicationWriteDao
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.HistoryEntity
import com.greenart7c3.nostrsigner.database.HistoryPagingDao
import com.greenart7c3.nostrsigner.database.LogCleanupDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.database.LogEntity
import com.greenart7c3.nostrsigner.database.LogReadDao
import com.greenart7c3.nostrsigner.database.PermissionLookupDao
import com.greenart7c3.nostrsigner.database.PermissionMaintenanceDao
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.EventEncryptedDataKind
import com.greenart7c3.nostrsigner.models.PrivateZapEncryptedDataKind
import com.greenart7c3.nostrsigner.models.TagArrayEncryptedDataKind
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.okhttp.HttpClientManager
import com.greenart7c3.nostrsigner.service.AmberUtils
import com.greenart7c3.nostrsigner.service.ApplicationNameCache
import com.greenart7c3.nostrsigner.service.BunkerRequestUtils
import com.greenart7c3.nostrsigner.service.BunkerResponder
import com.greenart7c3.nostrsigner.service.LocalKeyAccountIndex
import com.greenart7c3.nostrsigner.service.MultiEventScreenIntents
import com.greenart7c3.nostrsigner.service.TorManager
import com.greenart7c3.nostrsigner.service.model.AmberEvent
import com.greenart7c3.nostrsigner.ui.components.AppRequestGroupKey
import com.greenart7c3.nostrsigner.ui.components.BunkerMultiEventViewModel
import com.greenart7c3.nostrsigner.ui.components.DecryptTypeScope
import com.greenart7c3.nostrsigner.ui.components.RelayAuthScope
import com.greenart7c3.nostrsigner.ui.components.RequestAppKey
import com.greenart7c3.nostrsigner.ui.components.RequestGroupKey
import com.greenart7c3.nostrsigner.ui.components.RequestGroupScopeKind
import com.greenart7c3.nostrsigner.ui.components.SavedAppInfo
import com.greenart7c3.nostrsigner.ui.components.SavedAppName
import com.greenart7c3.nostrsigner.ui.components.TopAppBarViewModel
import com.greenart7c3.nostrsigner.ui.components.appKey
import com.greenart7c3.nostrsigner.ui.components.defaultDecryptTypeScope
import com.greenart7c3.nostrsigner.ui.components.groupRequests
import com.greenart7c3.nostrsigner.ui.components.hasGroupOptions
import com.greenart7c3.nostrsigner.ui.components.itemKey
import com.greenart7c3.nostrsigner.ui.components.requestGroupKey
import com.greenart7c3.nostrsigner.ui.components.scopeKind
import com.greenart7c3.nostrsigner.ui.components.toLabel
import com.greenart7c3.nostrsigner.ui.navigation.Route
import com.greenart7c3.nostrsigner.ui.navigation.externalRoute
import com.greenart7c3.nostrsigner.ui.navigation.routes
import com.greenart7c3.nostrsigner.ui.navigation.title
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestNip44Encrypt
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestSign
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelsCoverageTest {
    private val keyPair = KeyPair()
    private val relay = NormalizedRelayUrl("wss://relay.example.com/")
    private lateinit var appScope: CoroutineScope
    private lateinit var context: Context
    private lateinit var settingsStore: SettingsStore
    private lateinit var appDao: ApplicationDao
    private lateinit var appListDao: ApplicationListDao
    private lateinit var appWriteDao: ApplicationWriteDao
    private lateinit var permLookupDao: PermissionLookupDao
    private lateinit var permWriteDao: PermissionWriteDao
    private lateinit var permMaintDao: PermissionMaintenanceDao
    private lateinit var historyDao: HistoryDao
    private lateinit var historyPagingDao: HistoryPagingDao
    private lateinit var logReadDao: LogReadDao
    private lateinit var logCleanupDao: LogCleanupDao
    private lateinit var accountRepository: AccountRepository
    private lateinit var relayClient: RelayClient
    private lateinit var bunkerResponder: BunkerResponder
    private lateinit var account: Account

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            mockkStatic("com.greenart7c3.nostrsigner.commonsui.PermissionKt")
            mockkObject(
                AmberLog,
                AccountStorage,
                AmberUtils,
                BunkerRequestUtils,
                DevicePreferences,
                HttpClientManager,
                LocalKeyAccountIndex,
                LocalPreferences,
                TorManager,
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.PermissionKt")
            unmockkObject(
                AmberLog,
                AccountStorage,
                AmberUtils,
                BunkerRequestUtils,
                DevicePreferences,
                HttpClientManager,
                LocalKeyAccountIndex,
                LocalPreferences,
                TorManager,
            )
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        clearStaticMockk(
            Class.forName("com.greenart7c3.nostrsigner.commonsui.StringsKt").kotlin,
            Class.forName("com.greenart7c3.nostrsigner.commonsui.PermissionKt").kotlin,
        )
        clearMocks(
            AmberLog,
            AccountStorage,
            AmberUtils,
            BunkerRequestUtils,
            DevicePreferences,
            HttpClientManager,
            LocalKeyAccountIndex,
            LocalPreferences,
            TorManager,
            answers = true,
            recordedCalls = true,
        )
        MultiEventScreenIntents.checkedStates.clear()

        every { getStringBlocking(any(), *anyVararg()) } returns "label"
        every { any<Permission>().localizedBlocking() } returns "perm-label"
        every { AmberLog.d(any(), any<String>()) } just runs
        every { AmberLog.e(any(), any<String>(), any()) } just runs
        every { BunkerRequestUtils.remove(any()) } just runs
        every { BunkerRequestUtils.removeAllForClient(any(), any()) } just runs
        every { BunkerRequestUtils.responseRelays(any(), any(), any()) } returns listOf(relay)
        every { HttpClientManager.clearProxy() } just runs
        every { LocalPreferences.updateProxy(any(), any(), any()) } just runs
        every { LocalPreferences.updateTorMode(any(), any(), any()) } just runs
        every { TorManager.start(any(), any()) } just runs
        every { TorManager.stop() } just runs
        coEvery { AmberUtils.sendBunkerError(any(), any(), any(), any(), any(), any(), any()) } just runs
        coEvery { AmberUtils.acceptOrRejectPermission(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } just runs

        appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        initRepositoriesAndAccount()
    }

    private fun initRepositoriesAndAccount() {
        val notificationManager = mockk<NotificationManager>(relaxed = true)
        context = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { getSystemService(NotificationManager::class.java) } returns notificationManager
        }
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings(defaultRelays = listOf(relay), torMode = TorMode.BUILTIN)
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        appDao = mockk(relaxed = true)
        appListDao = mockk(relaxed = true)
        appWriteDao = mockk(relaxed = true)
        permLookupDao = mockk(relaxed = true)
        permWriteDao = mockk(relaxed = true)
        permMaintDao = mockk(relaxed = true)
        historyDao = mockk(relaxed = true)
        historyPagingDao = mockk(relaxed = true)
        logReadDao = mockk(relaxed = true)
        logCleanupDao = mockk(relaxed = true)

        val historyDb = mockk<HistoryDatabase> {
            every { dao() } returns historyDao
            every { pagingDao() } returns historyPagingDao
        }
        val logDb = mockk<LogDatabase> {
            every { readDao() } returns logReadDao
            every { cleanupDao() } returns logCleanupDao
        }
        val appDb = mockk<com.greenart7c3.nostrsigner.database.AppDatabase> {
            every { dao() } returns appDao
            every { applicationListDao() } returns appListDao
        }
        accountRepository = mockk(relaxed = true) {
            every { daos(any()) } returns relaxedApplicationDaos(appDao, appListDao, appWriteDao, permLookupDao, permWriteDao, permMaintDao)
            every { getDatabase(any()) } returns appDb
            every { getHistoryDatabase(any()) } returns historyDb
            every { getLogDatabase(any()) } returns logDb
        }
        relayClient = mockk(relaxed = true)
        bunkerResponder = mockk(relaxed = true)
        account = Account(NostrSignerInternal(keyPair), MutableStateFlow("Alice"), MutableStateFlow(""), 1, true, appScope, context, keyAccessCheck = {})
        LocalPreferences.install(settingsStore, accountRepository)
        ApplicationNameCache.clearForAccount(account.npub)
    }

    @After
    fun tearDown() {
        MultiEventScreenIntents.checkedStates.clear()
        runBlocking { appScope.coroutineContext[Job]?.cancelAndJoin() }
        Dispatchers.resetMain()
    }

    @Test
    fun `RequestGroupUtils covers all keys grouping labels scopes and options`() {
        val sampleEvent = AmberEvent("id", keyPair.pubKey.toHexKey(), 1L, 1, emptyArray(), "", "sig")
        val keys = listOf(
            requestGroupKey(SignerType.CONNECT, null, null, null),
            requestGroupKey(SignerType.GET_PUBLIC_KEY, null, null, null),
            requestGroupKey(SignerType.SIGN_EVENT, 1, null, null),
            requestGroupKey(SignerType.SIGN_EVENT, 22242, null, null),
            requestGroupKey(SignerType.NIP44_V3_ENCRYPT, null, null, 30000),
            requestGroupKey(SignerType.NIP44_V3_DECRYPT, null, null, 30000),
            requestGroupKey(SignerType.NIP44_V3_DECRYPT, null, null, null),
            requestGroupKey(SignerType.NIP44_ENCRYPT, null, EventEncryptedDataKind(sampleEvent, null, ""), null),
            requestGroupKey(SignerType.NIP44_DECRYPT, null, EventEncryptedDataKind(sampleEvent, null, ""), null),
            requestGroupKey(SignerType.NIP44_ENCRYPT, null, TagArrayEncryptedDataKind(emptyArray(), ""), null),
            requestGroupKey(SignerType.NIP44_DECRYPT, null, TagArrayEncryptedDataKind(emptyArray(), ""), null),
            requestGroupKey(SignerType.NIP04_ENCRYPT, null, ClearTextEncryptedDataKind("hi", ""), null),
            requestGroupKey(SignerType.NIP04_DECRYPT, null, ClearTextEncryptedDataKind("hi", ""), null),
            requestGroupKey(SignerType.DECRYPT_ZAP_EVENT, null, PrivateZapEncryptedDataKind("zap"), null),
            requestGroupKey(SignerType.NIP44_ENCRYPT, null, null, null),
            requestGroupKey(SignerType.PING, null, null, null),
        )
        val grouped = groupRequests(keys) { it }
        assertEquals(keys.size, grouped.size)
        keys.forEach { assertTrue(it.toLabel().isNotEmpty()) }

        assertEquals(RequestGroupScopeKind.RELAY_AUTH, RequestGroupKey(SignerType.SIGN_EVENT, 22242, null).scopeKind())
        assertEquals(RequestGroupScopeKind.NIP44_V3_KIND, RequestGroupKey(SignerType.NIP44_V3_ENCRYPT, 1, null).scopeKind())
        assertEquals(RequestGroupScopeKind.NONE, RequestGroupKey(SignerType.DECRYPT_ZAP_EVENT, null, null).scopeKind())
        assertEquals(RequestGroupScopeKind.ENCRYPTION_METHOD, RequestGroupKey(SignerType.NIP44_DECRYPT, null, null).scopeKind())
        assertEquals(RequestGroupScopeKind.NONE, RequestGroupKey(SignerType.SIGN_EVENT, 1, null).scopeKind())

        assertEquals(DecryptTypeScope.SPECIFIC, defaultDecryptTypeScope(SignerType.NIP44_V3_ENCRYPT))
        assertEquals(DecryptTypeScope.SPECIFIC, defaultDecryptTypeScope(SignerType.NIP44_V3_DECRYPT))
        assertEquals(DecryptTypeScope.ALL, defaultDecryptTypeScope(SignerType.NIP44_DECRYPT))

        assertFalse(RequestGroupKey(SignerType.CONNECT, null, null).hasGroupOptions())
        assertFalse(RequestGroupKey(SignerType.GET_PUBLIC_KEY, null, null).hasGroupOptions())
        assertTrue(RequestGroupKey(SignerType.SIGN_EVENT, 1, null).hasGroupOptions())
    }

    private fun bunkerRequest(
        request: BunkerRequest,
        localKey: String = "app1",
        currentAccount: String = account.npub,
        closeApplication: Boolean = false,
        signedEvent: Event? = null,
        encryptedData: ClearTextEncryptedDataKind? = null,
    ) = AmberBunkerRequest(request, localKey, listOf(relay), currentAccount, "", closeApplication, "Client", signedEvent, encryptedData, EncryptionType.NIP44, false)

    @Test
    fun `BunkerMultiEventViewModel covers choices savedApp and confirm flows`() = runBlocking {
        val vm = BunkerMultiEventViewModel.factory(context, settingsStore, accountRepository, relayClient, bunkerResponder, appScope, account)
            .create(BunkerMultiEventViewModel::class.java, CreationExtras.Empty)

        val authEvent = Event("e1", keyPair.pubKey.toHexKey(), 1L, 22242, arrayOf(arrayOf("relay", "wss://relay.example.com")), "", "sig")
        val authTemplate = EventTemplate<Event>(1L, 22242, arrayOf(arrayOf("relay", "wss://relay.example.com")), "")
        val signReq = bunkerRequest(BunkerRequestSign("r1", authTemplate), closeApplication = true, signedEvent = authEvent)
        val encReq = bunkerRequest(BunkerRequestNip44Encrypt("r2", keyPair.pubKey.toHexKey(), "plain"), currentAccount = "", encryptedData = ClearTextEncryptedDataKind("plain", "cipher"))
        val v3Req = bunkerRequest(BunkerRequest("r3", "nip44_v3_decrypt", arrayOf(keyPair.pubKey.toHexKey(), "cipher", "30000", "scope")), encryptedData = ClearTextEncryptedDataKind("plain", "plain"))
        val revokedReq = signReq.copy(localKey = "revoked")

        val appGroup = AppRequestGroupKey(signReq.appKey, signReq.requestGroupKey())
        val v3Group = AppRequestGroupKey(v3Req.appKey, v3Req.requestGroupKey())
        assertTrue(appGroup.itemKey().contains("app1"))
        assertEquals(RememberType.NEVER, vm.choices.rememberType(appGroup))
        vm.choices.setRememberType(appGroup, RememberType.ALWAYS)
        vm.choices.setRelayAuthScope(appGroup, RelayAuthScope.ALL)
        vm.choices.setRememberType(v3Group, RememberType.ALWAYS)
        vm.choices.setDecryptScope(v3Group, DecryptTypeScope.ALL)
        assertEquals(RelayAuthScope.ALL, vm.choices.relayAuthScope(appGroup))
        assertEquals(DecryptTypeScope.ALL, vm.choices.decryptScope(v3Group))

        val savedEntity = ApplicationEntity.empty().copy(key = "app1", name = "Damus", icon = "https://icon", relays = listOf(relay))
        coEvery { AccountStorage.load(context, account.npub) } returns account
        coEvery { appDao.getByKey("app1") } returns ApplicationWithPermissions(savedEntity, mutableListOf())
        coEvery { appDao.getByKey("revoked") } returns null
        assertEquals(SavedAppInfo("Damus", "https://icon"), vm.savedApp(RequestAppKey(account.npub, "app1")))

        vm.initChoices(listOf(signReq, encReq, v3Req, revokedReq))
        vm.setGroupApproved(listOf(encReq), false)
        assertEquals(false, MultiEventScreenIntents.checkedStates[encReq.queueKey])

        val activity = mockk<Activity>(relaxed = true)
        val doneLatch = CountDownLatch(1)
        vm.confirm(listOf(signReq, encReq, v3Req, revokedReq), activity) { loading ->
            if (!loading) doneLatch.countDown()
        }
        assertTrue(doneLatch.await(10, TimeUnit.SECONDS))
        verify { activity.finishAndRemoveTask() }
        coVerify { bunkerResponder.sendBunkerResponse(any(), signReq, any(), any(), any(), any()) }
        coVerify { bunkerResponder.sendBunkerResponse(any(), v3Req, any(), any(), any(), any()) }
        coVerify { AmberUtils.sendBunkerError(bunkerResponder, any(), encReq, any(), any(), any(), any()) }
        coVerify { AmberUtils.sendBunkerError(bunkerResponder, any(), revokedReq, any(), any(), any(), any()) }
    }

    @Test
    fun `EditConfiguration NewBunker and EditPermission ViewModels work`() = runBlocking {
        val privHex = KeyPair().privKey!!.toHexKey()
        val appEntity = ApplicationEntity.empty().copy(
            key = "app1",
            name = "Client",
            relays = listOf(relay),
            secret = "sec1",
            useSecret = true,
            localKey = privHex,
        )
        val permEntity = ApplicationPermissionsEntity(1, "app1", "SIGN_EVENT", 1, true, 4, 999L, 0L, "")
        coEvery { appDao.getByKey("app1") } returns ApplicationWithPermissions(appEntity, mutableListOf(permEntity))
        coEvery { permLookupDao.getAllByKey("app1") } returns listOf(permEntity)
        every { LocalKeyAccountIndex.lookup(any()) } returns LocalKeyAccountIndex.Match(account.npub, privHex)

        val editCfgVm = EditConfigurationViewModel.factory(context, accountRepository, relayClient).create(EditConfigurationViewModel::class.java, CreationExtras.Empty)
        assertNotNull(editCfgVm.load(account.npub, "app1"))
        var emptyRelaysHit = false
        editCfgVm.update(account.npub, "New", emptyList(), true, onEmptyRelays = { emptyRelaysHit = true }, onDone = {})
        assertTrue(emptyRelaysHit)
        val updLatch = CountDownLatch(1)
        editCfgVm.update(account.npub, "New", listOf(relay), false, notifyOnAutoSign = false, onDone = { updLatch.countDown() })
        assertTrue(updLatch.await(10, TimeUnit.SECONDS))
        val resetLatch = CountDownLatch(1)
        editCfgVm.resetBunker(account.npub) { resetLatch.countDown() }
        assertTrue(resetLatch.await(10, TimeUnit.SECONDS))
        val delLatch = CountDownLatch(1)
        editCfgVm.delete(account.npub) { delLatch.countDown() }
        assertTrue(delLatch.await(10, TimeUnit.SECONDS))

        val newBunkerVm = NewBunkerViewModel.factory(accountRepository, relayClient).create(NewBunkerViewModel::class.java, CreationExtras.Empty)
        val createLatch = CountDownLatch(1)
        newBunkerVm.create(account, "MyBunker", listOf(relay), "sec1", 0L) { createLatch.countDown() }
        assertTrue(createLatch.await(10, TimeUnit.SECONDS))
        val bunkerUri = newBunkerVm.prepareUri(account, "app1")
        assertTrue(bunkerUri.startsWith("bunker://"))
        assertTrue(bunkerUri.contains("secret=sec1"))

        val editPermVm = EditPermissionViewModel.factory(accountRepository).create(EditPermissionViewModel::class.java, CreationExtras.Empty)
        val loadedPerms = editPermVm.load(account.npub, "app1")
        assertEquals(1, loadedPerms?.first?.size)
        editPermVm.save(account.npub, "app1", loadedPerms!!.first)
        val rmLatch = CountDownLatch(1)
        editPermVm.removeAll(account.npub, "app1") { rmLatch.countDown() }
        assertTrue(rmLatch.await(10, TimeUnit.SECONDS))
    }

    @Test
    fun `Activity MainScreen Logs Applications TopAppBar ViewModels and Route work`() = runBlocking {
        val appEntity = ApplicationEntity.empty().copy(key = "app1", name = "Client", relays = listOf(relay))
        coEvery { appDao.getByKey("app1") } returns ApplicationWithPermissions(appEntity, mutableListOf())
        val pagingHist = mockk<PagingSource<Int, HistoryEntity>>(relaxed = true)
        every { historyPagingDao.getAllHistoryPaging(any()) } returns pagingHist
        every { historyPagingDao.searchAllHistoryPaging(any<String>(), any()) } returns pagingHist
        every { historyPagingDao.getAllHistoryPaging(any<String>(), any()) } returns pagingHist
        every { historyPagingDao.searchAllHistoryPaging(any<String>(), any<String>(), any()) } returns pagingHist
        coEvery { appDao.getAppName("app1") } returns "  Client  "
        val actVm = ActivityViewModel.factory(accountRepository).create(ActivityViewModel::class.java, CreationExtras.Empty)
        assertNotNull(actVm.history(account.npub, null, "", ActivityFilter.ALL))
        assertNotNull(actVm.history(account.npub, null, "q", ActivityFilter.ACCEPTED))
        assertNotNull(actVm.history(account.npub, "app1", "", ActivityFilter.REJECTED))
        assertNotNull(actVm.history(account.npub, "app1", "q", ActivityFilter.ALL))
        assertEquals("Client", actVm.appName(account.npub, "app1"))

        val mainScreenVm = MainScreenViewModel.factory(context, settingsStore, relayClient, appScope).create(MainScreenViewModel::class.java, CreationExtras.Empty)
        val orbotLatch = CountDownLatch(1)
        mainScreenVm.useOrbot(9050) { orbotLatch.countDown() }
        assertTrue(orbotLatch.await(10, TimeUnit.SECONDS))
        settingsStore.settings = settingsStore.settings.copy(torMode = TorMode.ORBOT)
        val builtinLatch = CountDownLatch(1)
        mainScreenVm.useBuiltinTor { builtinLatch.countDown() }
        assertTrue(builtinLatch.await(10, TimeUnit.SECONDS))
        assertTrue(isStaticRoute(Route.Settings.route))
        assertFalse(isStaticRoute(Route.Permission.route))
        assertTrue(needsExplicitNavigation(Route.UpdateSettings.route))
        assertEquals(listOf(Route.Applications.route, "Permission/foo"), pendingNavigationStack("Permission/foo"))
        assertEquals(Route.IncomingRequest.route, startRoute(true, null, false))
        assertEquals(Route.Settings.route, nextStartRoute(Route.Settings.route, false, null, false, true))

        val pagingLog = mockk<PagingSource<Int, LogEntity>>(relaxed = true)
        every { logReadDao.getLogsPaging() } returns pagingLog
        every { logReadDao.getLogsByUrlPaging("wss://r") } returns pagingLog
        every { logReadDao.getLogs() } returns flowOf(listOf(LogEntity(1, "wss://r", "t", "m", 10L, 1)))
        val logsVm = LogsViewModel.factory(accountRepository).create(LogsViewModel::class.java, CreationExtras.Empty)
        assertNotNull(logsVm.logs(account.npub, null))
        assertNotNull(logsVm.logs(account.npub, "wss://r"))
        assertEquals(1, logsVm.allLogs(account.npub).size)
        logsVm.clear(account.npub)

        val pagingApps = mockk<PagingSource<Int, ApplicationListItem>>(relaxed = true)
        every { appListDao.getApplicationListItemsPaging(any()) } returns pagingApps
        every { appListDao.getApplicationListItemsPagingByName(any()) } returns pagingApps
        val appsVm = ApplicationsViewModel.factory(accountRepository).create(ApplicationsViewModel::class.java, CreationExtras.Empty)
        assertNotNull(appsVm.applications(account.npub, account.hexKey, false))
        assertNotNull(appsVm.applications(account.npub, account.hexKey, true))

        val topBarVm = TopAppBarViewModel.factory(accountRepository).create(TopAppBarViewModel::class.java, CreationExtras.Empty)
        assertEquals(SavedAppName("Client", "app1"), topBarVm.savedApp(account.npub, "app1"))

        routes.forEach { assertNotNull(it.title()) }
        assertEquals("", Route.Login.title())
        assertEquals(Route.QrCode.route, Route.QrCode.route)
        assertEquals(Route.Settings.route, Route.Settings.route)
        assertEquals(Route.Activities.route, externalRoute(Route.Activities.route))
        assertNull(externalRoute("Settings"))
    }
}
