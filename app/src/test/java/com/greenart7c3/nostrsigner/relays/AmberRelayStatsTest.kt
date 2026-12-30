package com.greenart7c3.nostrsigner.relays

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.AppIconManager
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.AppIconColor
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.models.AppIconStyle
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.service.KillSwitchActions
import com.greenart7c3.nostrsigner.service.NotificationUtils
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.stats.RelayStat
import com.vitorpamplona.quartz.nip01Core.relay.client.stats.RelayStats
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class AmberRelayStatsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val appContext = mockk<Context>(relaxed = true)
    private val notificationManager = mockk<NotificationManagerCompat>(relaxed = true)
    private val clientAvailable = MutableStateFlow<Set<NormalizedRelayUrl>>(emptySet())
    private val clientConnected = MutableStateFlow<Set<NormalizedRelayUrl>>(emptySet())
    private val subscribedRelays = MutableStateFlow<Set<NormalizedRelayUrl>>(emptySet())
    private val settingsStore = object : SettingsStore {
        override var settings = AmberSettings()
        override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
    }
    private lateinit var client: NostrClient
    private lateinit var relayStats: RelayStats
    private lateinit var stats: AmberRelayStats

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, AppIconManager)
            mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            mockkStatic(NotificationManagerCompat::class, ContextCompat::class, PendingIntent::class)
            mockkConstructor(Bundle::class, Intent::class, NotificationCompat.BigTextStyle::class, NotificationCompat.Builder::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(Bundle::class, Intent::class, NotificationCompat.BigTextStyle::class, NotificationCompat.Builder::class)
            unmockkStatic(NotificationManagerCompat::class, ContextCompat::class, PendingIntent::class)
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            unmockkObject(AmberLog, AppIconManager)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, AppIconManager, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName("com.greenart7c3.nostrsigner.commonsui.StringsKt").kotlin,
            NotificationManagerCompat::class,
            ContextCompat::class,
            PendingIntent::class,
        )
        clearConstructorMockk(Bundle::class, Intent::class, NotificationCompat.BigTextStyle::class, NotificationCompat.Builder::class)

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { AppIconManager.notificationSelection(any()) } returns AppIconSelection.DEFAULT
        every { getStringBlocking(any(), *anyVararg()) } returns "Sent"
        every { NotificationManagerCompat.from(any()) } returns notificationManager
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_DENIED
        every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { PendingIntent.getBroadcast(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { anyConstructed<Bundle>().putBoolean(any(), any()) } returns Unit
        every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
        every { anyConstructed<NotificationCompat.BigTextStyle>().bigText(any()) } answers { self as NotificationCompat.BigTextStyle }
        every { anyConstructed<NotificationCompat.BigTextStyle>().setBigContentTitle(any()) } answers { self as NotificationCompat.BigTextStyle }
        every { anyConstructed<NotificationCompat.BigTextStyle>().setSummaryText(any()) } answers { self as NotificationCompat.BigTextStyle }
        val builtNotification = mockk<Notification>(relaxed = true)
        every { anyConstructed<NotificationCompat.Builder>().setGroup(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setGroupSummary(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setGroupAlertBehavior(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setSilent(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setOngoing(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentTitle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentText(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setStyle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setPriority(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setOnlyAlertOnce(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setSmallIcon(any<Int>()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setColor(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().addExtras(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentIntent(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().addAction(any<Int>(), any(), any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setCategory(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().build() } returns builtNotification

        client = mockk(relaxed = true)
        every { client.availableRelaysFlow() } returns clientAvailable
        every { client.connectedRelaysFlow() } returns clientConnected
        relayStats = mockk(relaxed = true)
        every { relayStats.get(any()) } returns RelayStat()

        stats = AmberRelayStats(
            client = client,
            appContext = appContext,
            settingsStore = settingsStore,
            relayStats = relayStats,
            scope = scope,
            availableRelays = subscribedRelays,
        ).apply {
            group = mockk<NotificationChannelGroupCompat> { every { id } returns "ServiceGroup" }
            channel = mockk<NotificationChannelCompat> { every { id } returns "ServiceChannel" }
            statusGroup = mockk<NotificationChannelGroupCompat> { every { id } returns "StatusGroup" }
            statusChannel = mockk<NotificationChannelCompat> { every { id } returns "StatusChannel" }
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `notificationSignature changes when counts killSwitch message icon or color changes`() {
        val base = notificationSignature(2, 2, false, "Sent: 0")
        assertNotEquals(base, notificationSignature(1, 1, false, "Sent: 0"))
        assertNotEquals(base, notificationSignature(2, 2, true, "Sent: 0"))
        assertNotEquals(base, notificationSignature(2, 2, false, "Sent: 1"))
        assertNotEquals(
            base,
            notificationSignature(2, 2, false, "Sent: 0", notificationIconRes = R.drawable.ic_notification_key),
        )
        assertNotEquals(
            base,
            notificationSignature(
                2,
                2,
                false,
                "Sent: 0",
                notificationColor = AppIconSelection(AppIconStyle.DEFAULT, AppIconColor.PURPLE).notificationColor,
            ),
        )
    }

    @Test
    fun `createForegroundNotification summary and status notifications share ServiceGroup and apply API 37 adaptive icon`() {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED
        val customIcon = AppIconSelection(AppIconStyle.KEY, AppIconColor.PURPLE)
        every { AppIconManager.notificationSelection(appContext) } returns customIcon
        val r1 = NormalizedRelayUrl("wss://relay1.example.com")
        val api37Stats = AmberRelayStats(
            client = client,
            appContext = appContext,
            settingsStore = settingsStore,
            relayStats = relayStats,
            scope = scope,
            availableRelays = subscribedRelays,
            isServiceRunning = { true },
            sdkInt = { Build.VERSION_CODES.CINNAMON_BUN },
        ).apply {
            group = mockk<NotificationChannelGroupCompat> { every { id } returns "ServiceGroup" }
            channel = mockk<NotificationChannelCompat> { every { id } returns "ServiceChannel" }
            statusGroup = mockk<NotificationChannelGroupCompat> { every { id } returns "StatusGroup" }
            statusChannel = mockk<NotificationChannelCompat> { every { id } returns "StatusChannel" }
        }

        api37Stats.createForegroundNotification()
        api37Stats.updateServiceGroupSummary(true)
        assertNotNull(api37Stats.createNotification(setOf(r1), setOf(r1)))

        verify(exactly = 1) { notificationManager.notify(AmberRelayStats.SERVICE_SUMMARY_NOTIFICATION_ID, any()) }
        verify(exactly = 3) { anyConstructed<NotificationCompat.Builder>().setSmallIcon(R.mipmap.ic_launcher_key_purple) }
        verify(exactly = 3) { anyConstructed<NotificationCompat.Builder>().setColor(customIcon.notificationColor) }
        verify(exactly = 3) { anyConstructed<NotificationCompat.Builder>().setGroup(NotificationUtils.SERVICE_NOTIFICATION_GROUP_KEY) }
        verify(exactly = 1) { anyConstructed<NotificationCompat.Builder>().setGroupSummary(true) }
        verify(exactly = 1) { anyConstructed<NotificationCompat.Builder>().setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY) }
        verify(exactly = 1) { anyConstructed<NotificationCompat.Builder>().setSilent(true) }
        verify(exactly = 3) { anyConstructed<Bundle>().putBoolean(NotificationUtils.EXTRA_PREFER_SMALL_ICON, true) }
        verify(exactly = 3) { anyConstructed<NotificationCompat.Builder>().addExtras(any()) }
        verify(atLeast = 3) { anyConstructed<NotificationCompat.Builder>().setOnlyAlertOnce(true) }
        verify(exactly = 3) { anyConstructed<NotificationCompat.Builder>().addAction(R.drawable.ic_notification_key, any(), any()) }

        api37Stats.updateServiceGroupSummary(false)
        verify(exactly = 1) { notificationManager.cancel(AmberRelayStats.SERVICE_SUMMARY_NOTIFICATION_ID) }
    }

    @Test
    fun `createNotification on API 37 invalidates signature between styles sharing same monochrome icon and color`() {
        val r1 = NormalizedRelayUrl("wss://relay1.example.com")
        val api37Stats = AmberRelayStats(
            client = client,
            appContext = appContext,
            settingsStore = settingsStore,
            relayStats = relayStats,
            scope = scope,
            availableRelays = subscribedRelays,
            sdkInt = { Build.VERSION_CODES.CINNAMON_BUN },
        ).apply {
            statusGroup = mockk<NotificationChannelGroupCompat> { every { id } returns "StatusGroup" }
            statusChannel = mockk<NotificationChannelCompat> { every { id } returns "StatusChannel" }
        }

        every { AppIconManager.notificationSelection(appContext) } returns AppIconSelection(AppIconStyle.DEFAULT, AppIconColor.AMBER)
        assertNotNull(api37Stats.createNotification(setOf(r1), setOf(r1)))
        assertNull(api37Stats.createNotification(setOf(r1), setOf(r1)))

        every { AppIconManager.notificationSelection(appContext) } returns AppIconSelection(AppIconStyle.DARK, AppIconColor.AMBER)
        assertNotNull(api37Stats.createNotification(setOf(r1), setOf(r1)))
    }

    @Test
    fun `refreshNotificationsForIconChange reposts foreground summary and status notifications with updated icon`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED
        val relay = NormalizedRelayUrl("wss://relay.example.com")
        subscribedRelays.value = setOf(relay)
        clientConnected.value = setOf(relay)

        val liveStats = AmberRelayStats(
            client = client,
            appContext = appContext,
            settingsStore = settingsStore,
            relayStats = relayStats,
            scope = scope,
            availableRelays = subscribedRelays,
            isServiceRunning = { true },
            sdkInt = { Build.VERSION_CODES.CINNAMON_BUN },
        ).apply {
            group = mockk<NotificationChannelGroupCompat> { every { id } returns "ServiceGroup" }
            channel = mockk<NotificationChannelCompat> { every { id } returns "ServiceChannel" }
            statusGroup = mockk<NotificationChannelGroupCompat> { every { id } returns "StatusGroup" }
            statusChannel = mockk<NotificationChannelCompat> { every { id } returns "StatusChannel" }
        }

        liveStats.relayStatus.first()
        verify(exactly = 1) { notificationManager.notify(AmberRelayStats.STATUS_NOTIFICATION_ID, any()) }
        verify(exactly = 1) { notificationManager.notify(AmberRelayStats.SERVICE_SUMMARY_NOTIFICATION_ID, any()) }

        val updatedIcon = AppIconSelection(AppIconStyle.CLASSIC, AppIconColor.GREEN)
        every { AppIconManager.notificationSelection(appContext) } returns updatedIcon

        liveStats.refreshNotificationsForIconChange()

        verify(exactly = 1) { notificationManager.notify(AmberRelayStats.FOREGROUND_NOTIFICATION_ID, any()) }
        verify(exactly = 2) { notificationManager.notify(AmberRelayStats.SERVICE_SUMMARY_NOTIFICATION_ID, any()) }
        verify(exactly = 2) { notificationManager.notify(AmberRelayStats.STATUS_NOTIFICATION_ID, any()) }
        verify(exactly = 3) { anyConstructed<NotificationCompat.Builder>().setSmallIcon(R.mipmap.ic_launcher_classic_green) }
        verify(exactly = 3) { anyConstructed<NotificationCompat.Builder>().setColor(updatedIcon.notificationColor) }

        var repeatedPaceCalls = 0
        liveStats.refreshNotificationsForIconChange(pace = { repeatedPaceCalls++ })
        assertEquals(0, repeatedPaceCalls)
        verify(exactly = 1) { notificationManager.notify(AmberRelayStats.FOREGROUND_NOTIFICATION_ID, any()) }
        verify(exactly = 2) { notificationManager.notify(AmberRelayStats.SERVICE_SUMMARY_NOTIFICATION_ID, any()) }
        verify(exactly = 2) { notificationManager.notify(AmberRelayStats.STATUS_NOTIFICATION_ID, any()) }

        liveStats.clearNotification()
        verify(atLeast = 1) { notificationManager.cancel(AmberRelayStats.STATUS_NOTIFICATION_ID) }
        verify(exactly = 1) { notificationManager.cancel(AmberRelayStats.SERVICE_SUMMARY_NOTIFICATION_ID) }
    }

    @Test
    fun `refreshNotificationsForIconChange skips foreground when service stopped or channels uninitialized and respects permission`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        var running = true
        val uninitializedStats = AmberRelayStats(
            client = client,
            appContext = appContext,
            settingsStore = settingsStore,
            relayStats = relayStats,
            scope = scope,
            availableRelays = subscribedRelays,
            isServiceRunning = { running },
        )

        uninitializedStats.refreshNotificationsForIconChange()
        verify(exactly = 0) { notificationManager.notify(any(), any()) }

        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED
        uninitializedStats.refreshNotificationsForIconChange()
        verify(exactly = 0) { notificationManager.notify(AmberRelayStats.FOREGROUND_NOTIFICATION_ID, any()) }
        verify(exactly = 0) { notificationManager.notify(AmberRelayStats.STATUS_NOTIFICATION_ID, any()) }

        running = false
        val stoppedStats = AmberRelayStats(
            client = client,
            appContext = appContext,
            settingsStore = settingsStore,
            relayStats = relayStats,
            scope = scope,
            availableRelays = subscribedRelays,
            isServiceRunning = { running },
        ).apply {
            group = mockk<NotificationChannelGroupCompat> { every { id } returns "ServiceGroup" }
            channel = mockk<NotificationChannelCompat> { every { id } returns "ServiceChannel" }
            statusGroup = mockk<NotificationChannelGroupCompat> { every { id } returns "StatusGroup" }
            statusChannel = mockk<NotificationChannelCompat> { every { id } returns "StatusChannel" }
        }

        stoppedStats.refreshNotificationsForIconChange()
        verify(exactly = 0) { notificationManager.notify(AmberRelayStats.FOREGROUND_NOTIFICATION_ID, any()) }
        verify(exactly = 0) { notificationManager.notify(AmberRelayStats.STATUS_NOTIFICATION_ID, any()) }
    }

    @Test
    fun `refreshNotificationsForIconChange catches NotificationManager failures on foreground and status updates`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED
        val relay = NormalizedRelayUrl("wss://relay.example.com")
        subscribedRelays.value = setOf(relay)
        clientConnected.value = setOf(relay)

        val liveStats = AmberRelayStats(
            client = client,
            appContext = appContext,
            settingsStore = settingsStore,
            relayStats = relayStats,
            scope = scope,
            availableRelays = subscribedRelays,
            isServiceRunning = { true },
        ).apply {
            group = mockk<NotificationChannelGroupCompat> { every { id } returns "ServiceGroup" }
            channel = mockk<NotificationChannelCompat> { every { id } returns "ServiceChannel" }
            statusGroup = mockk<NotificationChannelGroupCompat> { every { id } returns "StatusGroup" }
            statusChannel = mockk<NotificationChannelCompat> { every { id } returns "StatusChannel" }
        }

        liveStats.relayStatus.first()
        every { AppIconManager.notificationSelection(appContext) } returns AppIconSelection(AppIconStyle.KEY, AppIconColor.RED)
        every { notificationManager.notify(AmberRelayStats.FOREGROUND_NOTIFICATION_ID, any()) } throws SecurityException("oem foreground failure")
        every { notificationManager.notify(AmberRelayStats.SERVICE_SUMMARY_NOTIFICATION_ID, any()) } throws IllegalStateException("oem summary failure")
        every { notificationManager.notify(AmberRelayStats.STATUS_NOTIFICATION_ID, any()) } throws RuntimeException("oem status failure")

        liveStats.refreshNotificationsForIconChange()

        verify(exactly = 1) { AmberLog.e(any(), "Failed to update foreground notification icon", any()) }
        verify(exactly = 1) { AmberLog.e(any(), "Failed to update service summary notification", any()) }
        verify(exactly = 1) { AmberLog.e(any(), "Failed to update status notification icon", any()) }
    }

    @Test
    fun `createNotification updates when counts or killSwitch change despite unchanged body`() {
        val r1 = NormalizedRelayUrl("wss://relay1.example.com")
        val r2 = NormalizedRelayUrl("wss://relay2.example.com")

        assertNotNull(stats.createNotification(setOf(r1, r2), setOf(r1, r2)))
        assertNull(stats.createNotification(setOf(r1, r2), setOf(r1, r2)))
        assertNotNull(stats.createNotification(setOf(r1), setOf(r1)))

        settingsStore.settings.killSwitch.value = true
        assertNotNull(stats.createNotification(setOf(r1), setOf(r1)))
        assertNull(stats.createNotification(setOf(r1), setOf(r1)))

        settingsStore.settings.killSwitch.value = false
        assertNull(stats.createNotification(emptySet(), emptySet()))
        verify { notificationManager.cancel(2) }
        assertNotNull(stats.createNotification(setOf(r1), setOf(r1)))
    }

    @Test
    fun `relayStatus excludes unsubscribed relays still lingering in client availableRelaysFlow`() = runBlocking {
        val kept = NormalizedRelayUrl("wss://kept.example.com")
        val orphaned = NormalizedRelayUrl("wss://orphaned.example.com")

        clientAvailable.value = setOf(kept, orphaned)
        clientConnected.value = setOf(kept, orphaned)
        subscribedRelays.value = setOf(kept)

        val (available, connected) = stats.relayStatus.first()
        assertEquals(setOf(kept), available)
        assertEquals(setOf(kept), connected)
    }

    @Test
    fun `relayStatus reacts to killSwitch toggle after settingsStore settings is replaced`() = runBlocking {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        KillSwitchActions.install(
            settingsStore = settingsStore,
            relayClientProvider = { mockk(relaxed = true) },
            appScope = scope,
            saveSettings = { _, _ -> },
            requestTileRefresh = {},
        )
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED
        val relay = NormalizedRelayUrl("wss://relay.example.com")
        subscribedRelays.value = setOf(relay)
        clientConnected.value = emptySet()

        val liveStats = AmberRelayStats(
            client = client,
            appContext = appContext,
            settingsStore = settingsStore,
            relayStats = relayStats,
            scope = scope,
            availableRelays = subscribedRelays,
        ).apply {
            statusGroup = mockk<NotificationChannelGroupCompat> { every { id } returns "StatusGroup" }
            statusChannel = mockk<NotificationChannelCompat> { every { id } returns "StatusChannel" }
        }

        val emissions = mutableListOf<Pair<Set<NormalizedRelayUrl>, Set<NormalizedRelayUrl>>>()
        val collector = launch {
            liveStats.relayStatus.take(2).toList(emissions)
        }
        withTimeout(5_000) {
            while (emissions.isEmpty()) kotlinx.coroutines.delay(50)
            settingsStore.settings = AmberSettings(killSwitch = MutableStateFlow(false))
            KillSwitchActions.toggle(appContext)
            collector.join()
        }

        assertEquals(2, emissions.size)
        verify(atLeast = 2) { notificationManager.notify(2, any()) }
    }

    @Test
    fun `createNotification removes status notification under killSwitch when service is not running`() {
        var serviceRunning = true
        val gatedStats = AmberRelayStats(
            client = client,
            appContext = appContext,
            settingsStore = settingsStore,
            relayStats = relayStats,
            scope = scope,
            availableRelays = subscribedRelays,
            shouldShowKillSwitchNotification = { serviceRunning },
        ).apply {
            statusGroup = mockk<NotificationChannelGroupCompat> { every { id } returns "StatusGroup" }
            statusChannel = mockk<NotificationChannelCompat> { every { id } returns "StatusChannel" }
        }
        settingsStore.settings.killSwitch.value = true

        assertNotNull(gatedStats.createNotification(emptySet(), emptySet()))

        serviceRunning = false
        assertNull(gatedStats.createNotification(emptySet(), emptySet()))
        verify { notificationManager.cancel(2) }

        gatedStats.clearNotification()
        verify(atLeast = 2) { notificationManager.cancel(2) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `counterTick during unsubscribe and disconnect never reposts cleared status notification`() = runTest {
        assumeFalse(BuildFlavorChecker.isOfflineFlavor())
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED
        every { getStringBlocking(any(), *anyVararg()) } answers {
            val formatArgs = secondArg<Array<out Any>>()
            "Sent:${formatArgs.joinToString(",")}"
        }
        val r1 = NormalizedRelayUrl("wss://relay1.example.com")
        val r2 = NormalizedRelayUrl("wss://relay2.example.com")
        val r3 = NormalizedRelayUrl("wss://relay3.example.com")
        val r4 = NormalizedRelayUrl("wss://relay4.example.com")
        subscribedRelays.value = setOf(r1, r2, r3, r4)
        clientConnected.value = setOf(r1, r2, r3)

        val liveStats = AmberRelayStats(
            client = client,
            appContext = appContext,
            settingsStore = settingsStore,
            relayStats = relayStats,
            scope = backgroundScope,
            availableRelays = subscribedRelays,
            killSwitchFlow = settingsStore.settings.killSwitch,
        ).apply {
            statusGroup = mockk<NotificationChannelGroupCompat> { every { id } returns "StatusGroup" }
            statusChannel = mockk<NotificationChannelCompat> { every { id } returns "StatusChannel" }
        }

        val collectorJob = liveStats.startStatusNotifications()
        advanceTimeBy(350)
        runCurrent()
        verify(exactly = 1) { notificationManager.notify(2, any()) }

        liveStats.addSent(r1)
        advanceTimeBy(350)
        runCurrent()
        verify(exactly = 2) { notificationManager.notify(2, any()) }

        liveStats.clearNotification()
        advanceTimeBy(4)
        liveStats.addSent(r1)
        liveStats.addSent(r2)
        liveStats.addSent(r3)
        advanceTimeBy(1)
        subscribedRelays.value = emptySet()
        advanceTimeBy(10)
        clientConnected.value = emptySet()

        advanceTimeBy(1_000)
        runCurrent()
        liveStats.updateNotification()

        verify(exactly = 2) { notificationManager.notify(2, any()) }
        verify(atLeast = 2) { notificationManager.cancel(2) }
        collectorJob.cancel()
    }
}
