package com.greenart7c3.nostrsigner.service

import android.app.NotificationManager
import android.content.Context
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.publishNip46Reply
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.ui.RememberType
import com.greenart7c3.nostrsigner.ui.ToastManager
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class BunkerConnectDeleteAfterTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, ToastManager)
            mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt", "com.greenart7c3.nostrsigner.common.Nip46RepliesKt")
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt", "com.greenart7c3.nostrsigner.common.Nip46RepliesKt")
            unmockkObject(AmberLog, ToastManager)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, ToastManager, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName("com.greenart7c3.nostrsigner.commonsui.StringsKt").kotlin,
            Class.forName("com.greenart7c3.nostrsigner.common.Nip46RepliesKt").kotlin,
        )
        BunkerRequestUtils.clearRequests()
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { ToastManager.toast(any(), any()) } returns Unit
        every { getStringBlocking(any(), *anyVararg()) } returns ""
    }

    private val scopes = mutableListOf<CoroutineScope>()

    private fun testScope(): CoroutineScope = CoroutineScope(Dispatchers.Default + SupervisorJob()).also { scopes += it }

    @After
    fun tearDown() {
        scopes.forEach { it.cancel() }
        scopes.clear()
        BunkerRequestUtils.clearRequests()
    }

    private val clientKey = "cd".repeat(32)
    private val relay = NormalizedRelayUrl("wss://relay.example.com/")

    private class Harness(
        val responder: BunkerResponder,
        val stored: MutableMap<String, ApplicationWithPermissions>,
        val publishDone: CompletableDeferred<Unit>,
    )

    private fun harness(
        initial: ApplicationWithPermissions?,
        publishResult: Boolean = true,
        onInsert: (ApplicationWithPermissions) -> Unit = {},
    ): Harness {
        val stored = mutableMapOf<String, ApplicationWithPermissions>()
        initial?.let { stored[it.application.key] = it }

        val daos = relaxedApplicationDaos()
        coEvery { daos.applicationDao.getByKey(any()) } answers { stored[firstArg()] }
        coEvery { daos.applicationWriteDao.delete(any<String>()) } answers {
            stored.remove(firstArg())
        }
        coEvery { daos.applicationWriteDao.delete(any<ApplicationEntity>()) } answers {
            stored.remove(firstArg<ApplicationEntity>().key)
        }
        coEvery { daos.permissionWriteDao.insertApplicationWithPermissions(any()) } answers {
            val app = firstArg<ApplicationWithPermissions>()
            stored[app.application.key] = app
            onInsert(app)
        }

        val nm = mockk<NotificationManager>(relaxed = true)
        val appContext = mockk<Context>(relaxed = true)
        every { appContext.getSystemService(Context.NOTIFICATION_SERVICE) } returns nm
        every { appContext.getSystemService(NotificationManager::class.java) } returns nm

        val amber = mockk<Amber>(relaxed = true)
        every { amber.getSystemService(Context.NOTIFICATION_SERVICE) } returns nm
        every { amber.getSystemService(NotificationManager::class.java) } returns nm
        every { amber.accountDatabases.daos(any()) } returns daos
        every { amber.applicationContext } returns appContext
        every { amber.settings } returns AmberSettings(defaultRelays = listOf(relay))
        every { amber.applicationIOScope } returns testScope()
        every { amber.relayClient.ensureConnected() } returns Unit

        val publishDone = CompletableDeferred<Unit>()
        coEvery { publishNip46Reply(any(), any(), any(), any(), any(), any(), any()) } answers {
            publishDone.complete(Unit)
            publishResult
        }

        val responder = BunkerResponder(
            appContext = amber,
            settingsStore = amber,
            accountRepository = amber.accountDatabases,
            relayClient = amber.relayClient,
            scope = amber.applicationIOScope,
            localBunkerRelay = mockk(relaxed = true),
            currentActivity = { null },
        )
        return Harness(responder, stored, publishDone)
    }

    private fun placeholder(secret: String, deleteAfter: Long) = ApplicationWithPermissions(
        application = ApplicationEntity.empty().copy(
            key = secret,
            name = "BunkerApp",
            relays = listOf(relay),
            isConnected = false,
            secret = secret,
            useSecret = true,
            signPolicy = 1,
            deleteAfter = deleteAfter,
            localKey = generateBunkerPrivKey(),
        ),
        permissions = mutableListOf(),
    )

    private fun bunkerConnect(secret: String, isNostrConnectUri: Boolean = false) = AmberBunkerRequest(
        request = BunkerRequestConnect(id = "connect-1", remoteKey = clientKey, secret = secret),
        localKey = clientKey,
        relays = listOf(relay),
        currentAccount = "npub1test",
        nostrConnectSecret = "",
        closeApplication = true,
        name = "BunkerApp",
        signedEvent = null,
        encryptedData = null,
        encryptionType = EncryptionType.NIP44,
        isNostrConnectUri = isNostrConnectUri,
    )

    @Test
    fun `approving a bunker connect without overriding deleteAfter preserves the placeholder expiry`() = runBlocking {
        val secret = "sec-keep"
        val configuredExpiry = 1_800_003_600L
        val h = harness(placeholder(secret, configuredExpiry))
        val account = newTestAccount(testScope())

        h.responder.sendResult(
            account = account,
            key = clientKey,
            response = "ack",
            bunkerRequest = bunkerConnect(secret),
            kind = null,
            onLoading = {},
            signPolicy = 1,
            rememberType = RememberType.ALWAYS,
            deleteAfter = null,
        )

        withTimeout(5_000) { h.publishDone.await() }
        val connected = h.stored[clientKey]
        assertNotNull(connected)
        assertTrue(connected!!.application.isConnected)
        assertEquals(configuredExpiry, connected.application.deleteAfter)
    }

    @Test
    fun `approving a bunker connect with an explicit deleteAfter override updates or clears expiry`() = runBlocking {
        val secretClear = "sec-clear"
        val hClear = harness(placeholder(secretClear, 1_800_003_600L))
        val account = newTestAccount(testScope())

        hClear.responder.sendResult(
            account = account,
            key = clientKey,
            response = "ack",
            bunkerRequest = bunkerConnect(secretClear),
            kind = null,
            onLoading = {},
            signPolicy = 1,
            rememberType = RememberType.ALWAYS,
            deleteAfter = 0L,
        )
        withTimeout(5_000) { hClear.publishDone.await() }
        assertEquals(0L, hClear.stored[clientKey]?.application?.deleteAfter)

        val secretUpdate = "sec-update"
        val newExpiry = 1_900_000_000L
        val hUpdate = harness(placeholder(secretUpdate, 1_800_003_600L))
        hUpdate.responder.sendResult(
            account = account,
            key = clientKey,
            response = "ack",
            bunkerRequest = bunkerConnect(secretUpdate),
            kind = null,
            onLoading = {},
            signPolicy = 1,
            rememberType = RememberType.ALWAYS,
            deleteAfter = newExpiry,
        )
        withTimeout(5_000) { hUpdate.publishDone.await() }
        assertEquals(newExpiry, hUpdate.stored[clientKey]?.application?.deleteAfter)
    }

    @Test
    fun `approving a new nostrconnect uses 0L when deleteAfter is null and persists explicit values`() = runBlocking {
        val account = newTestAccount(testScope())
        val hDefault = harness(initial = null)
        hDefault.responder.sendResult(
            account = account,
            key = clientKey,
            response = "ack",
            bunkerRequest = bunkerConnect(secret = "", isNostrConnectUri = true),
            kind = null,
            onLoading = {},
            signPolicy = 1,
            rememberType = RememberType.ALWAYS,
            deleteAfter = null,
        )
        withTimeout(5_000) { hDefault.publishDone.await() }
        assertEquals(0L, hDefault.stored[clientKey]?.application?.deleteAfter)

        val explicitExpiry = 1_850_000_000L
        val hExplicit = harness(initial = null)
        hExplicit.responder.sendResult(
            account = account,
            key = clientKey,
            response = "ack",
            bunkerRequest = bunkerConnect(secret = "", isNostrConnectUri = true),
            kind = null,
            onLoading = {},
            signPolicy = 1,
            rememberType = RememberType.ALWAYS,
            deleteAfter = explicitExpiry,
        )
        withTimeout(5_000) { hExplicit.publishDone.await() }
        assertEquals(explicitExpiry, hExplicit.stored[clientKey]?.application?.deleteAfter)
    }

    @Test
    fun `reverting a failed bunker connect reply restores the placeholder with its original deleteAfter`() = runBlocking {
        val secret = "sec-revert"
        val configuredExpiry = 1_800_003_600L
        val restoredDeferred = CompletableDeferred<ApplicationWithPermissions>()
        val h = harness(placeholder(secret, configuredExpiry), publishResult = false) { app ->
            if (app.application.key == secret && !app.application.isConnected) {
                restoredDeferred.complete(app)
            }
        }
        val account = newTestAccount(testScope())

        h.responder.sendResult(
            account = account,
            key = clientKey,
            response = "ack",
            bunkerRequest = bunkerConnect(secret),
            kind = null,
            onLoading = {},
            signPolicy = 1,
            rememberType = RememberType.ALWAYS,
            deleteAfter = null,
        )

        val restored = withTimeout(5_000) { restoredDeferred.await() }
        assertFalse(restored.application.isConnected)
        assertEquals(configuredExpiry, restored.application.deleteAfter)
    }
}
