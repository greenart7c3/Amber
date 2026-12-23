package com.greenart7c3.nostrsigner.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.TrafficStats
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.AppDatabase
import com.greenart7c3.nostrsigner.database.ApplicationListDao
import com.greenart7c3.nostrsigner.database.RelayListWrapper
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.okhttp.HttpClientManager
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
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
import java.io.File
import java.net.ServerSocket
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class TorManagerAndLocalBunkerServerCoverageTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var nmCompat: NotificationManagerCompat
    private lateinit var settingsStore: SettingsStore
    private lateinit var accountRepository: AccountRepository
    private lateinit var relayClient: RelayClient
    private lateinit var nostrClient: NostrClient

    private var savedDestroy: (() -> Unit)? = null
    private var savedCheck: (() -> Int)? = null
    private var savedProgress: (() -> Int)? = null
    private var savedTimeoutMs: Long = 0L
    private var savedPollMs: Long = 0L

    companion object {
        private const val STRINGS_KT = "com.greenart7c3.nostrsigner.commonsui.StringsKt"

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, BuildFlavorChecker, SavedAccounts, LocalPreferences)
            mockkStatic(STRINGS_KT)
            mockkStatic(NotificationManagerCompat::class, ContextCompat::class, PendingIntent::class, TrafficStats::class)
            mockkConstructor(
                Intent::class,
                NotificationCompat.Builder::class,
                NotificationChannelCompat.Builder::class,
                NotificationChannelGroupCompat.Builder::class,
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(
                Intent::class,
                NotificationCompat.Builder::class,
                NotificationChannelCompat.Builder::class,
                NotificationChannelGroupCompat.Builder::class,
            )
            unmockkStatic(NotificationManagerCompat::class, ContextCompat::class, PendingIntent::class, TrafficStats::class)
            unmockkStatic(STRINGS_KT)
            unmockkObject(AmberLog, BuildFlavorChecker, SavedAccounts, LocalPreferences)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, BuildFlavorChecker, SavedAccounts, LocalPreferences, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName(STRINGS_KT).kotlin,
            NotificationManagerCompat::class,
            ContextCompat::class,
            PendingIntent::class,
            TrafficStats::class,
        )
        clearConstructorMockk(
            Intent::class,
            NotificationCompat.Builder::class,
            NotificationChannelCompat.Builder::class,
            NotificationChannelGroupCompat.Builder::class,
        )

        savedDestroy = TorManager.destroyArtiClient
        savedCheck = TorManager.checkBootstrapped
        savedProgress = TorManager.readBootstrapProgressPermille
        savedTimeoutMs = TorManager.bootstrapTimeoutMs
        savedPollMs = TorManager.bootstrapPollMs
        resetTorManagerFields()

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.i(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>(), any()) } returns Unit
        every { AmberLog.e(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { BuildFlavorChecker.isBenchmarkFlavor() } returns false
        every { SavedAccounts.all(any()) } returns emptyList()
        every { LocalPreferences.saveSettingsToEncryptedStorage(any(), any()) } returns Unit
        every { getStringBlocking(any(), *anyVararg()) } returns "tor-text"
        every { TrafficStats.getThreadStatsTag() } returns -1
        every { TrafficStats.setThreadStatsTag(any()) } returns Unit
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED
        every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { PendingIntent.getBroadcast(any(), any(), any(), any()) } returns mockk(relaxed = true)

        nmCompat = mockk(relaxed = true)
        every { NotificationManagerCompat.from(any()) } returns nmCompat
        stubNotificationBuilders()

        context = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } returns File(tempFolder.root, "files").apply { mkdirs() }
            every { cacheDir } returns File(tempFolder.root, "cache").apply { mkdirs() }
        }
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings(defaultRelays = listOf(NormalizedRelayUrl("wss://relay-a.example.com/")))
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        accountRepository = mockk(relaxed = true)
        nostrClient = mockk(relaxed = true)
        relayClient = mockk(relaxed = true) {
            every { client } returns nostrClient
        }
    }

    private fun stubNotificationBuilders() {
        every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
        val builtNotif = mockk<Notification>(relaxed = true)
        every { anyConstructed<NotificationCompat.Builder>().setContentTitle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentText(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setSmallIcon(any<Int>()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setOngoing(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setOnlyAlertOnce(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentIntent(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().addAction(any<Int>(), any(), any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setProgress(any(), any(), any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().build() } returns builtNotif

        val groupMock = mockk<NotificationChannelGroupCompat>(relaxed = true) { every { id } returns "TorGroup" }
        val channelMock = mockk<NotificationChannelCompat>(relaxed = true) { every { id } returns "TorChannel" }
        every { anyConstructed<NotificationChannelGroupCompat.Builder>().setName(any()) } answers { self as NotificationChannelGroupCompat.Builder }
        every { anyConstructed<NotificationChannelGroupCompat.Builder>().setDescription(any()) } answers { self as NotificationChannelGroupCompat.Builder }
        every { anyConstructed<NotificationChannelGroupCompat.Builder>().build() } returns groupMock
        every { anyConstructed<NotificationChannelCompat.Builder>().setName(any()) } answers { self as NotificationChannelCompat.Builder }
        every { anyConstructed<NotificationChannelCompat.Builder>().setDescription(any()) } answers { self as NotificationChannelCompat.Builder }
        every { anyConstructed<NotificationChannelCompat.Builder>().setSound(any(), any()) } answers { self as NotificationChannelCompat.Builder }
        every { anyConstructed<NotificationChannelCompat.Builder>().setGroup(any()) } answers { self as NotificationChannelCompat.Builder }
        every { anyConstructed<NotificationChannelCompat.Builder>().build() } returns channelMock
    }

    @After
    fun tearDown() {
        TorManager.destroyArtiClient = savedDestroy ?: {}
        TorManager.checkBootstrapped = savedCheck ?: { 0 }
        TorManager.readBootstrapProgressPermille = savedProgress ?: { 0 }
        TorManager.bootstrapTimeoutMs = savedTimeoutMs
        TorManager.bootstrapPollMs = savedPollMs
        TorManager.stop()
        resetTorManagerFields()
        HttpClientManager.clearProxy()
    }

    private fun resetTorManagerFields() {
        TorManager::class.java.getDeclaredField("appContext").apply { isAccessible = true }.set(TorManager, null)
        TorManager::class.java.getDeclaredField("portCollectorStarted").apply { isAccessible = true }.set(TorManager, false)
        TorManager::class.java.getDeclaredField("restarting").apply { isAccessible = true }.set(TorManager, false)
    }

    @Test
    fun `TorManager handles init notifications bootstrap progress success timeout legacy cleanup and stop`() = runTest {
        TorManager.destroyArtiClient = {}
        TorManager.bootstrapPollMs = 1L
        TorManager.bootstrapTimeoutMs = 50L

        TorManager.init(context)
        TorManager.init(context)
        verify(exactly = 1) { nmCompat.createNotificationChannelGroup(any<NotificationChannelGroupCompat>()) }
        verify(exactly = 1) { nmCompat.createNotificationChannel(any<NotificationChannelCompat>()) }

        TorManager.showRetrying()
        TorManager.showFailed()
        assertTrue(TorManager.status.value is TorStatus.Failed)
        TorManager.cancelNotification()
        verify(atLeast = 2) { nmCompat.notify(3, any()) }
        verify(atLeast = 1) { nmCompat.cancel(3) }

        var polls = 0
        TorManager.checkBootstrapped = { if (++polls >= 2) 1 else 0 }
        TorManager.readBootstrapProgressPermille = { 550 }
        TorManager.reportConnectedOnceBootstrapped()
        assertTrue(TorManager.isRunning.value)
        assertEquals(TorStatus.Connected, TorManager.status.value)

        TorManager.stop()
        assertFalse(TorManager.isRunning.value)
        assertEquals(TorStatus.Stopped, TorManager.status.value)

        TorManager.checkBootstrapped = { 0 }
        TorManager.readBootstrapProgressPermille = { 0 }
        TorManager.reportConnectedOnceBootstrapped()
        assertTrue(TorManager.status.value is TorStatus.Failed)

        val legacyDir = File(context.filesDir, "kmptor").apply { mkdirs() }
        val deleteLegacy = TorManager::class.java.getDeclaredMethod("deleteLegacyKmpTorData", Context::class.java).apply { isAccessible = true }
        deleteLegacy.invoke(TorManager, context)
        assertFalse(legacyDir.exists())
    }

    @Test
    fun `LocalBunkerRelayServer manages port settings start stop applySetting and changePort`() = runTest {
        val freePort = ServerSocket(0).use { it.localPort }
        val otherPort = ServerSocket(0).use { it.localPort }
        settingsStore.settings = settingsStore.settings.copy(localBunkerServer = true, localBunkerPort = freePort)

        val listDao = mockk<ApplicationListDao>(relaxed = true) {
            coEvery { getAllRelayLists() } returns emptyList()
            every { getAllKeys() } returns listOf("clientKey1")
        }
        val appDb = mockk<AppDatabase>(relaxed = true) { every { applicationListDao() } returns listDao }
        every { accountRepository.getDatabase(any()) } returns appDb
        val acc = newTestAccount(backgroundScope)
        every { SavedAccounts.all(context) } returns listOf(AccountInfo(acc.npub, false))

        val server = LocalBunkerRelayServer(context, settingsStore, accountRepository, relayClient)
        try {
            assertEquals(freePort, server.port())
            assertTrue(LocalBunkerRelayServer.defaultPort > 0)

            server.startIfEnabled()
            assertTrue(server.newBunkerRelays().any { it.url.contains("127.0.0.1:$freePort") })

            coEvery { listDao.getAllRelayLists() } returns listOf(
                RelayListWrapper(listOf(NormalizedRelayUrl("ws://127.0.0.1:$freePort/"))),
            )
            assertFalse(server.changePort(otherPort))

            coEvery { listDao.getAllRelayLists() } returns emptyList()
            assertTrue(server.changePort(otherPort))
            assertEquals(otherPort, settingsStore.settings.localBunkerPort)
            coVerify(atLeast = 1) { relayClient.resetRelayConnections("local bunker relay setting changed") }

            settingsStore.settings = settingsStore.settings.copy(localBunkerServer = false)
            server.applySetting()
            assertFalse(server.newBunkerRelays().any { it.url.contains("127.0.0.1") })

            every { BuildFlavorChecker.isOfflineFlavor() } returns true
            assertFalse(server.changePort(freePort))
        } finally {
            server.stop()
        }
    }

    @Test
    fun `ProxyResponseSubscription handles transient connect NIP44 and NIP04 responses and auth signers`() = runTest {
        val subIds = mutableListOf<String>()
        every { nostrClient.subscribe(any(), any()) } answers { subIds.add(firstArg()) }

        val relayUrl = NormalizedRelayUrl("wss://proxy-relay.example.com/")
        val sub = ProxyResponseSubscription(nostrClient, context, this)

        val localKp = KeyPair()
        val remoteKp = KeyPair()
        val remoteSigner = NostrSignerInternal(remoteKp)
        val localPub = localKp.pubKey.toHexKey()
        val remotePub = remoteKp.pubKey.toHexKey()

        val authSigner = NostrSignerInternal(localKp)
        sub.registerTransientAuthSigner(authSigner)
        assertTrue(authSigner in sub.transientAuthSigners)
        sub.unregisterTransientAuthSigner(authSigner)
        assertFalse(authSigner in sub.transientAuthSigners)
        assertNull(sub.resolveForTaggedKey(localPub))

        val deferred = async {
            sub.awaitInitialConnect(localKp, listOf(relayUrl), secret = "sec-xyz", timeoutMs = 5_000L)
        }
        runCurrent()
        assertEquals(1, subIds.size)

        val connectReqJson = """{"id":"c1","method":"connect","params":["$remotePub","sec-xyz"]}"""
        val encrypted = remoteSigner.nip44Encrypt(connectReqJson, localPub)
        val ev = remoteSigner.signerSync.sign<com.vitorpamplona.quartz.nip01Core.core.Event>(
            createdAt = TimeUtils.now(),
            kind = NostrConnectEvent.KIND,
            tags = arrayOf(arrayOf("p", localPub)),
            content = encrypted,
        )
        val relayMock = mockk<IRelayClient>(relaxed = true) { every { url } returns relayUrl }
        sub.onIncomingMessage(relayMock, "", EventMessage(subIds.first(), ev))
        advanceUntilIdle()

        assertEquals(remotePub, deferred.await())
        assertNotNull(sub.subscribedRelays.value)
    }
}
