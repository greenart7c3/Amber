package com.greenart7c3.nostrsigner.service

import android.content.Context
import android.util.Log
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.models.TorMode
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.fetchAll
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip17Dm.NIP17Factory
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteBunkerAndReportSenderCoverageTest {
    private val relayA = NormalizedRelayUrl("wss://relay-a.example.com/")
    private val remoteKp = KeyPair()
    private val remotePub = remoteKp.pubKey.toHexKey()
    private val remoteSigner = NostrSignerInternal(remoteKp)

    private lateinit var context: Context
    private lateinit var accountRepository: AccountRepository
    private lateinit var logDao: LogDao
    private lateinit var nostrClient: NostrClient
    private lateinit var relayClient: RelayClient
    private lateinit var proxySubscription: ProxyResponseSubscription
    private lateinit var settingsStore: SettingsStore

    companion object {
        private const val PUBLISH_EXT = "com.vitorpamplona.quartz.nip01Core.relay.client.accessories.NostrClientPublishExtKt"
        private const val FETCH_ALL_EXT = "com.vitorpamplona.quartz.nip01Core.relay.client.accessories.NostrClientFetchAllExtKt"
        private const val EVENT_VERIFY_EXT = "com.vitorpamplona.quartz.nip01Core.crypto.EventExtKt"
        private const val REPORT_SENDER_KT = "com.greenart7c3.nostrsigner.service.ReportSenderKt"

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, BuildFlavorChecker, TorManager)
            mockkStatic(PUBLISH_EXT, FETCH_ALL_EXT, EVENT_VERIFY_EXT, REPORT_SENDER_KT)
            mockkStatic(Log::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic(Log::class)
            unmockkStatic(PUBLISH_EXT, FETCH_ALL_EXT, EVENT_VERIFY_EXT, REPORT_SENDER_KT)
            unmockkObject(AmberLog, BuildFlavorChecker, TorManager)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, BuildFlavorChecker, TorManager, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName(PUBLISH_EXT).kotlin,
            Class.forName(FETCH_ALL_EXT).kotlin,
            Class.forName(EVENT_VERIFY_EXT).kotlin,
            Class.forName(REPORT_SENDER_KT).kotlin,
            Log::class,
        )

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>(), any()) } returns Unit
        every { AmberLog.e(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
        every { Log.isLoggable(any(), any()) } returns false
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { any<Event>().verify() } returns true

        context = mockk(relaxed = true)
        logDao = mockk(relaxed = true)
        val logDb = mockk<LogDatabase>(relaxed = true) { every { dao() } returns logDao }
        accountRepository = mockk(relaxed = true) { every { getLogDatabase(any()) } returns logDb }
        nostrClient = mockk(relaxed = true)
        relayClient = mockk(relaxed = true) { every { client } returns nostrClient }
        proxySubscription = mockk(relaxed = true)
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings(defaultProfileRelays = listOf(relayA), torMode = TorMode.DISABLED)
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
    }

    private fun stubInstantReply(resultProvider: (method: String) -> Pair<String?, String?>) {
        coEvery { nostrClient.publishAndConfirm(any(), any(), any(), any()) } coAnswers {
            val ev = secondArg<Event>()
            val decrypted = remoteSigner.decrypt(ev.content, ev.pubKey)
            val obj = Json.parseToJsonElement(decrypted).jsonObject
            val id = (obj["id"] as JsonPrimitive).content
            val method = (obj["method"] as JsonPrimitive).content
            val (res, err) = resultProvider(method)
            RemoteBunkerClient.deliverResponse(BunkerResponse(id, res, err))
            true
        }
    }

    private fun newProxyAccount(localKp: KeyPair, scope: CoroutineScope): Account = Account(
        signer = NostrSignerInternal(localKp),
        name = MutableStateFlow("Proxy"),
        picture = MutableStateFlow(""),
        signPolicy = 0,
        didBackup = false,
        scope = scope,
        proxy = ProxyAccountMetadata(remotePub, listOf(relayA), "Bunker", remotePub),
        keyAccessCheck = {},
    )

    @Test
    fun `RemoteBunkerClient executes sign encrypt decrypt psbt and zap`() = runTest(UnconfinedTestDispatcher()) {
        RemoteBunkerClient.install(accountRepository, backgroundScope, { relayClient }, { proxySubscription }, settingsStore)
        val localKp = KeyPair()
        val proxyAcc = newProxyAccount(localKp, backgroundScope)
        val signedEventJson = remoteSigner.signerSync.sign<Event>(100L, 1, emptyArray(), "hi").toJson()
        stubInstantReply { method ->
            when (method) {
                "sign_event" -> signedEventJson to null
                else -> "res-$method" to null
            }
        }

        val signed1 = RemoteBunkerClient.remoteSignEvent(proxyAcc, EventTemplate<Event>(100L, 1, emptyArray(), "hi"))
        assertEquals("hi", signed1.content)
        val signed2 = RemoteBunkerClient.remoteSignEventSync(proxyAcc, 100L, 1, emptyArray(), "hi")
        assertEquals("hi", signed2.content)
        assertEquals("res-nip44_encrypt", RemoteBunkerClient.remoteEncrypt(proxyAcc, "pt", remotePub, useNip44 = true))
        assertEquals("res-nip04_encrypt", RemoteBunkerClient.remoteEncrypt(proxyAcc, "pt", remotePub, useNip44 = false))
        assertEquals("res-nip44_decrypt", RemoteBunkerClient.remoteDecrypt(proxyAcc, "ct", remotePub, useNip44 = true))
        assertEquals("res-nip04_decrypt", RemoteBunkerClient.remoteDecrypt(proxyAcc, "ct", remotePub, useNip44 = false))
        val nip04Ct = remoteSigner.nip04Encrypt("pt", remotePub)
        assertEquals("res-nip04_decrypt", RemoteBunkerClient.remoteDecryptAuto(proxyAcc, nip04Ct, remotePub))
        assertEquals("res-nip44_decrypt", RemoteBunkerClient.remoteDecryptAuto(proxyAcc, "nip44payload", remotePub))
        assertEquals("res-decrypt_zap_event", RemoteBunkerClient.remoteDecryptZapEvent(proxyAcc, "{}"))
        assertEquals("res-sign_psbt", RemoteBunkerClient.remoteSignPsbt(proxyAcc, "70736274ff"))
    }

    @Test
    fun `RemoteBunkerPairing rawRequest and RemoteBunkerClient error paths`() = runTest(UnconfinedTestDispatcher()) {
        RemoteBunkerClient.install(accountRepository, backgroundScope, { relayClient }, { proxySubscription }, settingsStore)
        val localKp = KeyPair()
        val proxyAcc = newProxyAccount(localKp, backgroundScope)
        val localSigner = NostrSignerInternal(localKp)
        stubInstantReply { method -> "res-$method" to null }

        val rawResp = RemoteBunkerClient.rawRequest(localSigner, remotePub, listOf(relayA), "ping", emptyList())
        assertEquals("res-ping", rawResp?.result)
        assertNull(RemoteBunkerClient.rawRequest(localSigner, remotePub, emptyList(), "ping", emptyList()))

        RemoteBunkerPairing.registerTransientAuthSigner(localSigner)
        RemoteBunkerPairing.unregisterTransientAuthSigner(localSigner)
        RemoteBunkerPairing.registerTransientLogin(localKp.privKey!!, remotePub)
        RemoteBunkerPairing.subscribeForLocalKey(localKp.pubKey.toHexKey(), listOf(relayA))
        RemoteBunkerPairing.clearTransient(localKp.pubKey.toHexKey())
        assertEquals("res-connect", RemoteBunkerPairing.connect(localSigner, remotePub, listOf(relayA), "sec", "sign_event:1")?.result)
        assertEquals("res-get_public_key", RemoteBunkerPairing.getPublicKey(localSigner, remotePub, listOf(relayA))?.result)

        stubInstantReply { _ -> null to "remote denied" }
        assertTrue(runCatching { RemoteBunkerClient.remoteSignPsbt(proxyAcc, "70736274ff") }.exceptionOrNull() is RemoteBunkerException)

        stubInstantReply { _ -> null to null }
        assertTrue(runCatching { RemoteBunkerClient.remoteSignPsbt(proxyAcc, "70736274ff") }.exceptionOrNull() is RemoteBunkerException)

        val nonProxy = newTestAccount(backgroundScope)
        assertTrue(runCatching { RemoteBunkerClient.request(nonProxy, "ping", emptyList()) }.isFailure)

        RemoteBunkerClient.install(accountRepository, backgroundScope, { relayClient }, { proxySubscription }, settingsStore) { false }
        assertNull(RemoteBunkerClient.request(proxyAcc, "ping", emptyList()))
    }

    @Test
    fun `ReportSender resolves inbox relays and sends developer DMs`() = runBlocking {
        val dmRelayList = Event(
            id = "dm1",
            pubKey = Amber.DEVELOPER_HEX_KEY,
            createdAt = 100L,
            kind = 10050,
            tags = arrayOf(arrayOf("relay", "wss://inbox.example.com/")),
            content = "",
            sig = "sig",
        )
        coEvery { nostrClient.fetchAll(any<NormalizedRelayUrl>(), any<List<Filter>>(), any<Long>()) } returns listOf(dmRelayList)
        val resolved = resolveDeveloperDmRelays(nostrClient, settingsStore)
        assertEquals(setOf(NormalizedRelayUrl("wss://inbox.example.com/")), resolved)

        coEvery { nostrClient.fetchAll(any<NormalizedRelayUrl>(), any<List<Filter>>(), any<Long>()) } throws IllegalStateException("relay down")
        assertTrue(resolveDeveloperDmRelays(nostrClient, settingsStore).isEmpty())

        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
        try {
            coEvery { resolveDeveloperDmRelays(any(), any()) } returns setOf(relayA)
            coEvery { any<NostrClient>().publishAndConfirm(any(), any(), any(), any()) } returns true
            val acc = newTestAccount(testScope)
            sendDeveloperDm(relayClient, settingsStore, testScope, "crash", 3600L) {
                NIP17Factory().createMessageNIP17(it, acc.signer)
            }
            coVerify(atLeast = 1) { any<NostrClient>().publishAndConfirm(any(), any(), any(), any()) }

            coEvery { resolveDeveloperDmRelays(any(), any()) } returns emptySet()
            sendDeveloperDm(relayClient, settingsStore, testScope, "crash2", 3600L) {
                NIP17Factory().createMessageNIP17(it, acc.signer)
            }

            coEvery { sendDeveloperDm(any(), any(), any(), any(), any(), any()) } returns Unit
            val sender = ReportSender(context, relayClient, settingsStore, testScope)
            val done1 = CompletableDeferred<Unit>()
            sender.send(account = null, report = "anon crash", copyToClipboard = {}, anonymous = true) { assertTrue(done1.complete(Unit)) }
            withTimeout(3_000) { done1.await() }

            coEvery { sendDeveloperDm(any(), any(), any(), any(), any(), any()) } throws IllegalStateException("dm err")
            val done2 = CompletableDeferred<Unit>()
            sender.send(account = acc, report = "signed crash", copyToClipboard = {}, anonymous = false) { assertTrue(done2.complete(Unit)) }
            withTimeout(3_000) { done2.await() }
        } finally {
            testScope.cancel()
        }
    }

    @Test
    fun `TorStartup retries until failure recovers on running and handles waitIfNeeded`() = runTest(UnconfinedTestDispatcher()) {
        val runningFlow = MutableStateFlow(false)
        val statusFlow = MutableStateFlow<TorStatus>(TorStatus.Failed("err"))
        every { TorManager.isRunning } returns runningFlow
        every { TorManager.status } returns statusFlow
        every { TorManager.start(any(), any()) } returns Unit
        every { TorManager.stop() } returns Unit
        every { TorManager.showRetrying() } returns Unit
        every { TorManager.showFailed() } returns Unit

        val disabledStartup = TorStartup(context, settingsStore, relayClient, backgroundScope)
        assertTrue(disabledStartup.start())
        disabledStartup.waitIfNeeded()

        settingsStore.settings = settingsStore.settings.copy(torMode = TorMode.BUILTIN)
        val failingStartup = TorStartup(context, settingsStore, relayClient, backgroundScope)
        assertFalse(failingStartup.start())
        runCurrent()
        verify(atLeast = 4) { TorManager.showRetrying() }
        verify(exactly = 1) { TorManager.showFailed() }

        runningFlow.value = true
        runCurrent()
        verify(atLeast = 1) { nostrClient.resetBackoff() }
        coVerify(atLeast = 1) { relayClient.checkForNewRelaysAndUpdateAllFilters(true) }

        failingStartup.waitIfNeeded()
    }
}
