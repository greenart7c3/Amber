package com.greenart7c3.nostrsigner.relays

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.TrafficStats
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.service.NotificationUtils
import com.greenart7c3.nostrsigner.service.NotificationUtils.sendErrorNotification
import com.greenart7c3.nostrsigner.ui.ToastManager
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.client.stats.RelayStat
import com.vitorpamplona.quartz.nip01Core.relay.client.stats.RelayStats
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.OkMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toRelay.EventCmd
import com.vitorpamplona.quartz.nip01Core.relay.commands.toRelay.ReqCmd
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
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
import java.net.ServerSocket
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

class RelaysAndOkHttpCoverageTest {
    private val relayA = NormalizedRelayUrl("wss://relay-a.example.com/")
    private val relayB = NormalizedRelayUrl("wss://relay-b.example.com/")
    private val localRelay = NormalizedRelayUrl("ws://127.0.0.1:7777/")

    private lateinit var appContext: Context
    private lateinit var nm: NotificationManager
    private lateinit var nmCompat: NotificationManagerCompat
    private lateinit var settingsStore: SettingsStore
    private lateinit var accountRepository: AccountRepository
    private lateinit var logDao: LogDao

    companion object {
        private const val STRINGS_KT = "com.greenart7c3.nostrsigner.commonsui.StringsKt"

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, BuildFlavorChecker, SavedAccounts, ToastManager, NotificationUtils)
            mockkStatic(STRINGS_KT)
            mockkStatic(NotificationManagerCompat::class, ContextCompat::class, PendingIntent::class, TrafficStats::class, Log::class)
            mockkConstructor(
                Intent::class,
                NotificationCompat.BigTextStyle::class,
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
                NotificationCompat.BigTextStyle::class,
                NotificationCompat.Builder::class,
                NotificationChannelCompat.Builder::class,
                NotificationChannelGroupCompat.Builder::class,
            )
            unmockkStatic(NotificationManagerCompat::class, ContextCompat::class, PendingIntent::class, TrafficStats::class, Log::class)
            unmockkStatic(STRINGS_KT)
            unmockkObject(AmberLog, BuildFlavorChecker, SavedAccounts, ToastManager, NotificationUtils)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, BuildFlavorChecker, SavedAccounts, ToastManager, NotificationUtils, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName(STRINGS_KT).kotlin,
            NotificationManagerCompat::class,
            ContextCompat::class,
            PendingIntent::class,
            TrafficStats::class,
            Log::class,
        )
        clearConstructorMockk(
            Intent::class,
            NotificationCompat.BigTextStyle::class,
            NotificationCompat.Builder::class,
            NotificationChannelCompat.Builder::class,
            NotificationChannelGroupCompat.Builder::class,
        )
        AmberListenerSingleton.clearErrorMessages()
        RelayHealthTracker.reset()
        Amber.isAppInForeground = false

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { getStringBlocking(any(), *anyVararg()) } returns "status"
        every { ToastManager.toast(any(), any()) } returns Unit
        every { TrafficStats.getThreadStatsTag() } returns -1
        every { TrafficStats.setThreadStatsTag(any()) } returns Unit
        every { TrafficStats.tagSocket(any()) } returns Unit
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED
        every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { PendingIntent.getBroadcast(any(), any(), any(), any()) } returns mockk(relaxed = true)

        nmCompat = mockk(relaxed = true)
        every { NotificationManagerCompat.from(any()) } returns nmCompat
        stubNotificationBuilders()

        nm = mockk(relaxed = true)
        with(NotificationUtils) {
            every { nm.sendErrorNotification(any(), any(), any(), any(), any(), any()) } returns Unit
        }
        appContext = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { getSystemService(Context.NOTIFICATION_SERVICE) } returns nm
        }
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings(privacyMode = false, torMode = TorMode.DISABLED)
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        logDao = mockk(relaxed = true)
        val logDb = mockk<LogDatabase>(relaxed = true) { every { dao() } returns logDao }
        accountRepository = mockk(relaxed = true) {
            every { getLogDatabase(any()) } returns logDb
        }
    }

    private fun stubNotificationBuilders() {
        every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
        every { anyConstructed<NotificationCompat.BigTextStyle>().bigText(any()) } answers { self as NotificationCompat.BigTextStyle }
        every { anyConstructed<NotificationCompat.BigTextStyle>().setBigContentTitle(any()) } answers { self as NotificationCompat.BigTextStyle }
        every { anyConstructed<NotificationCompat.BigTextStyle>().setSummaryText(any()) } answers { self as NotificationCompat.BigTextStyle }
        val builtNotif = mockk<Notification>(relaxed = true)
        every { anyConstructed<NotificationCompat.Builder>().setContentTitle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentText(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setSmallIcon(any<Int>()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setCategory(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setOngoing(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setGroup(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setGroupSummary(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentIntent(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().addAction(any<Int>(), any(), any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setStyle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setPriority(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setOnlyAlertOnce(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().build() } returns builtNotif

        val grp = mockk<NotificationChannelGroupCompat>(relaxed = true) { every { id } returns "Group" }
        val ch = mockk<NotificationChannelCompat>(relaxed = true) { every { id } returns "Channel" }
        every { anyConstructed<NotificationChannelGroupCompat.Builder>().setName(any()) } answers { self as NotificationChannelGroupCompat.Builder }
        every { anyConstructed<NotificationChannelGroupCompat.Builder>().setDescription(any()) } answers { self as NotificationChannelGroupCompat.Builder }
        every { anyConstructed<NotificationChannelGroupCompat.Builder>().build() } returns grp
        every { anyConstructed<NotificationChannelCompat.Builder>().setName(any()) } answers { self as NotificationChannelCompat.Builder }
        every { anyConstructed<NotificationChannelCompat.Builder>().setDescription(any()) } answers { self as NotificationChannelCompat.Builder }
        every { anyConstructed<NotificationChannelCompat.Builder>().setSound(any(), any()) } answers { self as NotificationChannelCompat.Builder }
        every { anyConstructed<NotificationChannelCompat.Builder>().setGroup(any()) } answers { self as NotificationChannelCompat.Builder }
        every { anyConstructed<NotificationChannelCompat.Builder>().build() } returns ch
    }

    @After
    fun tearDown() {
        AmberListenerSingleton.clearErrorMessages()
        RelayHealthTracker.reset()
        Amber.isAppInForeground = false
    }

    @Test
    fun `AmberRelayStats channels foreground notification status counters and relayStatus flow`() = runBlocking {
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
        try {
            val availFlow = MutableStateFlow(setOf(relayA, relayB))
            val connFlow = MutableStateFlow(setOf(relayA))
            val client = mockk<NostrClient>(relaxed = true) {
                every { availableRelaysFlow() } returns availFlow
                every { connectedRelaysFlow() } returns connFlow
            }
            val relayStat = mockk<RelayStat>(relaxed = true) {
                every { errorCounter } returns 2
            }
            val relayStats = mockk<RelayStats>(relaxed = true) {
                every { this@mockk.get(any()) } returns relayStat
            }
            val stats = AmberRelayStats(client, appContext, settingsStore, relayStats, testScope, availFlow, MutableStateFlow(false))
            stats.createNotificationChannel()
            assertNotNull(stats.createForegroundNotification())

            stats.addSent(relayA)
            stats.addFailed(relayB)
            assertEquals(1L, stats.get(relayA).sent)
            assertEquals(1L, stats.get(relayB).failed)

            val manyRelays = (1..10).map { NormalizedRelayUrl("wss://r$it.example.com/") }.toSet()
            assertNotNull(stats.createNotification(setOf(manyRelays.first()), manyRelays, forceCreate = false))
            assertNull(stats.createNotification(setOf(manyRelays.first()), manyRelays, forceCreate = false))
            assertNotNull(stats.createNotification(setOf(manyRelays.first()), manyRelays, forceCreate = true))

            assertNull(stats.createNotification(emptySet(), emptySet()))
            verify(atLeast = 1) { nmCompat.cancel(2) }

            settingsStore.settings.killSwitch.value = true
            assertNotNull(stats.createNotification(emptySet(), emptySet(), forceCreate = true))

            val pair = withTimeout(5_000) { stats.relayStatus.first() }
            assertEquals(setOf(relayA), pair.second)
            stats.updateNotification()
            verify(atLeast = 1) { nmCompat.notify(2, any()) }
        } finally {
            testScope.cancel()
        }
    }

    @Test
    fun `AmberListenerSingleton caps messages and shows toast or error notification`() {
        repeat(AmberListenerSingleton.MAX_ERROR_MESSAGES + 5) { i ->
            AmberListenerSingleton.addErrorMessage("err-$i")
        }
        assertEquals(AmberListenerSingleton.MAX_ERROR_MESSAGES, AmberListenerSingleton.snapshotErrorMessages().size)

        Amber.isAppInForeground = true
        AmberListenerSingleton.showErrorMessage(appContext)
        verify(exactly = 1) { ToastManager.toast("Error", "err-36") }
        assertTrue(AmberListenerSingleton.snapshotErrorMessages().isEmpty())

        Amber.isAppInForeground = false
        AmberListenerSingleton.showErrorMessage(appContext)
        AmberListenerSingleton.addErrorMessage("bg-err")
        AmberListenerSingleton.showErrorMessage(appContext)
        with(NotificationUtils) {
            verify(exactly = 1) { nm.sendErrorNotification(any(), "bg-err", any(), null, "ErrorID", appContext) }
        }
    }

    @Test
    fun `NostrClientLoggerListener logs lifecycle tracks failures and updates stats`() = runBlocking {
        val listenerScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
        try {
            every { SavedAccounts.current(appContext) } returns "npub1cur"
            val stats = mockk<AmberRelayStats>(relaxed = true)
            val rc = mockk<RelayClient>(relaxed = true) {
                every { intentionalDisconnectTime } returns 0L
            }
            var markedDeadCount = 0
            val listener = NostrClientLoggerListener(appContext, stats, listenerScope, settingsStore, rc, accountRepository) {
                markedDeadCount++
            }
            val relay = mockk<IRelayClient>(relaxed = true) { every { url } returns relayA }

            listener.onConnecting(relay)
            listener.onConnected(relay, pingMillis = 25, compressed = true)
            listener.onDisconnected(relay)
            listener.onSent(relay, "[]", mockk<ReqCmd>(relaxed = true), true)
            listener.onSent(relay, "[]", mockk<EventCmd>(relaxed = true), false)
            listener.onIncomingMessage(relay, "[]", OkMessage("ev1", true, ""))
            listener.onIncomingMessage(relay, "[]", OkMessage("ev2", false, "rejected"))

            verify(exactly = 1) { stats.addSent(relayA) }
            verify(exactly = 1) { stats.addFailed(relayA) }
            assertTrue(AmberListenerSingleton.snapshotErrorMessages().contains("rejected"))

            every { SavedAccounts.current(appContext) } returns null
            every { SavedAccounts.all(appContext) } returns listOf(AccountInfo("npub1a", false))
            repeat(12) { listener.onCannotConnect(relay, "refused") }
            assertTrue(markedDeadCount >= 1)
            coVerify(atLeast = 12) { logDao.insertLogIfEnabled(any()) }

            every { rc.intentionalDisconnectTime } returns System.currentTimeMillis()
            listener.onCannotConnect(relay, "intentional")
        } finally {
            listenerScope.cancel()
        }
    }

    @Test
    fun `AppRelayClient handles proxy policies relay subscription updates proxy probing and reconnects`() = runBlocking {
        val clientScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
        var createdClient: AppRelayClient? = null
        try {
            var settingsLoaded = false
            var updatedCount = 0
            var closedCount = 0
            val client = AppRelayClient(
                appContext = appContext,
                settingsStore = settingsStore,
                isSettingsLoaded = { settingsLoaded },
                scope = clientScope,
                updateSubscriptions = { updatedCount++ },
                closeSubscriptions = { closedCount++ },
            )
            createdClient = client

            assertFalse(client.isRelayProxied(localRelay))
            assertTrue(client.isRelayProxied(relayA))
            assertTrue(client.factory.canConnect(localRelay))
            assertFalse(client.factory.canConnect(relayA))

            settingsLoaded = true
            assertFalse(client.isRelayProxied(relayA))
            assertTrue(client.factory.canConnect(relayA))

            settingsStore.settings = settingsStore.settings.copy(torMode = TorMode.BUILTIN)
            assertTrue(client.isRelayProxied(relayA))
            assertFalse(client.factory.canConnect(relayA))
            assertFalse(client.isSocksProxyAlive("127.0.0.1", 0))

            settingsStore.settings = settingsStore.settings.copy(torMode = TorMode.DISABLED)
            ServerSocket(0).use { server ->
                assertTrue(client.isSocksProxyAlive("127.0.0.1", server.localPort))
            }
            val deadPort = ServerSocket(0).use { it.localPort }
            assertFalse(client.isSocksProxyAlive("127.0.0.1", deadPort))

            client.updateSubscribedRelays("src1", setOf(relayA))
            client.updateSubscribedRelays("src1", emptySet())
            client.ensureConnected()
            client.disconnectIntentionally()
            assertTrue(client.intentionalDisconnectTime > 0L)

            client.reconnect()
            client.resetRelayConnections("test")
            client.resubscribeAll()
            assertTrue(updatedCount >= 2)
            assertEquals(1, closedCount)

            settingsStore.settings.killSwitch.value = true
            client.ensureConnected()
            client.reconnect()
            client.resetRelayConnections("ignored")
            client.checkForNewRelaysAndUpdateAllFilters()
        } finally {
            createdClient?.client?.close()
            clientScope.cancel()
        }
    }
}
