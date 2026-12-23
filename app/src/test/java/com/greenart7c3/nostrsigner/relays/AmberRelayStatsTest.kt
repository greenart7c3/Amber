package com.greenart7c3.nostrsigner.relays

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.service.KillSwitchActions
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
            mockkObject(AmberLog)
            mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            mockkStatic(NotificationManagerCompat::class, ContextCompat::class, PendingIntent::class)
            mockkConstructor(Intent::class, NotificationCompat.BigTextStyle::class, NotificationCompat.Builder::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(Intent::class, NotificationCompat.BigTextStyle::class, NotificationCompat.Builder::class)
            unmockkStatic(NotificationManagerCompat::class, ContextCompat::class, PendingIntent::class)
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            unmockkObject(AmberLog)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName("com.greenart7c3.nostrsigner.commonsui.StringsKt").kotlin,
            NotificationManagerCompat::class,
            ContextCompat::class,
            PendingIntent::class,
        )
        clearConstructorMockk(Intent::class, NotificationCompat.BigTextStyle::class, NotificationCompat.Builder::class)

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { getStringBlocking(any(), *anyVararg()) } returns "Sent"
        every { NotificationManagerCompat.from(any()) } returns notificationManager
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_DENIED
        every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { PendingIntent.getBroadcast(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
        every { anyConstructed<NotificationCompat.BigTextStyle>().bigText(any()) } answers { self as NotificationCompat.BigTextStyle }
        every { anyConstructed<NotificationCompat.BigTextStyle>().setBigContentTitle(any()) } answers { self as NotificationCompat.BigTextStyle }
        every { anyConstructed<NotificationCompat.BigTextStyle>().setSummaryText(any()) } answers { self as NotificationCompat.BigTextStyle }
        val builtNotification = mockk<Notification>(relaxed = true)
        every { anyConstructed<NotificationCompat.Builder>().setGroup(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentTitle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentText(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setStyle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setPriority(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setOnlyAlertOnce(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setSmallIcon(any<Int>()) } answers { self as NotificationCompat.Builder }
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
            statusGroup = mockk<NotificationChannelGroupCompat> { every { id } returns "StatusGroup" }
            statusChannel = mockk<NotificationChannelCompat> { every { id } returns "StatusChannel" }
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `notificationSignature changes when counts killSwitch or message changes`() {
        val base = notificationSignature(2, 2, false, "Sent: 0")
        assertNotEquals(base, notificationSignature(1, 1, false, "Sent: 0"))
        assertNotEquals(base, notificationSignature(2, 2, true, "Sent: 0"))
        assertNotEquals(base, notificationSignature(2, 2, false, "Sent: 1"))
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
}
