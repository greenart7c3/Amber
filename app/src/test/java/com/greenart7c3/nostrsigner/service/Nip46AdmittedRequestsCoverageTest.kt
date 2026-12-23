package com.greenart7c3.nostrsigner.service

import android.app.NotificationManager
import android.content.Context
import android.database.Cursor
import android.net.Uri
import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.SignerProviderQuery
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.NIP44V3_DECRYPT_FAILED
import com.greenart7c3.nostrsigner.common.NIP44V3_KIND_REQUIRED
import com.greenart7c3.nostrsigner.common.NIP46_INVALID_PARAMS
import com.greenart7c3.nostrsigner.common.Nip46Step
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.EventEncryptedDataKind
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.greenart7c3.nostrsigner.models.TagArrayEncryptedDataKind
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.service.NotificationUtils.sendNotification
import com.greenart7c3.nostrsigner.service.model.AmberEvent
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestGetPublicKey
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestNip04Decrypt
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestNip04Encrypt
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestNip44Decrypt
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestNip44Encrypt
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestPing
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestSign
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlin.io.encoding.Base64
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Nip46AdmittedRequestsCoverageTest {
    private val relayA = NormalizedRelayUrl("wss://relay-a.example.com/")
    private val relayB = NormalizedRelayUrl("wss://relay-b.example.com/")
    private val clientPub = KeyPair().pubKey.toHexKey()

    private lateinit var context: Context
    private lateinit var nm: NotificationManager
    private lateinit var settingsStore: SettingsStore
    private lateinit var accountRepository: AccountRepository
    private lateinit var historyDao: HistoryDao
    private lateinit var bunkerResponder: BunkerResponder
    private lateinit var logs: MutableList<String>
    private var connectionsChangedCount = 0

    companion object {
        private const val STRINGS_KT = "com.greenart7c3.nostrsigner.commonsui.StringsKt"
        private const val PERMISSION_EXT = "com.greenart7c3.nostrsigner.commonsui.PermissionKt"
        private const val ENCRYPTED_PREVIEW = "com.greenart7c3.nostrsigner.service.EncryptedDataPreviewKt"

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, SavedAccounts, NotificationUtils, BunkerRequestUtils)
            mockkStatic(STRINGS_KT, PERMISSION_EXT, ENCRYPTED_PREVIEW)
            mockkStatic(Uri::class)
            mockkConstructor(SignerProviderQuery::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(SignerProviderQuery::class)
            unmockkStatic(Uri::class)
            unmockkStatic(STRINGS_KT, PERMISSION_EXT, ENCRYPTED_PREVIEW)
            unmockkObject(AmberLog, SavedAccounts, NotificationUtils, BunkerRequestUtils)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, SavedAccounts, NotificationUtils, BunkerRequestUtils, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName(STRINGS_KT).kotlin,
            Class.forName(PERMISSION_EXT).kotlin,
            Class.forName(ENCRYPTED_PREVIEW).kotlin,
            Uri::class,
        )
        clearConstructorMockk(SignerProviderQuery::class)
        logs = mutableListOf()
        connectionsChangedCount = 0

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { getStringBlocking(any(), *anyVararg()) } returns "label"
        every { any<Permission>().localizedBlocking() } returns "perm"
        every { Uri.parse(any()) } returns mockk<Uri>(relaxed = true)
        every { SavedAccounts.all(any()) } returns listOf(AccountInfo("npub1a", false))
        every { BunkerRequestUtils.removeAllForClient(any(), any()) } returns Unit
        every { BunkerRequestUtils.getDataFromBunker(any()) } answers { callOriginal() }

        nm = mockk(relaxed = true)
        with(NotificationUtils) {
            every { nm.sendNotification(any(), any(), any(), any(), any(), any(), any()) } returns Unit
        }
        context = mockk(relaxed = true)
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings(defaultRelays = listOf(relayB), privacyMode = false)
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        historyDao = mockk(relaxed = true)
        val historyDb = mockk<HistoryDatabase>(relaxed = true) { every { dao() } returns historyDao }
        accountRepository = mockk(relaxed = true) {
            every { getHistoryDatabase(any()) } returns historyDb
        }
        bunkerResponder = mockk(relaxed = true)
        coEvery { bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any()) } answers {
            arg<(Boolean) -> Unit>(5)(true)
        }
    }

    @After
    fun tearDown() {
        BunkerRequestUtils.clearRequests()
    }

    private fun services(scope: TestScope, autoPublishSuccess: Boolean = true): Nip46RequestServices {
        coEvery { bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any()) } answers {
            arg<(Boolean) -> Unit>(5)(autoPublishSuccess)
        }
        return Nip46RequestServices(
            settingsStore = settingsStore,
            accountRepository = accountRepository,
            scope = scope,
            bunkerResponder = bunkerResponder,
            log = { text, _, _ -> logs.add(text) },
        )
    }

    private fun app(
        key: String = clientPub,
        account: Account,
        name: String = "ClientApp",
        relays: List<NormalizedRelayUrl> = listOf(relayA),
        isConnected: Boolean = true,
        secret: String = "",
        deleteAfter: Long = 0L,
    ) = ApplicationWithPermissions(
        application = ApplicationEntity(
            key = key,
            name = name,
            relays = relays,
            url = "",
            icon = "",
            description = "",
            pubKey = account.hexKey,
            isConnected = isConnected,
            secret = secret,
            useSecret = secret.isNotBlank(),
            signPolicy = 0,
            closeApplication = true,
            deleteAfter = deleteAfter,
            lastUsed = 0L,
        ),
        permissions = mutableListOf(),
    )

    private fun admittedOf(
        acc: Account,
        req: BunkerRequest,
        step: Nip46Step = Nip46Step.Decide,
        permission: ApplicationWithPermissions? = app(account = acc),
        amberEvent: AmberEvent? = null,
    ): Admitted {
        val event = Event("ev1", clientPub, TimeUtils.now(), 24133, emptyArray(), "", "")
        val bunkerReq = AmberBunkerRequest(
            request = req,
            localKey = clientPub,
            relays = listOf(relayA),
            currentAccount = acc.npub,
            nostrConnectSecret = "",
            closeApplication = true,
            name = "ClientApp",
            signedEvent = null,
            encryptedData = null,
            encryptionType = EncryptionType.NIP44,
            isNostrConnectUri = false,
        )
        return Admitted(acc, bunkerReq, event, amberEvent, permission, null, step)
    }

    @Test
    fun `switchRelays updates stored relays when published and skips on null permission or failure`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(acc.npub) } returns daos
        val req = mockk<BunkerRequest>(relaxed = true) {
            every { id } returns "sw1"
            every { method } returns "switch_relays"
        }

        val handler = Nip46AdmittedRequests(context, services(this, autoPublishSuccess = true), { nm }) { connectionsChangedCount++ }
        handler.answer(admittedOf(acc, req, step = Nip46Step.SwitchRelays("""["wss://relay-b.example.com/"]""")), "", relayA.url)
        advanceUntilIdle()
        coVerify(exactly = 1) { daos.applicationWriteDao.delete(clientPub) }
        coVerify(exactly = 1) { daos.permissionWriteDao.insertApplicationWithPermissions(match { it.application.relays == listOf(relayB) }) }
        assertEquals(1, connectionsChangedCount)

        handler.answer(admittedOf(acc, req, step = Nip46Step.SwitchRelays(null), permission = null), "", relayA.url)
        advanceUntilIdle()
        assertEquals(1, connectionsChangedCount)

        val failHandler = Nip46AdmittedRequests(context, services(this, autoPublishSuccess = false), { nm }) { connectionsChangedCount++ }
        failHandler.answer(admittedOf(acc, req, step = Nip46Step.SwitchRelays(null)), "", relayA.url)
        advanceUntilIdle()
        assertEquals(1, connectionsChangedCount)
    }

    @Test
    fun `logout deletes app history and queued requests when published`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(acc.npub) } returns daos
        val req = mockk<BunkerRequest>(relaxed = true) {
            every { id } returns "lo1"
            every { method } returns "logout"
        }

        val handler = Nip46AdmittedRequests(context, services(this, autoPublishSuccess = true), { nm }) { connectionsChangedCount++ }
        handler.answer(admittedOf(acc, req, step = Nip46Step.Logout), "", relayA.url)
        advanceUntilIdle()
        coVerify(exactly = 1) { daos.applicationWriteDao.delete(clientPub) }
        coVerify(exactly = 1) { historyDao.deleteHistory(clientPub) }
        verify(exactly = 1) { BunkerRequestUtils.removeAllForClient(context, clientPub) }
        assertEquals(1, connectionsChangedCount)
    }

    @Test
    fun `getPublicKey handles proxy auto-accept remembered accept reject and askUser`() = runTest {
        val proxyAcc = Account(
            signer = NostrSignerInternal(KeyPair()),
            name = MutableStateFlow("Proxy"),
            picture = MutableStateFlow(""),
            signPolicy = 0,
            didBackup = false,
            scope = backgroundScope,
            proxy = ProxyAccountMetadata("aa".repeat(32), listOf(relayA), "Bunker", "bb".repeat(32)),
            keyAccessCheck = {},
        )
        val req = BunkerRequestGetPublicKey("pk1")
        val handler = Nip46AdmittedRequests(context, services(this), { nm }) {}
        handler.answer(admittedOf(proxyAcc, req), "", relayA.url)
        advanceUntilIdle()
        coVerify(exactly = 1) { bunkerResponder.sendBunkerResponse(proxyAcc, any(), match { it.result == proxyAcc.hexKey }, any(), any(), any(), any()) }

        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(acc.npub) } returns daos
        coEvery { daos.permissionLookupDao.getSignPolicy(clientPub) } returns 0
        coEvery { daos.permissionLookupDao.getPermission(clientPub, "GET_PUBLIC_KEY") } returns ApplicationPermissionsEntity(
            1,
            clientPub,
            "GET_PUBLIC_KEY",
            null,
            false,
            RememberType.ALWAYS.screenCode,
            0,
            TimeUtils.now() + 3600,
        )
        handler.answer(admittedOf(acc, req), "", relayA.url)
        advanceUntilIdle()
        coVerify(exactly = 1) { bunkerResponder.sendBunkerResponse(acc, any(), match { it.error == "user rejected" }, any(), any(), any(), any()) }

        coEvery { daos.permissionLookupDao.getPermission(clientPub, "GET_PUBLIC_KEY") } returns null
        handler.answer(admittedOf(acc, req), "", relayA.url)
        advanceUntilIdle()
        with(NotificationUtils) {
            verify(exactly = 1) { nm.sendNotification(any(), "Bunker", "BunkerID", context, any(), any(), any()) }
        }
    }

    @Test
    fun `answerFromGrants handles cursor result rejected and null cursor askUser across request types`() = runTest {
        val acc = newTestAccount(backgroundScope)
        acc.name.value = "Alice"
        every { SavedAccounts.all(context) } returns listOf(AccountInfo(acc.npub, false), AccountInfo("npub1second", false))
        val handler = Nip46AdmittedRequests(context, services(this), { nm }) {}

        val okCursor = mockk<Cursor>(relaxed = true) {
            every { moveToFirst() } returns true
            every { getColumnIndex("rejected") } returns -1
            every { getColumnIndex("event") } returns -1
            every { getColumnIndex("result") } returns 0
            every { getString(0) } returns "pong"
        }
        every { anyConstructed<SignerProviderQuery>().query(any(), any(), any(), any(), any()) } returns okCursor
        handler.answer(admittedOf(acc, BunkerRequestPing("p1")), "", relayA.url)
        advanceUntilIdle()
        coVerify(exactly = 1) { bunkerResponder.sendBunkerResponse(acc, any(), match { it.result == "pong" }, any(), any(), any(), any()) }

        val rejectedCursor = mockk<Cursor>(relaxed = true) {
            every { moveToFirst() } returns true
            every { getColumnIndex("rejected") } returns 0
        }
        every { anyConstructed<SignerProviderQuery>().query(any(), any(), any(), any(), any()) } returns rejectedCursor
        handler.answer(admittedOf(acc, BunkerRequestPing("p2")), "", relayA.url)
        advanceUntilIdle()
        coVerify(exactly = 1) { bunkerResponder.sendBunkerResponse(acc, any(), match { it.error == "user rejected" }, any(), any(), any(), any()) }

        every { anyConstructed<SignerProviderQuery>().query(any(), any(), any(), any(), any()) } returns null
        val signTemplate = com.vitorpamplona.quartz.nip01Core.signers.EventTemplate<Event>(100L, 1, emptyArray(), "hello note")
        val amberEv = AmberEvent("e1", acc.hexKey, 100L, 1, emptyArray(), "hello note", "")
        handler.answer(admittedOf(acc, BunkerRequestSign("s1", signTemplate), amberEvent = amberEv), acc.hexKey, relayA.url)
        handler.answer(admittedOf(acc, BunkerRequestConnect("c1", clientPub, "", null)), "", relayA.url)

        val peerPub = KeyPair().pubKey.toHexKey()
        val encEventData = EventEncryptedDataKind(amberEv, null, "raw")
        val encTagData = TagArrayEncryptedDataKind(emptyArray(), "raw")
        val encClearData = ClearTextEncryptedDataKind("plain", "raw")

        coEvery { bunkerEncryptedDataKind(any(), any(), any()) } returnsMany listOf(encEventData, encTagData, encClearData, encEventData, encTagData, encClearData)
        handler.answer(admittedOf(acc, BunkerRequestNip44Encrypt("e1", peerPub, "hi")), peerPub, relayA.url)
        handler.answer(admittedOf(acc, BunkerRequestNip44Encrypt("e2", peerPub, "hi")), peerPub, relayA.url)
        handler.answer(admittedOf(acc, BunkerRequestNip04Encrypt("e3", peerPub, "hi")), peerPub, relayA.url)
        handler.answer(admittedOf(acc, BunkerRequestNip44Decrypt("d1", peerPub, "ct")), peerPub, relayA.url)
        handler.answer(admittedOf(acc, BunkerRequestNip44Decrypt("d2", peerPub, "ct")), peerPub, relayA.url)
        handler.answer(admittedOf(acc, BunkerRequestNip04Decrypt("d3", peerPub, "ct")), peerPub, relayA.url)
        advanceUntilIdle()

        with(NotificationUtils) {
            verify(exactly = 8) { nm.sendNotification(any(), "Bunker", "BunkerID", context, any(), any(), any()) }
        }
    }

    @Test
    fun `answerFromGrants validates nip44v3 missing kind bad ciphertext security exception and valid decrypt`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val peerKeyPair = KeyPair()
        val peerPub = peerKeyPair.pubKey.toHexKey()
        val handler = Nip46AdmittedRequests(context, services(this), { nm }) {}

        val missingKindReq = mockk<BunkerRequest>(relaxed = true) {
            every { id } returns "v3-nokind"
            every { method } returns "nip44v3_encrypt"
            every { params } returns arrayOf(peerPub, "not-an-int", "dm", "cGxhaW4=")
        }
        handler.answer(admittedOf(acc, missingKindReq), peerPub, relayA.url)
        advanceUntilIdle()
        coVerify(exactly = 1) { bunkerResponder.sendBunkerResponse(acc, any(), match { it.error == NIP44V3_KIND_REQUIRED }, any(), any(), any(), any()) }

        val badCipherReq = mockk<BunkerRequest>(relaxed = true) {
            every { id } returns "v3-bad"
            every { method } returns "nip44v3_decrypt"
            every { params } returns arrayOf(peerPub, "4", "dm", "invalid-ciphertext")
        }
        handler.answer(admittedOf(acc, badCipherReq), peerPub, relayA.url)
        advanceUntilIdle()
        coVerify(exactly = 1) { bunkerResponder.sendBunkerResponse(acc, any(), match { it.error == NIP44V3_DECRYPT_FAILED }, any(), any(), any(), any()) }

        val lockedAcc = Account(
            signer = NostrSignerInternal(KeyPair()),
            name = MutableStateFlow(""),
            picture = MutableStateFlow(""),
            signPolicy = 0,
            didBackup = false,
            scope = backgroundScope,
            keyAccessCheck = { throw SecurityException("locked") },
        )
        val threw = runCatching { handler.answer(admittedOf(lockedAcc, badCipherReq), peerPub, relayA.url) }.exceptionOrNull()
        assertTrue(threw is SecurityException)

        val validCipher = acc.crypto.nip44v3Encrypt("secret".toByteArray(), peerPub, 4, "dm")
        val okCursor = mockk<Cursor>(relaxed = true) {
            every { moveToFirst() } returns true
            every { getColumnIndex("rejected") } returns -1
            every { getColumnIndex("event") } returns -1
            every { getColumnIndex("result") } returns 0
            every { getString(0) } returns Base64.encode("secret".toByteArray())
        }
        every { anyConstructed<SignerProviderQuery>().query(any(), any(), any(), any(), any()) } returns okCursor
        val validReq = mockk<BunkerRequest>(relaxed = true) {
            every { id } returns "v3-ok"
            every { method } returns "nip44v3_decrypt"
            every { params } returns arrayOf(peerPub, "4", "dm", validCipher)
        }
        handler.answer(admittedOf(acc, validReq), peerPub, relayA.url)
        advanceUntilIdle()
        coVerify(exactly = 1) { bunkerResponder.sendBunkerResponse(acc, any(), match { it.id == "v3-ok" && it.error == null }, any(), any(), any(), any()) }
    }

    @Test
    fun `Nip46RequestAdmission readParams validates invalid method missing params and decrypt_zap_event`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val admission = Nip46RequestAdmission(services(this))

        val invalidReq = admittedOf(
            acc,
            mockk(relaxed = true) {
                every { id } returns "i1"
                every { method } returns "bogus"
            },
        ).request
        assertNull(admission.readParams(acc, invalidReq, SignerType.INVALID, relayA))
        advanceUntilIdle()
        coVerify(exactly = 1) { bunkerResponder.sendBunkerResponse(acc, any(), match { it.error == "Unrecognized method: bogus" }, any(), any(), any(), any()) }

        val badParamsReq = admittedOf(
            acc,
            mockk(relaxed = true) {
                every { id } returns "i2"
                every { method } returns "nip44_encrypt"
                every { params } returns emptyArray()
            },
        ).request
        assertNull(admission.readParams(acc, badParamsReq, SignerType.NIP44_ENCRYPT, relayA))
        advanceUntilIdle()
        coVerify(exactly = 1) { bunkerResponder.sendBunkerResponse(acc, any(), match { it.error == NIP46_INVALID_PARAMS }, any(), any(), any(), any()) }

        val zapReq = admittedOf(
            acc,
            mockk(relaxed = true) {
                every { id } returns "z1"
                every { method } returns "decrypt_zap_event"
                every { params } returns arrayOf("p", """{"kind":9734}""")
            },
        ).request
        assertNotNull(admission.readParams(acc, zapReq, SignerType.DECRYPT_ZAP_EVENT, relayA))
    }

    @Test
    fun `Nip46RequestAdmission admit handles expired repeated connect whitelist and valid ping`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        every { accountRepository.daos(acc.npub) } returns daos
        val admission = Nip46RequestAdmission(services(this))
        val baseEvent = Event("ev1", clientPub, TimeUtils.now(), 24133, emptyArray(), "", "")

        val expiredApp = app(account = acc, deleteAfter = 1L)
        coEvery { daos.applicationDao.getByKey(clientPub) } returns expiredApp
        val pingReq = admittedOf(acc, BunkerRequestPing("p-exp")).request
        assertNull(admission.admit(baseEvent, acc, pingReq, SignerType.PING, RequestParams("", null), relayA))
        assertTrue(logs.any { it.contains("Connection expired") })

        val connectedApp = app(account = acc, isConnected = true, secret = "s1")
        coEvery { daos.applicationDao.getByKey(clientPub) } returns connectedApp
        val repeatConnect = admittedOf(acc, BunkerRequestConnect("rc1", acc.hexKey, "s1", null)).request
        assertNull(admission.admit(baseEvent, acc, repeatConnect, SignerType.CONNECT, RequestParams("", null), relayA))
        advanceUntilIdle()
        coVerify(atLeast = 1) { historyDao.addHistory(any(), acc.npub) }

        settingsStore.settings = settingsStore.settings.copy(authWhitelist = listOf("allowed.test"))
        val authTemplate = com.vitorpamplona.quartz.nip01Core.signers.EventTemplate<Event>(
            100L,
            22242,
            arrayOf(arrayOf("relay", "wss://blocked.test")),
            "",
        )
        val authSignReq = admittedOf(acc, BunkerRequestSign("auth1", authTemplate)).request
        val authParams = admission.readParams(acc, authSignReq, SignerType.SIGN_EVENT, relayA)!!
        assertNull(admission.admit(baseEvent, acc, authSignReq, SignerType.SIGN_EVENT, authParams, relayA))
        advanceUntilIdle()
        coVerify(atLeast = 2) { historyDao.addHistory(any(), acc.npub) }

        val okPing = admission.admit(baseEvent, acc, admittedOf(acc, BunkerRequestPing("p-ok")).request, SignerType.PING, RequestParams("", null), relayA)
        assertNotNull(okPing)
        assertEquals(SignerType.PING, okPing?.type)
    }
}
