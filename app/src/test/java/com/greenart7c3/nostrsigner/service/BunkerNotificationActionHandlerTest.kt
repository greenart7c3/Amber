package com.greenart7c3.nostrsigner.service

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class BunkerNotificationActionHandlerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private lateinit var context: Context
    private lateinit var accountRepository: AccountRepository
    private lateinit var responder: BunkerResponder
    private lateinit var account: Account
    private val cancelledIds = mutableListOf<Int>()

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, AccountStorage)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkObject(AmberLog, AccountStorage)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, AccountStorage, answers = true, recordedCalls = true)
        BunkerRequestUtils.clearRequests()
        cancelledIds.clear()
        every { AmberLog.d(any(), any()) } returns Unit

        context = mockk(relaxed = true)
        account = newTestAccount(scope)
        val daos = relaxedApplicationDaos()
        coEvery { daos.applicationDao.getByKey("clientKey") } returns ApplicationWithPermissions(
            application = ApplicationEntity(
                key = "clientKey",
                name = "Saved\nApp",
                relays = emptyList(),
                url = "",
                icon = "",
                description = "",
                pubKey = account.hexKey,
                isConnected = true,
                secret = "",
                useSecret = false,
                signPolicy = 0,
                closeApplication = true,
                deleteAfter = 0L,
                lastUsed = 0L,
            ),
            permissions = mutableListOf(),
        )
        accountRepository = mockk(relaxed = true)
        every { accountRepository.daos(any()) } returns daos
        responder = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        BunkerRequestUtils.clearRequests()
    }

    private fun settingsStore(useAuth: Boolean = false, usePin: Boolean = false): SettingsStore = object : SettingsStore {
        override var settings: AmberSettings = AmberSettings(useAuth = useAuth, usePin = usePin)
        override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
    }

    private fun handler(
        locked: Boolean = false,
        loadedAccount: Account? = account,
        useAuth: Boolean = false,
        usePin: Boolean = false,
        loadAccount: suspend (Context, String) -> Account? = { _, _ -> loadedAccount },
    ) = BunkerNotificationActionHandler(
        settingsStore = settingsStore(useAuth = useAuth, usePin = usePin),
        accountRepository = accountRepository,
        bunkerResponderProvider = { responder },
        scope = scope,
        loadAccount = loadAccount,
        isDeviceLocked = { locked },
        cancelNotification = { _, id -> cancelledIds += id },
    )

    private fun request(
        id: String = "req-1",
        method: String = "sign_event",
        params: Array<String> = emptyArray(),
        signedEvent: Event? = null,
        encryptedData: EncryptedDataKind? = null,
    ): AmberBunkerRequest {
        val bunker = mockk<BunkerRequest>(relaxed = true) {
            every { this@mockk.id } returns id
            every { this@mockk.method } returns method
            every { this@mockk.params } returns params
        }
        return AmberBunkerRequest(
            request = bunker,
            localKey = "clientKey",
            relays = emptyList(),
            currentAccount = account.npub,
            nostrConnectSecret = "",
            closeApplication = true,
            name = "ClientName",
            signedEvent = signedEvent,
            encryptedData = encryptedData,
            encryptionType = EncryptionType.NIP44,
            isNostrConnectUri = false,
        )
    }

    private fun signedEvent(kind: Int, pubKey: String = account.hexKey): Event = Event(
        id = "11".repeat(32),
        pubKey = pubKey,
        createdAt = 1_700_000_000L,
        kind = kind,
        tags = emptyArray(),
        content = "hello",
        sig = "22".repeat(64),
    )

    @Test
    fun `allowsQuickApprove enforces policy, author match and required precomputed payload`() {
        assertTrue(request(method = "sign_event", signedEvent = signedEvent(1)).allowsQuickApprove())
        assertFalse(request(method = "sign_event", signedEvent = null).allowsQuickApprove())
        assertFalse(request(method = "sign_event", signedEvent = signedEvent(1, pubKey = "aa".repeat(32))).allowsQuickApprove())
        assertFalse(request(method = "sign_event", signedEvent = signedEvent(0)).allowsQuickApprove())
        assertFalse(request(method = "sign_event", signedEvent = signedEvent(22242)).allowsQuickApprove())
        assertTrue(request(method = "nip44_encrypt", encryptedData = ClearTextEncryptedDataKind("hi", "cipher")).allowsQuickApprove())
        assertFalse(request(method = "nip44_encrypt", encryptedData = null).allowsQuickApprove())
        assertTrue(request(method = "nip44v3_encrypt", params = arrayOf("pk", "4", "dm", "AA=="), encryptedData = ClearTextEncryptedDataKind("hi", "cipher")).allowsQuickApprove())
        assertFalse(request(method = "nip44v3_encrypt", params = arrayOf("pk", "4", "dm", "AA=="), encryptedData = null).allowsQuickApprove())
        assertTrue(request(method = "get_public_key").allowsQuickApprove())
        assertTrue(request(method = "ping").allowsQuickApprove())
        assertFalse(request(method = "nip44_decrypt", encryptedData = ClearTextEncryptedDataKind("cipher", "hi")).allowsQuickApprove())
        assertFalse(request(method = "connect").allowsQuickApprove())
        assertFalse(request(method = "sign_psbt", params = arrayOf("deadbeef")).allowsQuickApprove())
    }

    @Test
    fun `approve sends one-time result without closing activity and cancels notification`() {
        val event = signedEvent(1)
        val req = request(method = "sign_event", signedEvent = event)
        BunkerRequestUtils.addRequest(req)

        handler().handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, req.queueKey)

        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
        assertEquals(listOf(req.queueKey.hashCode()), cancelledIds)
        verify(exactly = 1) {
            responder.sendResult(
                account = account,
                key = "clientKey",
                response = event.toJson(),
                bunkerRequest = req,
                kind = 1,
                onLoading = any(),
                appName = "Saved App",
                shouldCloseApplication = true,
                rememberType = RememberType.NEVER,
                closeActivity = false,
            )
        }
    }

    @Test
    fun `approve sends expected responses for ping, get_public_key, nip44_encrypt and nip44v3_encrypt`() {
        val ping = request(id = "p", method = "ping")
        val getPk = request(id = "g", method = "get_public_key")
        val enc = request(id = "e", method = "nip44_encrypt", encryptedData = ClearTextEncryptedDataKind("plain", "cipher44"))
        val encV3 = request(id = "v3", method = "nip44v3_encrypt", params = arrayOf("pk", "4", "dm", "AA=="), encryptedData = ClearTextEncryptedDataKind("plain", "cipherV3"))
        listOf(ping, getPk, enc, encV3).forEach { BunkerRequestUtils.addRequest(it) }

        val h = handler()
        listOf(ping, getPk, enc, encV3).forEach { h.handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, it.queueKey) }

        verify(exactly = 1) {
            responder.sendResult(account = account, key = "clientKey", response = "pong", bunkerRequest = ping, kind = null, onLoading = any(), appName = "Saved App", shouldCloseApplication = true, rememberType = RememberType.NEVER, closeActivity = false)
            responder.sendResult(account = account, key = "clientKey", response = account.hexKey, bunkerRequest = getPk, kind = null, onLoading = any(), appName = "Saved App", shouldCloseApplication = true, rememberType = RememberType.NEVER, closeActivity = false)
            responder.sendResult(account = account, key = "clientKey", response = "cipher44", bunkerRequest = enc, kind = null, onLoading = any(), appName = "Saved App", shouldCloseApplication = true, rememberType = RememberType.NEVER, closeActivity = false)
            responder.sendResult(account = account, key = "clientKey", response = "cipherV3", bunkerRequest = encV3, kind = 4, onLoading = any(), appName = "Saved App", shouldCloseApplication = true, rememberType = RememberType.NEVER, closeActivity = false)
        }
    }

    @Test
    fun `approve ignores sensitive requests and mismatched authors and keeps them queued`() {
        val sensitive = request(id = "s", method = "sign_event", signedEvent = signedEvent(0))
        val otherAuthor = request(id = "o", method = "sign_event", signedEvent = signedEvent(1, pubKey = "aa".repeat(32)))
        val decrypt = request(id = "d", method = "nip44_decrypt", encryptedData = ClearTextEncryptedDataKind("c", "p"))
        val connect = request(id = "c", method = "connect")
        val psbt = request(id = "psbt", method = "sign_psbt", params = arrayOf("deadbeef"))
        listOf(sensitive, otherAuthor, decrypt, connect, psbt).forEach { BunkerRequestUtils.addRequest(it) }

        val h = handler()
        listOf(sensitive, otherAuthor, decrypt, connect, psbt).forEach { h.handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, it.queueKey) }

        assertEquals(5, BunkerRequestUtils.getBunkerRequests().size)
        assertTrue(cancelledIds.isEmpty())
        verify(exactly = 0) { responder.sendResult(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `approve is refused when biometrics or pin app lock is enabled while deny still works`() {
        val pingAuth = request(id = "p1", method = "ping")
        val pingPin = request(id = "p2", method = "ping")
        BunkerRequestUtils.addRequest(pingAuth)
        BunkerRequestUtils.addRequest(pingPin)

        handler(useAuth = true).handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, pingAuth.queueKey)
        handler(usePin = true).handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, pingPin.queueKey)

        assertEquals(2, BunkerRequestUtils.getBunkerRequests().size)
        assertTrue(cancelledIds.isEmpty())
        verify(exactly = 0) { responder.sendResult(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }

        handler(usePin = true).handle(context, BunkerNotificationActionReceiver.ACTION_DENY, pingPin.queueKey)

        verify(exactly = 1) {
            responder.sendRejection(key = "clientKey", account = account, bunkerRequest = pingPin, appName = "Saved App", rememberType = RememberType.NEVER, signerType = SignerType.PING, kind = null, onLoading = any(), closeActivity = false)
        }
    }

    @Test
    fun `approve and deny do nothing while device is locked`() {
        val req = request(method = "ping")
        BunkerRequestUtils.addRequest(req)

        val lockedHandler = handler(locked = true)
        lockedHandler.handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, req.queueKey)
        lockedHandler.handle(context, BunkerNotificationActionReceiver.ACTION_DENY, req.queueKey)

        assertEquals(listOf(req.queueKey), BunkerRequestUtils.getBunkerRequests().map { it.queueKey })
        assertTrue(cancelledIds.isEmpty())
        verify(exactly = 0) { responder.sendResult(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        verify(exactly = 0) { responder.sendRejection(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `isKeyguardOrDeviceLocked fails closed and treats keyguard locked as locked`() {
        val noKeyguard = mockk<Context>(relaxed = true) {
            every { getSystemService(Context.KEYGUARD_SERVICE) } returns null
        }
        assertTrue(isKeyguardOrDeviceLocked(noKeyguard))

        val swipeLocked = mockk<KeyguardManager>(relaxed = true) {
            every { isKeyguardLocked } returns true
            every { isDeviceLocked } returns false
        }
        val swipeContext = mockk<Context>(relaxed = true) {
            every { getSystemService(Context.KEYGUARD_SERVICE) } returns swipeLocked
        }
        assertTrue(isKeyguardOrDeviceLocked(swipeContext))

        val unlocked = mockk<KeyguardManager>(relaxed = true) {
            every { isKeyguardLocked } returns false
            every { isDeviceLocked } returns false
        }
        val unlockedContext = mockk<Context>(relaxed = true) {
            every { getSystemService(Context.KEYGUARD_SERVICE) } returns unlocked
        }
        assertFalse(isKeyguardOrDeviceLocked(unlockedContext))
    }

    @Test
    fun `approve re-queues request and keeps notification when key access or account load fails`() {
        val lockedAccount = Account(
            signer = account.signer,
            name = account.name,
            picture = account.picture,
            signPolicy = 0,
            didBackup = true,
            scope = scope,
            keyAccessCheck = { throw SecurityException("locked") },
        )
        val req1 = request(id = "r1", method = "ping")
        val req2 = request(id = "r2", method = "ping")
        BunkerRequestUtils.addRequest(req1)
        BunkerRequestUtils.addRequest(req2)

        handler(loadedAccount = lockedAccount).handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, req1.queueKey)
        handler(loadAccount = { _, _ -> throw SecurityException("locked") }).handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, req2.queueKey)

        assertEquals(setOf(req1.queueKey, req2.queueKey), BunkerRequestUtils.getBunkerRequests().map { it.queueKey }.toSet())
        assertTrue(cancelledIds.isEmpty())
        verify(exactly = 0) { responder.sendResult(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `deny rejects any request type including sensitive ones without closing activity`() {
        val sign = request(id = "s", method = "sign_event", signedEvent = signedEvent(0))
        val connect = request(id = "c", method = "connect")
        val psbt = request(id = "p", method = "sign_psbt", params = arrayOf("deadbeef"))
        val decV3 = request(id = "v3", method = "nip44v3_decrypt", params = arrayOf("pk", "4", "dm", "AA=="))
        listOf(sign, connect, psbt, decV3).forEach { BunkerRequestUtils.addRequest(it) }

        val h = handler()
        listOf(sign, connect, psbt, decV3).forEach { h.handle(context, BunkerNotificationActionReceiver.ACTION_DENY, it.queueKey) }

        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
        assertEquals(listOf(sign, connect, psbt, decV3).map { it.queueKey.hashCode() }, cancelledIds)
        verify(exactly = 1) {
            responder.sendRejection(key = "clientKey", account = account, bunkerRequest = sign, appName = "Saved App", rememberType = RememberType.NEVER, signerType = SignerType.SIGN_EVENT, kind = 0, onLoading = any(), closeActivity = false)
            responder.sendRejection(key = "clientKey", account = account, bunkerRequest = connect, appName = "Saved App", rememberType = RememberType.NEVER, signerType = SignerType.CONNECT, kind = null, onLoading = any(), closeActivity = false)
            responder.sendRejection(key = "clientKey", account = account, bunkerRequest = psbt, appName = "Saved App", rememberType = RememberType.NEVER, signerType = SignerType.SIGN_PSBT, kind = null, onLoading = any(), closeActivity = false)
            responder.sendRejection(key = "clientKey", account = account, bunkerRequest = decV3, appName = "Saved App", rememberType = RememberType.NEVER, signerType = SignerType.NIP44_V3_DECRYPT, kind = 4, onLoading = any(), closeActivity = false)
        }
    }

    @Test
    fun `stale or duplicate tap cancels notification without calling responder twice`() {
        val req = request(method = "ping")
        BunkerRequestUtils.addRequest(req)

        val h = handler()
        h.handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, req.queueKey)
        h.handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, req.queueKey)
        h.handle(context, BunkerNotificationActionReceiver.ACTION_DENY, "missing|key|id")

        verify(exactly = 1) {
            responder.sendResult(account = account, key = "clientKey", response = "pong", bunkerRequest = req, kind = null, onLoading = any(), appName = "Saved App", shouldCloseApplication = true, rememberType = RememberType.NEVER, closeActivity = false)
        }
        verify(exactly = 0) { responder.sendRejection(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        assertEquals(listOf(req.queueKey.hashCode(), req.queueKey.hashCode(), "missing|key|id".hashCode()), cancelledIds)
    }

    @Test
    fun `unknown action or blank queueKey is ignored`() {
        val req = request(method = "ping")
        BunkerRequestUtils.addRequest(req)

        val h = handler()
        h.handle(context, "com.example.UNKNOWN", req.queueKey)
        h.handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, "   ")

        assertEquals(1, BunkerRequestUtils.getBunkerRequests().size)
        assertTrue(cancelledIds.isEmpty())
    }

    @Test
    fun `receiver forwards installed action to handler when unlocked`() {
        val req = request(method = "ping")
        BunkerRequestUtils.addRequest(req)
        BunkerNotificationActions.install(settingsStore(), accountRepository, { responder }, scope)

        val unlockedKeyguard = mockk<KeyguardManager>(relaxed = true) {
            every { isKeyguardLocked } returns false
            every { isDeviceLocked } returns false
        }
        every { context.getSystemService(Context.KEYGUARD_SERVICE) } returns unlockedKeyguard

        coEvery { AccountStorage.load(any(), any()) } returns account
        val intent = mockk<Intent>(relaxed = true) {
            every { action } returns BunkerNotificationActionReceiver.ACTION_DENY
            every { getStringExtra(BunkerNotificationActionReceiver.EXTRA_QUEUE_KEY) } returns req.queueKey
        }
        val receiverContext = mockk<Context>(relaxed = true) {
            every { applicationContext } returns context
        }
        BunkerNotificationActionReceiver().onReceive(receiverContext, intent)

        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
        verify(exactly = 1) {
            responder.sendRejection(key = "clientKey", account = account, bunkerRequest = req, appName = "Saved App", rememberType = RememberType.NEVER, signerType = SignerType.PING, kind = null, onLoading = any(), closeActivity = false)
        }
    }

    @Test
    fun `approve and deny on expired queued requests cancel notification without answering`() {
        val expiredApprove = request(id = "exp-a", method = "ping").copy(expiresAt = TimeUtils.now() - 5)
        val expiredDeny = request(id = "exp-d", method = "ping").copy(expiresAt = TimeUtils.now() - 5)
        BunkerRequestUtils.state.value = kotlinx.collections.immutable.persistentListOf(expiredApprove, expiredDeny)

        val h = handler()
        h.handle(context, BunkerNotificationActionReceiver.ACTION_APPROVE, expiredApprove.queueKey)
        h.handle(context, BunkerNotificationActionReceiver.ACTION_DENY, expiredDeny.queueKey)

        assertTrue(BunkerRequestUtils.state.value.isEmpty())
        assertEquals(listOf(expiredApprove.queueKey.hashCode(), expiredDeny.queueKey.hashCode()), cancelledIds)
        verify(exactly = 0) { responder.sendResult(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        verify(exactly = 0) { responder.sendRejection(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }
}
