package com.greenart7c3.nostrsigner.service

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.service.notification.StatusBarNotification
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.clearMocks
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class BunkerRequestTtlTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkObject(AmberLog)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Before
    fun setUp() {
        clearMocks(AmberLog, answers = true, recordedCalls = true)
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        BunkerRequestUtils.clearRequests()
    }

    @After
    fun tearDown() {
        BunkerRequestUtils.clearRequests()
        scope.cancel()
    }

    private fun bunkerRequest(id: String, expiresAt: Long?, isNostrConnectUri: Boolean = false): AmberBunkerRequest = AmberBunkerRequest(
        request = BunkerRequest(id = id, method = "sign_event", params = emptyArray()),
        localKey = "clientKey",
        relays = emptyList(),
        currentAccount = "npub1test",
        nostrConnectSecret = "",
        closeApplication = true,
        name = "TestApp",
        signedEvent = null,
        encryptedData = null,
        encryptionType = EncryptionType.NIP44,
        isNostrConnectUri = isNostrConnectUri,
        expiresAt = expiresAt,
    )

    @Test
    fun `pruneExpired drops expired entries, keeps fresh and non-expiring, and cancels only bunker notifications`() {
        val now = 1_800_000_000L
        val expired = bunkerRequest("expired", expiresAt = now - 1)
        val boundary = bunkerRequest("boundary", expiresAt = now)
        val fresh = bunkerRequest("fresh", expiresAt = now + 60)
        val nostrConnect = bunkerRequest("nc", expiresAt = null, isNostrConnectUri = true)
        BunkerRequestUtils.state.value = persistentListOf(expired, boundary, fresh, nostrConnect)

        val nm = mockk<NotificationManager>(relaxed = true)
        val context = mockk<Context>(relaxed = true) {
            every { getSystemService(NotificationManager::class.java) } returns nm
        }

        val removed = BunkerRequestUtils.pruneExpired(context, now = now)

        assertEquals(listOf("expired", "boundary"), removed.map { it.request.id })
        assertEquals(listOf("fresh", "nc"), BunkerRequestUtils.getBunkerRequests(now).map { it.request.id })
        verify(exactly = 1) { nm.cancel(expired.queueKey.hashCode()) }
        verify(exactly = 1) { nm.cancel(boundary.queueKey.hashCode()) }
        verify(exactly = 0) { nm.activeNotifications }
        verify(exactly = 0) { nm.cancelAll() }
    }

    @Test
    fun `pruneExpired clears remaining bunker channel notifications when queue empties`() {
        val now = 1_800_000_000L
        val expired = bunkerRequest("only-expired", expiresAt = now)
        BunkerRequestUtils.state.value = persistentListOf(expired)

        val bunkerSbn = mockk<StatusBarNotification> {
            every { notification } returns mockk { every { channelId } returns NotificationUtils.BUNKER_CHANNEL_ID }
            every { tag } returns null
            every { id } returns 999
        }
        val serviceSbn = mockk<StatusBarNotification> {
            every { notification } returns mockk { every { channelId } returns "ServiceChannel" }
            every { tag } returns null
            every { id } returns 1
        }
        val nm = mockk<NotificationManager>(relaxed = true) {
            every { activeNotifications } returns arrayOf(bunkerSbn, serviceSbn)
        }
        val context = mockk<Context>(relaxed = true) {
            every { getSystemService(NotificationManager::class.java) } returns nm
        }

        val removed = BunkerRequestUtils.pruneExpired(context, now = now)

        assertEquals(listOf("only-expired"), removed.map { it.request.id })
        assertTrue(BunkerRequestUtils.state.value.isEmpty())
        verify(exactly = 1) { nm.cancel(expired.queueKey.hashCode()) }
        verify(exactly = 1) { nm.cancel(null, 999) }
        verify(exactly = 0) { nm.cancel(null, 1) }
        verify(exactly = 0) { nm.cancelAll() }
    }

    @Test
    fun `addRequest drops already-expired requests and evicts stale items before enforcing queue cap`() {
        val now = 1_800_000_000L
        BunkerRequestUtils.addRequest(bunkerRequest("already-expired", expiresAt = now), now = now)
        assertTrue(BunkerRequestUtils.state.value.isEmpty())

        val staleBatch = (1..BunkerRequestUtils.MAX_QUEUED_REQUESTS).map { i ->
            bunkerRequest("stale-$i", expiresAt = now - 5)
        }
        BunkerRequestUtils.state.value = staleBatch.toPersistentList()

        BunkerRequestUtils.addRequest(bunkerRequest("fresh-new", expiresAt = now + 600), now = now)

        assertEquals(listOf("fresh-new"), BunkerRequestUtils.state.value.map { it.request.id })
    }

    @Test
    fun `takeIf removes expired matches and returns null, and getBunkerRequests filters expired items`() {
        val now = 1_800_000_000L
        val expired = bunkerRequest("expired", expiresAt = now - 10)
        val fresh = bunkerRequest("fresh", expiresAt = now + 60)
        BunkerRequestUtils.state.value = persistentListOf(expired, fresh)

        assertEquals(listOf("fresh"), BunkerRequestUtils.getBunkerRequests(now).map { it.request.id })
        assertNull(BunkerRequestUtils.takeIf(expired.queueKey, now = now) { true })
        assertEquals(listOf("fresh"), BunkerRequestUtils.state.value.map { it.request.id })
    }

    @Test
    fun `BunkerResponder sendResult and sendRejection ignore expired requests without touching storage or relays`() {
        val daos = relaxedApplicationDaos()
        val nm = mockk<NotificationManager>(relaxed = true)
        val activity = mockk<Activity>(relaxed = true)
        val amber = mockk<Amber>(relaxed = true) {
            every { getSystemService(Context.NOTIFICATION_SERVICE) } returns nm
            every { getSystemService(NotificationManager::class.java) } returns nm
            every { accountDatabases.daos(any()) } returns daos
            every { applicationIOScope } returns scope
        }
        val relayClient = amber.relayClient
        val responder = BunkerResponder(
            appContext = amber,
            settingsStore = amber,
            accountRepository = amber.accountDatabases,
            relayClient = relayClient,
            scope = scope,
            localBunkerRelay = mockk(relaxed = true),
            currentActivity = { activity },
        )
        val account = newTestAccount(scope)
        val expiredApprove = bunkerRequest("exp-approve", expiresAt = TimeUtils.now() - 5)
        val expiredReject = bunkerRequest("exp-reject", expiresAt = TimeUtils.now() - 5)
        BunkerRequestUtils.state.value = persistentListOf(expiredApprove, expiredReject)

        val approveLoading = mutableListOf<Boolean>()
        responder.sendResult(
            account = account,
            key = "clientKey",
            response = "sig",
            bunkerRequest = expiredApprove,
            kind = 1,
            onLoading = { approveLoading += it },
            rememberType = RememberType.ALWAYS,
        )

        val rejectLoading = mutableListOf<Boolean>()
        responder.sendRejection(
            key = "clientKey",
            account = account,
            bunkerRequest = expiredReject,
            appName = "TestApp",
            rememberType = RememberType.ALWAYS,
            signerType = SignerType.SIGN_EVENT,
            kind = 1,
            onLoading = { rejectLoading += it },
        )

        assertEquals(listOf(false), approveLoading)
        assertEquals(listOf(false), rejectLoading)
        assertTrue(BunkerRequestUtils.state.value.isEmpty())
        verify(exactly = 1) { nm.cancel(expiredApprove.queueKey.hashCode()) }
        verify(exactly = 1) { nm.cancel(expiredReject.queueKey.hashCode()) }
        coVerify(exactly = 0) { daos.permissionWriteDao.insertApplicationWithPermissions(any()) }
        verify(exactly = 0) { relayClient.ensureConnected() }
    }
}
