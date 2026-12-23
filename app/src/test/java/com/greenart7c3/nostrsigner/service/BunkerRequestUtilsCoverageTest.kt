package com.greenart7c3.nostrsigner.service

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.SignerActivity
import com.greenart7c3.nostrsigner.common.BUNKER_REPLY_ATTEMPTS
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.HistoryEntity
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.BunkerClientMetadata
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.relays.AmberListenerSingleton
import com.greenart7c3.nostrsigner.ui.RememberType
import com.greenart7c3.nostrsigner.ui.ToastManager
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestPing
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BunkerRequestUtilsCoverageTest {
    private val relayA = NormalizedRelayUrl("wss://relay-a.example.com/")
    private val relayB = NormalizedRelayUrl("wss://relay-b.example.com/")
    private val clientKeyPair = KeyPair()
    private val clientPubKey = clientKeyPair.pubKey.toHexKey()

    private lateinit var appContext: Context
    private lateinit var nm: NotificationManager
    private lateinit var settingsStore: SettingsStore
    private lateinit var accountRepository: AccountRepository
    private lateinit var relayClient: RelayClient
    private lateinit var nostrClient: NostrClient
    private lateinit var localBunkerRelay: LocalBunkerRelayServer
    private lateinit var logDao: LogDao
    private lateinit var historyDao: HistoryDao
    private lateinit var autoSignNotifier: AutoSignNotifier

    companion object {
        private const val PUBLISH_EXT = "com.vitorpamplona.quartz.nip01Core.relay.client.accessories.NostrClientPublishExtKt"
        private const val STRINGS_KT = "com.greenart7c3.nostrsigner.commonsui.StringsKt"

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, ToastManager, AmberListenerSingleton, NotificationUtils)
            mockkStatic(PUBLISH_EXT, STRINGS_KT)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic(PUBLISH_EXT, STRINGS_KT)
            unmockkObject(AmberLog, ToastManager, AmberListenerSingleton, NotificationUtils)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, ToastManager, AmberListenerSingleton, NotificationUtils, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName(PUBLISH_EXT).kotlin,
            Class.forName(STRINGS_KT).kotlin,
        )
        BunkerRequestUtils.clearRequests()

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { getStringBlocking(any(), *anyVararg()) } returns "msg"
        every { ToastManager.toast(any(), any()) } returns Unit
        every { AmberListenerSingleton.showErrorMessage(any()) } returns Unit
        every { NotificationUtils.cancelBunkerNotifications(any()) } returns Unit

        nm = mockk(relaxed = true)
        appContext = mockk(relaxed = true) {
            every { getSystemService(Context.NOTIFICATION_SERVICE) } returns nm
        }
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings(defaultRelays = listOf(relayA), privacyMode = false)
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        logDao = mockk(relaxed = true)
        historyDao = mockk(relaxed = true)
        val logDb = mockk<LogDatabase>(relaxed = true) { every { dao() } returns logDao }
        val historyDb = mockk<HistoryDatabase>(relaxed = true) { every { dao() } returns historyDao }
        accountRepository = mockk(relaxed = true) {
            every { getLogDatabase(any()) } returns logDb
            every { getHistoryDatabase(any()) } returns historyDb
            coEvery { getSavedRelays(any()) } returns emptySet()
        }
        nostrClient = mockk(relaxed = true)
        relayClient = mockk(relaxed = true) {
            every { client } returns nostrClient
        }
        localBunkerRelay = mockk(relaxed = true) {
            every { newBunkerRelays() } returns listOf(relayA)
        }
        autoSignNotifier = mockk(relaxed = true)
        coEvery { nostrClient.publishAndConfirm(any(), any(), any(), any()) } returns true
    }

    @After
    fun tearDown() {
        BunkerRequestUtils.clearRequests()
    }

    private fun responder(scope: TestScope, activity: Activity? = null): BunkerResponder = BunkerResponder(
        appContext = appContext,
        settingsStore = settingsStore,
        accountRepository = accountRepository,
        relayClient = relayClient,
        scope = scope,
        localBunkerRelay = localBunkerRelay,
        autoSignNotifier = autoSignNotifier,
        currentActivity = { activity },
    )

    private fun makeRequest(
        request: BunkerRequest,
        localKey: String = clientPubKey,
        relays: List<NormalizedRelayUrl> = listOf(relayA),
        account: String = "npub1test",
        encryptionType: EncryptionType = EncryptionType.NIP44,
        isNostrConnectUri: Boolean = false,
        signerPrivKey: String = "",
        signedEvent: Event? = null,
        clientMetadata: BunkerClientMetadata? = null,
    ) = AmberBunkerRequest(
        request = request,
        localKey = localKey,
        relays = relays,
        currentAccount = account,
        nostrConnectSecret = "",
        closeApplication = false,
        name = "App",
        signedEvent = signedEvent,
        encryptedData = null,
        encryptionType = encryptionType,
        isNostrConnectUri = isNostrConnectUri,
        signerPrivKey = signerPrivKey,
        clientMetadata = clientMetadata,
    )

    private fun savedApp(
        key: String = clientPubKey,
        account: Account,
        localKey: String = "",
        secret: String = "",
        relays: List<NormalizedRelayUrl> = listOf(relayA),
    ) = ApplicationWithPermissions(
        application = ApplicationEntity(
            key = key,
            name = "SavedApp",
            relays = relays,
            url = "",
            icon = "",
            description = "",
            pubKey = account.hexKey,
            isConnected = true,
            secret = secret,
            useSecret = secret.isNotBlank(),
            signPolicy = 0,
            closeApplication = true,
            deleteAfter = 0L,
            lastUsed = 0L,
            localKey = localKey,
        ),
        permissions = mutableListOf(),
    )

    @Test
    fun `getDataFromBunker serializes valid sign_event JSON`() {
        val json = """{"id":"","pubkey":"${"aa".repeat(32)}","created_at":100,"kind":1,"tags":[],"content":"hello","sig":""}"""
        val req = mockk<BunkerRequest>(relaxed = true) {
            every { method } returns "sign_event"
            every { params } returns arrayOf(json)
        }
        val result = BunkerRequestUtils.getDataFromBunker(req)
        assertTrue(result.contains("\"content\":\"hello\""))
        assertTrue(result.contains("\"kind\":1"))
    }

    @Test
    fun `removeAllForClient cancels bunker notifications when queue becomes empty`() {
        val req = makeRequest(BunkerRequestPing("p1"))
        BunkerRequestUtils.addRequest(req)

        BunkerRequestUtils.removeAllForClient(appContext, clientPubKey)

        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
        verify(exactly = 1) { NotificationUtils.cancelBunkerNotifications(nm) }
    }

    @Test
    fun `finishRequest closes SignerActivity and respects closeApplication for regular Activity`() = runTest {
        val signerActivity = mockk<SignerActivity>(relaxed = true)
        val req1 = makeRequest(BunkerRequestPing("p1"))
        BunkerRequestUtils.addRequest(req1)
        responder(this, signerActivity).finishRequest(req1, closeApplication = false)
        verify(exactly = 1) { signerActivity.intent = null }
        verify(exactly = 1) { signerActivity.finishAndRemoveTask() }

        val plainActivity = mockk<Activity>(relaxed = true)
        val req2 = makeRequest(BunkerRequestPing("p2"))
        BunkerRequestUtils.addRequest(req2)
        responder(this, plainActivity).finishRequest(req2, closeApplication = false)
        verify(exactly = 1) { plainActivity.intent = null }
        verify(exactly = 0) { plainActivity.finishAndRemoveTask() }

        val req3 = makeRequest(BunkerRequestPing("p3"))
        BunkerRequestUtils.addRequest(req3)
        responder(this, plainActivity).finishRequest(req3, closeApplication = true)
        verify(exactly = 1) { plainActivity.finishAndRemoveTask() }
    }

    @Test
    fun `sendBunkerResponse handles empty relays with privacyMode off and on`() = runTest {
        val account = newTestAccount(backgroundScope)
        val req = makeRequest(BunkerRequestPing("p1"))
        val resp = BunkerResponse("p1", "pong", null)
        var done = false
        var loading = true

        responder(this).sendBunkerResponse(account, req, resp, emptyList(), { loading = it }, { done = it })
        assertTrue(done)
        assertFalse(loading)
        coVerify(exactly = 1) { logDao.insertLogIfEnabled(any()) }

        settingsStore.settings = settingsStore.settings.copy(privacyMode = true)
        responder(this).sendBunkerResponse(account, req, resp, emptyList(), {}, {})
        coVerify(exactly = 1) { logDao.insertLogIfEnabled(any()) }
    }

    @Test
    fun `sendBunkerResponse encrypts via legacyConnectionReplyKey for NIP44 and NIP04 and reports failure`() = runTest {
        val account = newTestAccount(backgroundScope)
        val nip44Req = makeRequest(BunkerRequestPing("p44"), encryptionType = EncryptionType.NIP44)
        var ok = false
        responder(this).sendBunkerResponse(account, nip44Req, BunkerResponse("p44", "pong", null), listOf(relayA), {}, { ok = it }, attempts = 1)
        advanceUntilIdle()
        assertTrue(ok)
        coVerify(atLeast = 1) { logDao.insertLogIfEnabled(any()) }

        val nip04Req = makeRequest(BunkerRequestPing("p04"), encryptionType = EncryptionType.NIP04)
        ok = false
        responder(this).sendBunkerResponse(account, nip04Req, BunkerResponse("p04", "pong", null), listOf(relayA), {}, { ok = it }, attempts = 1)
        advanceUntilIdle()
        assertTrue(ok)

        coEvery { nostrClient.publishAndConfirm(any(), any(), any(), any()) } returns false
        val connKeyHex = KeyPair().privKey!!.toHexKey()
        val connReq = makeRequest(BunkerRequestPing("pFail"), signerPrivKey = connKeyHex)
        var failedResult: Boolean? = null
        responder(this).sendBunkerResponse(account, connReq, BunkerResponse("pFail", "pong", null), listOf(relayA), {}, { failedResult = it }, attempts = 1)
        advanceUntilIdle()
        assertEquals(false, failedResult)
        verify(exactly = 1) { AmberListenerSingleton.showErrorMessage(appContext) }
    }

    @Test
    fun `sendResult creates new nostrconnect app deletes oldKey configures policy and subscribes relays`() = runTest(StandardTestDispatcher()) {
        val account = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        coEvery { daos.applicationDao.getByKey(any()) } returns null
        every { accountRepository.daos(account.npub) } returns daos

        val connectReq = makeRequest(
            request = BunkerRequestConnect("c1", clientPubKey, "sec1", null),
            relays = listOf(relayB),
            account = account.npub,
            isNostrConnectUri = true,
            clientMetadata = BunkerClientMetadata(name = "Client", url = "https://client.test", image = "https://client.test/i.png"),
        )
        val insertedSlot = slot<ApplicationWithPermissions>()
        coEvery { daos.permissionWriteDao.insertApplicationWithPermissions(capture(insertedSlot)) } returns Unit

        var loadingStates = mutableListOf<Boolean>()
        responder(this).sendResult(
            account = account,
            key = clientPubKey,
            response = "ack",
            bunkerRequest = connectReq,
            kind = null,
            onLoading = { loadingStates.add(it) },
            permissions = listOf(Permission("sign_event", 1, checked = true)),
            appName = "Fallback",
            signPolicy = 1,
            shouldCloseApplication = true,
            rememberType = RememberType.ALWAYS,
            oldKey = "old-key",
            deleteAfter = 9999L,
        )
        advanceUntilIdle()

        coVerify(exactly = 1) { daos.applicationWriteDao.delete("old-key") }
        coVerify(exactly = 1) { historyDao.deleteHistory("old-key") }
        coVerify(exactly = 1) { relayClient.checkForNewRelaysAndUpdateAllFilters(true) }
        assertTrue(insertedSlot.captured.application.localKey.isNotBlank())
        assertEquals("Client", insertedSlot.captured.application.name)
        assertEquals(listOf(relayB), insertedSlot.captured.application.relays)
        assertTrue(insertedSlot.captured.permissions.any { it.type == SignerType.GET_PUBLIC_KEY.toString() })
        assertTrue(insertedSlot.captured.permissions.any { it.type == SignerType.PING.toString() })
        assertEquals(listOf(true, false), loadingStates)
    }

    @Test
    fun `sendResult attaches bunker connection by secret`() = runTest(StandardTestDispatcher()) {
        val account = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        val preSaved = savedApp(key = "my-secret", account = account, secret = "my-secret")
        coEvery { daos.applicationDao.getByKey(clientPubKey) } returnsMany listOf(null, preSaved.copy(application = preSaved.application.copy(key = clientPubKey)))
        coEvery { daos.applicationDao.getByKey("my-secret") } returns preSaved
        every { accountRepository.daos(account.npub) } returns daos

        val connectReq = makeRequest(BunkerRequestConnect("c2", clientPubKey, "my-secret", null), account = account.npub)
        responder(this).sendResult(
            account = account,
            key = clientPubKey,
            response = "ack",
            bunkerRequest = connectReq,
            kind = null,
            onLoading = {},
            rememberType = RememberType.NEVER,
        )
        advanceUntilIdle()
        coVerify(exactly = 1) { daos.applicationWriteDao.delete("my-secret") }
    }

    @Test
    fun `sendResult notifies autoApproved for sign_event and nip44v3`() = runTest(StandardTestDispatcher()) {
        val account = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(account.npub) } returns daos
        coEvery { daos.applicationDao.getByKey(clientPubKey) } returns savedApp(account = account)

        val signed = account.signSync<Event>(100L, 1, emptyArray(), "hello world")
        val signReq = makeRequest(
            request = mockk(relaxed = true) {
                every { id } returns "s1"
                every { method } returns "sign_event"
                every { params } returns arrayOf(signed.toJson())
            },
            account = account.npub,
            signedEvent = signed,
        )
        responder(this).sendResult(
            account = account,
            key = clientPubKey,
            response = signed.toJson(),
            bunkerRequest = signReq,
            kind = 1,
            onLoading = {},
            rememberType = RememberType.NEVER,
            autoApproved = true,
        )
        advanceUntilIdle()
        verify(exactly = 1) { autoSignNotifier.notifyIfConfigured(match { it.type == SignerType.SIGN_EVENT && it.eventPreview != null }) }

        val v3Req = makeRequest(
            request = mockk(relaxed = true) {
                every { id } returns "v3"
                every { method } returns "nip44v3_encrypt"
                every { params } returns arrayOf(clientPubKey, "4", "dm-scope", "cGxhaW4=")
            },
            account = account.npub,
        )
        val historySlot = slot<List<HistoryEntity>>()
        coEvery { historyDao.addHistory(capture(historySlot), account.npub) } returns Unit
        responder(this).sendResult(
            account = account,
            key = clientPubKey,
            response = "ciphertext",
            bunkerRequest = v3Req,
            kind = null,
            onLoading = {},
            rememberType = RememberType.NEVER,
            autoApproved = true,
        )
        advanceUntilIdle()
        verify(exactly = 1) { autoSignNotifier.notifyIfConfigured(match { it.type == SignerType.NIP44_V3_ENCRYPT && it.kind == 4 }) }
        assertEquals(clientPubKey, historySlot.captured.single().encryptionPubKey)
        assertEquals("dm-scope", historySlot.captured.single().encryptionScope)
    }

    @Test
    fun `sendResult reverts connect and non-connect grants when publish fails`() = runTest(StandardTestDispatcher()) {
        val account = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(account.npub) } returns daos
        coEvery { nostrClient.publishAndConfirm(any(), any(), any(), any()) } returns false

        coEvery { daos.applicationDao.getByKey(any()) } returns null
        val connectReq = makeRequest(BunkerRequestConnect("c-fail", clientPubKey, "revert-secret", null), account = account.npub)
        responder(this).sendResult(
            account = account,
            key = clientPubKey,
            response = "ack",
            bunkerRequest = connectReq,
            kind = null,
            onLoading = {},
            rememberType = RememberType.ALWAYS,
        )
        advanceUntilIdle()
        coVerify(atLeast = 1) { daos.applicationWriteDao.delete(any<ApplicationEntity>()) }
        coVerify(atLeast = 1) { daos.permissionWriteDao.insertApplicationWithPermissions(match { it.application.key == "revert-secret" && !it.application.isConnected }) }

        val existing = savedApp(account = account)
        val existingPerm = ApplicationPermissionsEntity(1, clientPubKey, "SIGN_EVENT", 1, true, RememberType.ALWAYS.screenCode, Long.MAX_VALUE / 1000, 0)
        existing.permissions.add(existingPerm)
        coEvery { daos.applicationDao.getByKey(clientPubKey) } returns existing
        val pingReq = makeRequest(BunkerRequestPing("p-fail"), account = account.npub)
        responder(this).sendResult(
            account = account,
            key = clientPubKey,
            response = "pong",
            bunkerRequest = pingReq,
            kind = null,
            onLoading = {},
            rememberType = RememberType.ALWAYS,
        )
        advanceUntilIdle()
        coVerify(atLeast = 2) { daos.permissionWriteDao.insertApplicationWithPermissions(any()) }
    }

    @Test
    fun `sendRejection handles connect rejection and existing app with localKey and nip44v3 history`() = runBlocking {
        val testScope = TestScope(StandardTestDispatcher())
        val account = newTestAccount(testScope.backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(account.npub) } returns daos
        coEvery { daos.applicationDao.getByKey(clientPubKey) } returns null

        val connectReq = makeRequest(BunkerRequestConnect("r-conn", clientPubKey, "s", null), account = account.npub)
        responder(testScope).sendRejection(
            key = clientPubKey,
            account = account,
            bunkerRequest = connectReq,
            appName = "NewApp",
            rememberType = RememberType.ALWAYS,
            signerType = SignerType.CONNECT,
            kind = null,
            onLoading = {},
        )
        coVerify(timeout = 3_000, atLeast = 1) { daos.permissionWriteDao.insertApplicationWithPermissions(any()) }
        coVerify(exactly = 0) { historyDao.addHistory(any(), any()) }

        val connPrivKey = KeyPair().privKey!!.toHexKey()
        coEvery { daos.applicationDao.getByKey(clientPubKey) } returns savedApp(account = account, localKey = connPrivKey)
        val v3Req = makeRequest(
            request = mockk(relaxed = true) {
                every { id } returns "r-v3"
                every { method } returns "nip44v3_decrypt"
                every { params } returns arrayOf(clientPubKey, "4", "scope-r", "Y2lwaGVy")
            },
            account = account.npub,
        )
        val capturedHistory = kotlinx.coroutines.CompletableDeferred<List<HistoryEntity>>()
        coEvery { historyDao.addHistory(any(), account.npub) } answers {
            assertTrue(capturedHistory.complete(firstArg()))
        }
        responder(testScope).sendRejection(
            key = clientPubKey,
            account = account,
            bunkerRequest = v3Req,
            appName = "SavedApp",
            rememberType = RememberType.NEVER,
            signerType = SignerType.NIP44_V3_DECRYPT,
            kind = 4,
            onLoading = {},
        )
        val entries = kotlinx.coroutines.withTimeout(3_000) { capturedHistory.await() }
        assertEquals(clientPubKey, entries.single().encryptionPubKey)
        assertEquals("scope-r", entries.single().encryptionScope)
    }

    @Test
    fun `replyDeviceLockedWithConnectionKeyOnly handles empty content NIP44 NIP04 and corrupt payload`() = runTest {
        val account = newTestAccount(backgroundScope)
        val connKeyPair = KeyPair()
        val connPrivHex = connKeyPair.privKey!!.toHexKey()
        val connPubHex = connKeyPair.pubKey.toHexKey()
        val clientSigner = NostrSignerInternal(clientKeyPair)

        val logs = mutableListOf<String>()
        val sent = mutableListOf<Triple<AmberBunkerRequest, BunkerResponse, Int>>()
        val mockResponder = mockk<BunkerResponder>(relaxed = true) {
            coEvery { sendBunkerResponse(any(), any(), any(), any(), any(), any(), any()) } answers {
                sent.add(Triple(arg(1), arg(2), arg(6)))
            }
        }
        val services = Nip46RequestServices(
            settingsStore = settingsStore,
            accountRepository = accountRepository,
            scope = backgroundScope,
            bunkerResponder = mockResponder,
            log = { text, _, _ -> logs.add(text) },
            dispatchReply = { block -> runBlocking { block() } },
        )

        val emptyEvent = Event("e0", clientPubKey, 1L, 24133, emptyArray(), "", "")
        services.replyDeviceLockedWithConnectionKeyOnly(emptyEvent, account, relayA, connPrivHex)
        assertTrue(sent.isEmpty())

        val reqJson = """{"id":"lock-44","method":"ping","params":[]}"""
        val nip44Content = clientSigner.nip44Encrypt(reqJson, connPubHex)
        val nip44Event = Event("e1", clientPubKey, 1L, 24133, emptyArray(), nip44Content, "")
        services.replyDeviceLockedWithConnectionKeyOnly(nip44Event, account, relayA, connPrivHex)
        assertEquals(1, sent.size)
        assertEquals(EncryptionType.NIP44, sent[0].first.encryptionType)
        assertEquals("lock-44", sent[0].second.id)
        assertEquals("Amber is locked. Unlock your device and try again.", sent[0].second.error)
        assertEquals(BUNKER_REPLY_ATTEMPTS, sent[0].third)

        val reqJson04 = """{"id":"lock-04","method":"get_public_key","params":[]}"""
        val nip04Content = clientSigner.nip04Encrypt(reqJson04, connPubHex)
        val nip04Event = Event("e2", clientPubKey, 1L, 24133, emptyArray(), nip04Content, "")
        services.replyDeviceLockedWithConnectionKeyOnly(nip04Event, account, relayA, connPrivHex)
        assertEquals(2, sent.size)
        assertEquals(EncryptionType.NIP04, sent[1].first.encryptionType)
        assertEquals("lock-04", sent[1].second.id)

        val badEvent = Event("e3", clientPubKey, 1L, 24133, emptyArray(), "not-encrypted-at-all", "")
        services.replyDeviceLockedWithConnectionKeyOnly(badEvent, account, relayA, connPrivHex)
        assertTrue(logs.any { it.contains("could not reject request e3") })
    }
}
