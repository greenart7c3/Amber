package com.greenart7c3.nostrsigner.service

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.result.ActivityResult
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.KeystorePolicy
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.service.NotificationUtils.sendErrorNotification
import com.greenart7c3.nostrsigner.service.NotificationUtils.sendNotification
import com.greenart7c3.nostrsigner.service.NotificationUtils.sendUpdateAvailableNotification
import com.greenart7c3.nostrsigner.service.crashreports.AppPendingReports
import com.greenart7c3.nostrsigner.service.crashreports.CrashReportCache
import com.greenart7c3.nostrsigner.service.crashreports.UnexpectedCrashSaver
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestPing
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
import io.mockk.spyk
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class NotificationConnectivityAndAuxCoverageTest {
    private lateinit var context: Context
    private lateinit var nm: NotificationManager
    private lateinit var amber: Amber
    private lateinit var scope: CoroutineScope

    companion object {
        private const val STRINGS_KT = "com.greenart7c3.nostrsigner.commonsui.StringsKt"

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(
                AmberLog,
                BuildFlavorChecker,
                SavedAccounts,
                KeystorePolicy,
                TorManager,
                KillSwitchActions,
                ClearLogsWorker.Companion,
                UpdateCheckWorker.Companion,
                BackupApplicationsWorker.Companion,
            )
            mockkStatic(STRINGS_KT)
            mockkStatic(PendingIntent::class, ServiceCompat::class, ContextCompat::class)
            mockkConstructor(
                Intent::class,
                Bundle::class,
                NotificationChannel::class,
                NotificationChannelGroup::class,
                NotificationCompat.Builder::class,
                NotificationCompat.BigTextStyle::class,
                NotificationCompat.Action.Builder::class,
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(
                Intent::class,
                Bundle::class,
                NotificationChannel::class,
                NotificationChannelGroup::class,
                NotificationCompat.Builder::class,
                NotificationCompat.BigTextStyle::class,
                NotificationCompat.Action.Builder::class,
            )
            unmockkStatic(PendingIntent::class, ServiceCompat::class, ContextCompat::class)
            unmockkStatic(STRINGS_KT)
            unmockkObject(
                AmberLog,
                BuildFlavorChecker,
                SavedAccounts,
                KeystorePolicy,
                TorManager,
                KillSwitchActions,
                ClearLogsWorker.Companion,
                UpdateCheckWorker.Companion,
                BackupApplicationsWorker.Companion,
            )
        }
    }

    @Before
    fun setUp() {
        clearMocks(
            AmberLog,
            BuildFlavorChecker,
            SavedAccounts,
            KeystorePolicy,
            TorManager,
            KillSwitchActions,
            ClearLogsWorker.Companion,
            UpdateCheckWorker.Companion,
            BackupApplicationsWorker.Companion,
            answers = true,
            recordedCalls = true,
        )
        clearStaticMockk(
            Class.forName(STRINGS_KT).kotlin,
            PendingIntent::class,
            ServiceCompat::class,
            ContextCompat::class,
        )
        clearConstructorMockk(
            Intent::class,
            Bundle::class,
            NotificationChannel::class,
            NotificationChannelGroup::class,
            NotificationCompat.Builder::class,
            NotificationCompat.BigTextStyle::class,
            NotificationCompat.Action.Builder::class,
        )
        BunkerRequestUtils.clearRequests()

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.d(any(), any<String>(), any()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { getStringBlocking(any(), *anyVararg()) } returns "label"
        every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { PendingIntent.getBroadcast(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { ServiceCompat.startForeground(any(), any(), any(), any()) } returns Unit
        every { ContextCompat.registerReceiver(any(), any(), any(), any()) } returns null
        every { ClearLogsWorker.schedule(any()) } returns Unit
        every { UpdateCheckWorker.schedule(any()) } returns Unit
        every { BackupApplicationsWorker.schedule(any()) } returns Unit
        every { TorManager.init(any()) } returns Unit
        every { TorManager.restart(any(), any()) } returns Unit
        every { KillSwitchActions.toggle(any()) } returns true
        stubNotificationBuilders()

        nm = mockk(relaxed = true) {
            every { activeNotifications } returns emptyArray()
        }
        context = mockk(relaxed = true) {
            every { getSystemService(Context.NOTIFICATION_SERVICE) } returns nm
        }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
        amber = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { applicationIOScope } returns scope
            every { settings } returns AmberSettings(torMode = TorMode.DISABLED)
        }
    }

    private fun stubNotificationBuilders() {
        every { anyConstructed<Intent>().putExtra(any<String>(), any<String>()) } answers { self as Intent }
        every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().setAction(any()) } answers { self as Intent }
        every { anyConstructed<Bundle>().putString(any(), any()) } returns Unit
        every { anyConstructed<NotificationChannel>().setDescription(any()) } returns Unit
        every { anyConstructed<NotificationChannel>().setGroup(any()) } returns Unit
        every { anyConstructed<NotificationChannel>().getId() } returns "ch-id"
        every { anyConstructed<NotificationChannelGroup>().getId() } returns "grp-id"
        every { anyConstructed<NotificationCompat.BigTextStyle>().bigText(any()) } answers { self as NotificationCompat.BigTextStyle }
        val builtAction = mockk<NotificationCompat.Action>(relaxed = true)
        every { anyConstructed<NotificationCompat.Action.Builder>().setAuthenticationRequired(any()) } answers { self as NotificationCompat.Action.Builder }
        every { anyConstructed<NotificationCompat.Action.Builder>().setShowsUserInterface(any()) } answers { self as NotificationCompat.Action.Builder }
        every { anyConstructed<NotificationCompat.Action.Builder>().build() } returns builtAction
        val builtNotification = mockk<Notification>(relaxed = true)
        every { anyConstructed<NotificationCompat.Builder>().setSmallIcon(any<Int>()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentTitle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentText(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setLargeIcon(any<Bitmap>()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setGroup(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentIntent(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setPriority(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setAutoCancel(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setExtras(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setStyle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setPublicVersion(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().addAction(any<NotificationCompat.Action>()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().build() } returns builtNotification
    }

    @After
    fun tearDown() {
        BunkerRequestUtils.clearRequests()
        scope.cancel()
    }

    @Test
    fun `NotificationUtils creates channels sends bunker update error notifications and cancels bunker ones`() {
        val bunkerCh1 = NotificationUtils.getOrCreateBunkerChannel(context)
        assertSame(bunkerCh1, NotificationUtils.getOrCreateBunkerChannel(context))
        val errCh1 = NotificationUtils.getOrCreateErrorsChannel(context)
        assertSame(errCh1, NotificationUtils.getOrCreateErrorsChannel(context))
        val updCh1 = NotificationUtils.getOrCreateUpdatesChannel(context)
        assertSame(updCh1, NotificationUtils.getOrCreateUpdatesChannel(context))

        val req = AmberBunkerRequest(BunkerRequestPing("n1"), "lk", emptyList(), "npub1", "", false, "App", null, null, EncryptionType.NIP44, false)
        with(NotificationUtils) {
            nm.sendNotification("body", "title", BUNKER_CHANNEL_ID, context, req, allowQuickApprove = true, publicMessageBody = "pub")
            nm.sendUpdateAvailableNotification("7.3.0", context)
            val drawable = mockk<BitmapDrawable>(relaxed = true) { every { bitmap } returns mockk(relaxed = true) }
            nm.sendErrorNotification("err-1", "err body", "err title", drawable, "ErrorID", context)
        }
        verify(atLeast = 3) { nm.notify(any(), any()) }

        val activeErr = mockk<StatusBarNotification>(relaxed = true) { every { id } returns "err-1".hashCode() }
        every { nm.activeNotifications } returns arrayOf(activeErr)
        with(NotificationUtils) {
            nm.sendErrorNotification("err-1", "dup", "dup", null, "ErrorID", context)
        }
        verify(exactly = 3) { nm.notify(any(), any()) }

        val bunkerNotif = mockk<Notification>(relaxed = true) { every { channelId } returns NotificationUtils.BUNKER_CHANNEL_ID }
        val otherNotif = mockk<Notification>(relaxed = true) { every { channelId } returns "OtherID" }
        val sbn1 = mockk<StatusBarNotification>(relaxed = true) {
            every { notification } returns bunkerNotif
            every { tag } returns "t1"
            every { id } returns 42
        }
        val sbn2 = mockk<StatusBarNotification>(relaxed = true) {
            every { notification } returns otherNotif
            every { id } returns 99
        }
        every { nm.activeNotifications } returns arrayOf(sbn1, sbn2)
        NotificationUtils.cancelBunkerNotifications(nm)
        verify(exactly = 1) { nm.cancel("t1", 42) }
        verify(exactly = 0) { nm.cancel(any(), 99) }
    }

    private fun buildConnectivityService(cm: ConnectivityManager, nostrClient: NostrClient): ConnectivityService {
        every { amber.relayClient.client } returns nostrClient
        every { amber.relayClient.stats.createForegroundNotification() } returns mockk(relaxed = true)
        every { amber.networkState } returns NetworkState()
        val daos = relaxedApplicationDaos()
        val pendingApp = ApplicationWithPermissions(
            ApplicationEntity("k1", "App", emptyList(), "", "", "", "pub", false, "sec1", true, 0, true, 0L, 0L),
            mutableListOf(),
        )
        coEvery { daos.applicationListDao.getAllNotConnected() } returns listOf(pendingApp)
        every { amber.accountDatabases.daos("npub1a") } returns daos
        every { SavedAccounts.all(any()) } returns listOf(AccountInfo("npub1a", false))
        every { amber.runMigrations(any()) } answers { firstArg<() -> Unit>()() }
        return spyk(ConnectivityService()) {
            every { applicationContext } returns amber
            every { getSystemService(ConnectivityManager::class.java) } returns cm
            every { unregisterReceiver(any()) } returns Unit
            every { stopSelf(any()) } returns Unit
        }
    }

    @Test
    fun `ConnectivityService lifecycle callbacks network transitions and unlock receiver`() {
        val cm = mockk<ConnectivityManager>(relaxed = true)
        val nostrClient = mockk<NostrClient>(relaxed = true) {
            every { isActive() } returns false
            every { registrySizes() } returns mockk(relaxed = true) {
                every { liveRequests } returns 1
                every { liveCounts } returns 0
            }
        }
        val service = buildConnectivityService(cm, nostrClient)
        assertNull(service.onBind(mockk(relaxed = true)))

        runCatching { service.onCreate() }
        assertEquals(android.app.Service.START_STICKY, service.onStartCommand(null, 0, 1))
        assertTrue(ConnectivityService.isRunning)

        val net = mockk<Network>(relaxed = true) { every { networkHandle } returns 77L }
        val caps = mockk<NetworkCapabilities>(relaxed = true) {
            every { hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns true
            every { hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) } returns true
        }
        val onNetworkState = ConnectivityService::class.java.getDeclaredMethod(
            "onNetworkState",
            Network::class.java,
            NetworkCapabilities::class.java,
        ).apply { isAccessible = true }
        onNetworkState.invoke(service, net, caps)
        onNetworkState.invoke(service, net, caps)
        verify(atLeast = 1) { nostrClient.connect() }

        every { amber.settings } returns AmberSettings(torMode = TorMode.BUILTIN)
        every { TorManager.status } returns kotlinx.coroutines.flow.MutableStateFlow<TorStatus>(TorStatus.Stopped)
        every { TorManager.isRunning } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        val net2 = mockk<Network>(relaxed = true) { every { networkHandle } returns 88L }
        onNetworkState.invoke(service, net2, caps)
        verify(atLeast = 1) { TorManager.restart(service, scope) }
        every { amber.settings } returns AmberSettings(torMode = TorMode.DISABLED)

        val unlockField = ConnectivityService::class.java.getDeclaredField("unlockReceiver").apply { isAccessible = true }
        val unlockReceiver = unlockField.get(service) as BroadcastReceiver
        unlockReceiver.onReceive(amber, mockk(relaxed = true) { every { action } returns Intent.ACTION_BOOT_COMPLETED })
        every { KeystorePolicy.requireUnlockedDevice(any()) } returns false
        unlockReceiver.onReceive(amber, mockk(relaxed = true) { every { action } returns Intent.ACTION_USER_PRESENT })
        coVerify(atLeast = 1) { amber.relayClient.checkForNewRelaysAndUpdateAllFilters(any()) }

        every { ServiceCompat.startForeground(any(), any(), any(), any()) } throws IllegalStateException("bg")
        assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(null, 0, 2))

        every { cm.unregisterNetworkCallback(any<ConnectivityManager.NetworkCallback>()) } throws IllegalArgumentException("unreg")
        runCatching { service.onDestroy() }
        assertFalse(ConnectivityService.isRunning)
    }

    @Test
    fun `Biometrics and broadcast receivers cover core branches`() {
        val plainCtx = mockk<Context>(relaxed = true)
        val launcher = mockk<ManagedActivityResultLauncher<Intent, ActivityResult>>(relaxed = true)
        assertTrue(runCatching { Biometrics.authenticate("Unlock", plainCtx, launcher, {}, { _, _ -> }) }.isFailure)

        val km = mockk<KeyguardManager>(relaxed = true) {
            every { isDeviceSecure } returns false
            @Suppress("DEPRECATION")
            every { createConfirmDeviceCredentialIntent(any(), any()) } returns mockk(relaxed = true)
        }
        val act = mockk<FragmentActivity>(relaxed = true) {
            every { getSystemService(Context.KEYGUARD_SERVICE) } returns km
            every { getString(any()) } returns "Amber"
        }
        val wrapped = mockk<ContextWrapper>(relaxed = true) {
            every { baseContext } returns act
        }
        var approved = false
        Biometrics.authenticate("Unlock", wrapped, launcher, { approved = true }, { _, _ -> })
        assertTrue(approved)

        every { km.isDeviceSecure } returns true
        Biometrics.authenticate("Unlock", wrapped, launcher, {}, { _, _ -> })
        verify(atLeast = 1) { launcher.launch(any()) }

        KillSwitchReceiver().onReceive(amber, mockk(relaxed = true))
        verify(exactly = 1) { KillSwitchActions.toggle(amber) }
        ReconnectReceiver().onReceive(amber, mockk(relaxed = true))
        coVerify(atLeast = 1) { amber.relayClient.resetRelayConnections("manual reconnect") }
        every { amber.settings } returns AmberSettings(torMode = TorMode.BUILTIN)
        TorRestartReceiver().onReceive(amber, mockk(relaxed = true))
        verify(exactly = 1) { TorManager.restart(amber, scope) }
    }

    @Test
    fun `crashreports and ProfileFetch helpers cover core branches`() {
        val pending = AppPendingReports()
        pending.pendingCrashReport = "trace"
        assertEquals("trace", pending.pendingCrashReport)
        pending.clearPendingCrashReport()
        assertNull(pending.pendingCrashReport)

        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        try {
            val prevCalled = mutableListOf<Throwable>()
            Thread.setDefaultUncaughtExceptionHandler { _, e -> prevCalled.add(e) }
            val cache = mockk<CrashReportCache>(relaxed = true)
            UnexpectedCrashSaver.install(cache)
            val err = IllegalStateException("crash")
            Thread.getDefaultUncaughtExceptionHandler()?.uncaughtException(Thread.currentThread(), err)
            verify(exactly = 1) { cache.saveReport(err) }
            assertEquals(listOf(err), prevCalled)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prevHandler)
        }

        val relay = NormalizedRelayUrl("wss://r.example.com/")
        val queue = ProfileFetchQueue()
        queue.add(listOf("pub1"), isRefresh = true)
        queue.addOwnRelays("pub1", setOf(relay))
        assertTrue(queue.hasRefresh())
        val job = CompletableDeferred<Unit>()
        queue.scheduleOnce { job }
        queue.scheduleOnce { CompletableDeferred<Unit>() }
        val drained = queue.drain()
        assertEquals(listOf("pub1"), drained.authors)
        assertEquals(setOf(relay), drained.ownRelays["pub1"])
        assertFalse(queue.hasRefresh())
        queue.add(listOf("pub2"), false)
        queue.scheduleOnce { CompletableDeferred<Unit>() }
        queue.clear()
        assertTrue(queue.drain().authors.isEmpty())

        val batch = ProfileFetchBatch("sub1", mapOf(relay to listOf("pub1")), listOf(0, 10002), isRefresh = false)
        assertEquals(setOf("pub1"), batch.authors)
        assertEquals(setOf(relay), batch.relaysAskedAbout("pub1"))
        val validEv = Event("e1", "pub1", TimeUtils.now(), 0, emptyArray(), "{}", "")
        val wrongKindEv = Event("e2", "pub1", TimeUtils.now(), 1, emptyArray(), "{}", "")
        val futureEv = Event("e3", "pub1", TimeUtils.now() + 9999, 0, emptyArray(), "{}", "")
        assertTrue(batch.accepts(relay, validEv))
        assertFalse(batch.accepts(relay, wrongKindEv))
        assertFalse(batch.accepts(relay, futureEv))
        batch.recordAnswer(relay, validEv)
        assertNotNull(batch.report("pub1"))
        assertTrue(batch.relayDone(relay))
        assertTrue(batch.finish())
        assertFalse(batch.finish())
    }
}
