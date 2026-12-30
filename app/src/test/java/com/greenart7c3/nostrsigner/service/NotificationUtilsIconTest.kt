package com.greenart7c3.nostrsigner.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.AppIconManager
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AppIconColor
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.models.AppIconStyle
import com.greenart7c3.nostrsigner.relays.AmberRelayStats
import com.greenart7c3.nostrsigner.service.NotificationUtils.applyAppIcon
import com.greenart7c3.nostrsigner.service.NotificationUtils.sendErrorNotification
import com.greenart7c3.nostrsigner.service.NotificationUtils.sendNotification
import com.greenart7c3.nostrsigner.service.NotificationUtils.sendUpdateAvailableNotification
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class NotificationUtilsIconTest {
    private val context = mockk<Context>(relaxed = true)
    private val notificationManager = mockk<NotificationManager>(relaxed = true)
    private val smallIcons = mutableListOf<Int>()
    private val colors = mutableListOf<Int>()

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, AppIconManager, BunkerRequestUtils)
            mockkStatic(ContextCompat::class, PendingIntent::class)
            mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            mockkConstructor(
                NotificationChannel::class,
                NotificationCompat.Builder::class,
                NotificationCompat.BigTextStyle::class,
                NotificationCompat.Action.Builder::class,
                Bundle::class,
                Intent::class,
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(
                NotificationChannel::class,
                NotificationCompat.Builder::class,
                NotificationCompat.BigTextStyle::class,
                NotificationCompat.Action.Builder::class,
                Bundle::class,
                Intent::class,
            )
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            unmockkStatic(ContextCompat::class, PendingIntent::class)
            unmockkObject(AmberLog, AppIconManager, BunkerRequestUtils)
        }
    }

    @Before
    fun setUp() {
        smallIcons.clear()
        colors.clear()
        clearMocks(AmberLog, AppIconManager, BunkerRequestUtils, answers = true, recordedCalls = true)
        clearStaticMockk(
            ContextCompat::class,
            PendingIntent::class,
            Class.forName("com.greenart7c3.nostrsigner.commonsui.StringsKt").kotlin,
        )
        clearConstructorMockk(
            NotificationChannel::class,
            NotificationCompat.Builder::class,
            NotificationCompat.BigTextStyle::class,
            NotificationCompat.Action.Builder::class,
            Bundle::class,
            Intent::class,
        )

        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_GRANTED
        every { context.getSystemService(Context.NOTIFICATION_SERVICE) } returns notificationManager
        every { context.getSystemService(NotificationManager::class.java) } returns notificationManager
        every { notificationManager.activeNotifications } returns emptyArray()
        every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { PendingIntent.getBroadcast(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { getStringBlocking(any(), *anyVararg()) } returns "Label"
        every { anyConstructed<NotificationChannel>().id } returns "UpdatesID"
        every { anyConstructed<NotificationChannel>().description = any() } returns Unit
        every { anyConstructed<Bundle>().putBoolean(any(), any()) } returns Unit
        every { anyConstructed<Bundle>().putString(any(), any()) } returns Unit
        every { anyConstructed<Intent>().setAction(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().putExtra(any<String>(), any<String>()) } answers { self as Intent }
        every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
        every { anyConstructed<NotificationCompat.BigTextStyle>().bigText(any()) } answers { self as NotificationCompat.BigTextStyle }
        every { anyConstructed<NotificationCompat.Action.Builder>().setAuthenticationRequired(any()) } answers { self as NotificationCompat.Action.Builder }
        every { anyConstructed<NotificationCompat.Action.Builder>().setShowsUserInterface(any()) } answers { self as NotificationCompat.Action.Builder }
        every { anyConstructed<NotificationCompat.Action.Builder>().build() } returns mockk(relaxed = true)
        every { anyConstructed<NotificationCompat.Builder>().setSmallIcon(capture(smallIcons)) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setColor(capture(colors)) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentTitle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentText(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setLargeIcon(null as Bitmap?) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setGroup(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setGroupSummary(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setGroupAlertBehavior(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setOnlyAlertOnce(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setSilent(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentIntent(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setPriority(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setAutoCancel(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().addExtras(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setStyle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setPublicVersion(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().addAction(any<NotificationCompat.Action>()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().build() } returns mockk<Notification>(relaxed = true)
    }

    @Test
    fun `applyAppIcon uses adaptive launcher mipmap and preferSmallIcon extra on API 37`() {
        assertEquals("android.app.preferSmallIcon", NotificationUtils.EXTRA_PREFER_SMALL_ICON)
        val selection = AppIconSelection(AppIconStyle.KEY, AppIconColor.PURPLE)
        every { AppIconManager.notificationSelection(context) } returns selection
        val builder = mockk<NotificationCompat.Builder>(relaxed = true)
        every { builder.setSmallIcon(any<Int>()) } returns builder
        every { builder.setColor(any()) } returns builder
        every { builder.addExtras(any()) } returns builder

        builder.applyAppIcon(context, sdkInt = Build.VERSION_CODES.CINNAMON_BUN)

        verify(exactly = 1) { builder.setSmallIcon(R.mipmap.ic_launcher_key_purple) }
        verify(exactly = 1) { builder.setColor(selection.notificationColor) }
        verify(exactly = 1) { anyConstructed<Bundle>().putBoolean(NotificationUtils.EXTRA_PREFER_SMALL_ICON, true) }
        verify(exactly = 1) { builder.addExtras(any()) }
    }

    @Test
    fun `applyAppIcon uses monochrome drawable without preferSmallIcon extra below API 37`() {
        val selection = AppIconSelection(AppIconStyle.KEY, AppIconColor.PURPLE)
        every { AppIconManager.notificationSelection(context) } returns selection
        val builder = mockk<NotificationCompat.Builder>(relaxed = true)
        every { builder.setSmallIcon(any<Int>()) } returns builder
        every { builder.setColor(any()) } returns builder

        builder.applyAppIcon(context, sdkInt = Build.VERSION_CODES.BAKLAVA)

        verify(exactly = 1) { builder.setSmallIcon(R.drawable.ic_notification_key) }
        verify(exactly = 1) { builder.setColor(selection.notificationColor) }
        verify(exactly = 0) { anyConstructed<Bundle>().putBoolean(NotificationUtils.EXTRA_PREFER_SMALL_ICON, any()) }
        verify(exactly = 0) { builder.addExtras(any()) }
    }

    @Test
    fun `sendNotification applies active icon and color to both private and public bunker builders`() {
        val selection = AppIconSelection(AppIconStyle.KEY, AppIconColor.PURPLE)
        every { AppIconManager.notificationSelection(context) } returns selection
        val request = mockk<AmberBunkerRequest>(relaxed = true)
        every { request.queueKey } returns "queue-key-1"
        every { BunkerRequestUtils.pruneExpired(any(), any()) } returns emptyList()
        every { BunkerRequestUtils.addRequest(any(), any()) } returns Unit
        every { BunkerRequestUtils.state } returns MutableStateFlow(persistentListOf(request))

        notificationManager.sendNotification(
            messageBody = "Sign note",
            messageTitle = "Amethyst",
            channelId = NotificationUtils.BUNKER_CHANNEL_ID,
            applicationContext = context,
            bunkerRequest = request,
            allowQuickApprove = true,
        )

        assertEquals(listOf(R.drawable.ic_notification_key, R.drawable.ic_notification_key, R.drawable.ic_notification_key), smallIcons)
        assertEquals(listOf(selection.notificationColor, selection.notificationColor, selection.notificationColor), colors)
        verify(exactly = 3) { anyConstructed<NotificationCompat.Builder>().setGroup(NotificationUtils.ALERTING_NOTIFICATION_GROUP_KEY) }
        verify(exactly = 1) { anyConstructed<NotificationCompat.Builder>().setGroupSummary(true) }
        verify(exactly = 1) { anyConstructed<NotificationCompat.Builder>().setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN) }
        verify(exactly = 2) { anyConstructed<Bundle>().putString("route", any()) }
        verify(exactly = 2) { anyConstructed<NotificationCompat.Builder>().addExtras(any()) }
        verify(exactly = 1) { notificationManager.notify("queue-key-1".hashCode(), any()) }
        verify(exactly = 1) { notificationManager.notify(NotificationUtils.ALERTING_SUMMARY_NOTIFICATION_ID, any()) }
    }

    @Test
    fun `sendUpdateAvailableNotification applies active icon and color`() {
        val selection = AppIconSelection(AppIconStyle.CLASSIC, AppIconColor.GREEN)
        every { AppIconManager.notificationSelection(context) } returns selection

        notificationManager.sendUpdateAvailableNotification("7.1.0", context)

        assertEquals(listOf(R.drawable.ic_notification_classic, R.drawable.ic_notification_classic), smallIcons)
        assertEquals(listOf(selection.notificationColor, selection.notificationColor), colors)
        verify(exactly = 2) { anyConstructed<NotificationCompat.Builder>().setGroup(NotificationUtils.ALERTING_NOTIFICATION_GROUP_KEY) }
        verify(exactly = 1) { notificationManager.notify(NotificationUtils.UPDATE_NOTIFICATION_ID, any()) }
        verify(exactly = 1) { notificationManager.notify(NotificationUtils.ALERTING_SUMMARY_NOTIFICATION_ID, any()) }
    }

    @Test
    fun `sendErrorNotification applies active icon and color to both private and public builders`() {
        val selection = AppIconSelection(AppIconStyle.DARK, AppIconColor.RED)
        every { AppIconManager.notificationSelection(context) } returns selection

        notificationManager.sendErrorNotification(
            id = "err-1",
            messageBody = "Failed",
            messageTitle = "Error",
            picture = null,
            channelId = NotificationUtils.ERROR_CHANNEL_ID,
            applicationContext = context,
        )

        assertEquals(listOf(R.drawable.ic_notification, R.drawable.ic_notification, R.drawable.ic_notification), smallIcons)
        assertEquals(listOf(selection.notificationColor, selection.notificationColor, selection.notificationColor), colors)
        verify(exactly = 3) { anyConstructed<NotificationCompat.Builder>().setGroup(NotificationUtils.ALERTING_NOTIFICATION_GROUP_KEY) }
        verify(exactly = 2) { anyConstructed<Bundle>().putString("route", any()) }
        verify(exactly = 2) { anyConstructed<NotificationCompat.Builder>().addExtras(any()) }
        verify(exactly = 1) { notificationManager.notify("err-1".hashCode(), any()) }
        verify(exactly = 1) { notificationManager.notify(NotificationUtils.ALERTING_SUMMARY_NOTIFICATION_ID, any()) }
    }

    @Test
    fun `cancelAlertingNotification clears alerting summary only when no alerting children remain`() {
        val bunker = activeSbn(NotificationUtils.BUNKER_CHANNEL_ID, null, 2001)
        val error = activeSbn(NotificationUtils.ERROR_CHANNEL_ID, null, 3001)
        val autoSign = activeSbn(AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID, AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, 1001)
        val summary = activeSbn(NotificationUtils.BUNKER_CHANNEL_ID, null, NotificationUtils.ALERTING_SUMMARY_NOTIFICATION_ID)

        every { notificationManager.activeNotifications } returns arrayOf(bunker, error, autoSign, summary)
        cancelAlertingNotification(notificationManager, 2001)
        verify(exactly = 1) { notificationManager.cancel(2001) }
        verify(exactly = 0) { notificationManager.cancel(NotificationUtils.ALERTING_SUMMARY_NOTIFICATION_ID) }

        every { notificationManager.activeNotifications } returns arrayOf(error, autoSign, summary)
        cancelAlertingNotification(notificationManager, 3001)
        verify(exactly = 1) { notificationManager.cancel(3001) }
        verify(exactly = 1) { notificationManager.cancel(NotificationUtils.ALERTING_SUMMARY_NOTIFICATION_ID) }
    }

    private fun skippedNotifications(): Array<StatusBarNotification> = arrayOf(
        activeSbn("TorChannel", null, 3),
        activeSbn("ServiceChannel", null, 1),
        activeSbn("ServiceChannel", null, 4),
        activeSbn("StatusChannel", null, 2),
        activeSbn(NotificationUtils.BUNKER_CHANNEL_ID, null, 777, flags = 0x2000),
        activeSbn(NotificationUtils.BUNKER_CHANNEL_ID, "0|pkg|g:Aggregate_AlertingSection", 0, flags = 0x2000),
        activeSbn(NotificationUtils.ERROR_CHANNEL_ID, "0|pkg|g:Aggregate_SilentSection", 888),
        activeSbn(AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID, "ranker_bundle", 5001),
        activeSbn(NotificationUtils.BUNKER_CHANNEL_ID, null, Int.MAX_VALUE),
    )

    @Test
    fun `refreshActiveNotificationsForIconChange refreshes transient channels and publicVersions on API 37 while skipping service tor and auto-group summaries`() = runBlocking {
        val selection = AppIconSelection(AppIconStyle.KEY, AppIconColor.PURPLE)
        val refreshable = arrayOf(
            activeSbn(AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID, AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, 1001, withPublicVersion = true),
            activeSbn(AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID, AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, AutoSignNotificationDispatcher.AUTO_SIGN_SUMMARY_ID),
            activeSbn(NotificationUtils.BUNKER_CHANNEL_ID, null, 2001, withPublicVersion = true),
            activeSbn(NotificationUtils.ERROR_CHANNEL_ID, null, 3001, withPublicVersion = true),
            activeSbn(NotificationUtils.UPDATES_CHANNEL_ID, null, NotificationUtils.UPDATE_NOTIFICATION_ID),
            activeSbn(NotificationUtils.BUNKER_CHANNEL_ID, null, NotificationUtils.ALERTING_SUMMARY_NOTIFICATION_ID),
        )
        every { notificationManager.activeNotifications } returns refreshable + skippedNotifications()

        val recoveredBuilders = mutableListOf<Notification.Builder>()
        refreshActiveNotificationsForIconChange(
            context = context,
            selection = selection,
            sdkInt = Build.VERSION_CODES.CINNAMON_BUN,
            recoverBuilder = { _, _ -> mockPlatformBuilder().also(recoveredBuilders::add) },
        )

        assertEquals(9, recoveredBuilders.size)
        recoveredBuilders.forEach { builder ->
            verify(exactly = 1) { builder.setSmallIcon(R.mipmap.ic_launcher_key_purple) }
            verify(exactly = 1) { builder.setColor(selection.notificationColor) }
            verify(exactly = 1) { builder.setOnlyAlertOnce(true) }
            verify(exactly = 1) { builder.addExtras(any()) }
        }
        verify(exactly = 9) { anyConstructed<Bundle>().putBoolean(NotificationUtils.EXTRA_PREFER_SMALL_ICON, true) }
        verify(exactly = 1) { notificationManager.notify(AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, 1001, any()) }
        verify(exactly = 1) { notificationManager.notify(AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, AutoSignNotificationDispatcher.AUTO_SIGN_SUMMARY_ID, any()) }
        verify(exactly = 1) { notificationManager.notify(null, 2001, any()) }
        verify(exactly = 1) { notificationManager.notify(null, 3001, any()) }
        verify(exactly = 1) { notificationManager.notify(null, NotificationUtils.UPDATE_NOTIFICATION_ID, any()) }
        verify(exactly = 1) { notificationManager.notify(null, NotificationUtils.ALERTING_SUMMARY_NOTIFICATION_ID, any()) }
        listOf(3, 1, 4, 2, 777, 0, 888, 5001, Int.MAX_VALUE).forEach { skippedId ->
            verify(exactly = 0) { notificationManager.notify(any(), skippedId, any()) }
        }
    }

    @Test
    fun `refreshActiveNotificationsForIconChange uses monochrome drawable without preferSmallIcon below API 37`() = runBlocking {
        val selection = AppIconSelection(AppIconStyle.CLASSIC, AppIconColor.GREEN)
        val autoSign = activeSbn(AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID, AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, 1002, withPublicVersion = true)
        every { notificationManager.activeNotifications } returns arrayOf(autoSign)

        val recoveredBuilders = mutableListOf<Notification.Builder>()
        refreshActiveNotificationsForIconChange(
            context = context,
            selection = selection,
            sdkInt = Build.VERSION_CODES.BAKLAVA,
            recoverBuilder = { _, _ -> mockPlatformBuilder().also(recoveredBuilders::add) },
        )

        assertEquals(2, recoveredBuilders.size)
        recoveredBuilders.forEach { builder ->
            verify(exactly = 1) { builder.setSmallIcon(R.drawable.ic_notification_classic) }
            verify(exactly = 1) { builder.setColor(selection.notificationColor) }
            verify(exactly = 1) { builder.setOnlyAlertOnce(true) }
            verify(exactly = 0) { builder.addExtras(any()) }
        }
        verify(exactly = 0) { anyConstructed<Bundle>().putBoolean(NotificationUtils.EXTRA_PREFER_SMALL_ICON, any()) }
        verify(exactly = 1) { notificationManager.notify(AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, 1002, any()) }
    }

    @Test
    fun `refreshActiveNotificationsForIconChange skips already matching notifications including publicVersion`() = runBlocking {
        val selection = AppIconSelection(AppIconStyle.KEY, AppIconColor.BLUE)
        val alreadyMatching = matchingSbn(
            channelId = AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID,
            tag = AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG,
            id = 1005,
            iconRes = R.mipmap.ic_launcher_key_blue,
            color = selection.notificationColor,
            prefersSmallIcon = true,
            publicVersionMatches = true,
        )
        val stalePublic = matchingSbn(
            channelId = NotificationUtils.BUNKER_CHANNEL_ID,
            tag = null,
            id = 2005,
            iconRes = R.mipmap.ic_launcher_key_blue,
            color = selection.notificationColor,
            prefersSmallIcon = true,
            publicVersionMatches = false,
        )
        every { notificationManager.activeNotifications } returns arrayOf(alreadyMatching, stalePublic)

        refreshActiveNotificationsForIconChange(
            context = context,
            selection = selection,
            sdkInt = Build.VERSION_CODES.CINNAMON_BUN,
            recoverBuilder = { _, _ -> mockPlatformBuilder() },
        )

        verify(exactly = 0) { notificationManager.notify(AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, 1005, any()) }
        verify(exactly = 1) { notificationManager.notify(null, 2005, any()) }
    }

    @Test
    fun `refreshActiveNotificationsForIconChange returns early when POST_NOTIFICATIONS is denied`() = runBlocking {
        every { ContextCompat.checkSelfPermission(any(), any()) } returns PackageManager.PERMISSION_DENIED
        val autoSign = activeSbn(AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID, AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, 1003)
        every { notificationManager.activeNotifications } returns arrayOf(autoSign)

        refreshActiveNotificationsForIconChange(
            context = context,
            selection = AppIconSelection(AppIconStyle.KEY, AppIconColor.BLUE),
            sdkInt = Build.VERSION_CODES.CINNAMON_BUN,
            recoverBuilder = { _, _ -> mockPlatformBuilder() },
        )

        verify(exactly = 0) { notificationManager.activeNotifications }
        verify(exactly = 0) { notificationManager.notify(any(), any(), any()) }
    }

    @Test
    fun `refreshActiveNotificationsForIconChange isolates per-notification failures and continues refreshing remaining items`() = runBlocking {
        val failingBunker = activeSbn(NotificationUtils.BUNKER_CHANNEL_ID, null, 2002)
        val okAutoSign = activeSbn(AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID, AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, 1004)
        every { notificationManager.activeNotifications } returns arrayOf(failingBunker, okAutoSign)

        refreshActiveNotificationsForIconChange(
            context = context,
            selection = AppIconSelection(AppIconStyle.DARK, AppIconColor.RED),
            sdkInt = Build.VERSION_CODES.CINNAMON_BUN,
            recoverBuilder = { _, notification ->
                if (notification === failingBunker.notification) {
                    throw IllegalStateException("recover failure")
                }
                mockPlatformBuilder()
            },
        )

        verify(exactly = 1) { AmberLog.e(any(), "Failed to refresh notification icon for id=2002", any()) }
        verify(exactly = 1) { notificationManager.notify(AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, 1004, any()) }
    }

    @Test
    fun `NotificationIconRefreshCoordinator paces notifications and cancels superseded refreshes`() = runBlocking {
        val delays = mutableListOf<Long>()
        var fakeClock = 1_000L
        val firstGate = CompletableDeferred<Unit>()
        val firstStarted = CompletableDeferred<Unit>()
        val postedIcons = mutableListOf<Int>()
        val relayStats = mockk<AmberRelayStats>()
        coEvery { relayStats.refreshNotificationsForIconChange(any()) } coAnswers {
            firstArg<suspend () -> Unit>().invoke()
        }
        val n1 = activeSbn(NotificationUtils.BUNKER_CHANNEL_ID, null, 4001)
        val n2 = activeSbn(NotificationUtils.ERROR_CHANNEL_ID, null, 4002)
        every { notificationManager.activeNotifications } returns arrayOf(n1, n2)

        val coordinator = NotificationIconRefreshCoordinator(
            paceMs = 240L,
            clockMs = { fakeClock },
            delayFn = { ms ->
                delays += ms
                if (delays.size == 1) {
                    firstStarted.complete(Unit)
                    firstGate.await()
                }
                fakeClock += ms
            },
            sdkInt = { Build.VERSION_CODES.CINNAMON_BUN },
            recoverBuilder = { _, _ ->
                mockPlatformBuilder().also { builder ->
                    every { builder.setSmallIcon(capture(postedIcons)) } returns builder
                }
            },
        )

        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val firstJob = coordinator.scheduleRefresh(testScope, context, relayStats, AppIconSelection(AppIconStyle.KEY, AppIconColor.PURPLE))
            firstStarted.await()
            val secondJob = coordinator.scheduleRefresh(testScope, context, relayStats, AppIconSelection(AppIconStyle.CLASSIC, AppIconColor.GREEN))
            secondJob.join()

            assertEquals(true, firstJob.isCancelled)
            assertEquals(listOf(R.mipmap.ic_launcher_classic_green, R.mipmap.ic_launcher_classic_green), postedIcons)
            assertEquals(listOf(240L, 240L, 240L, 240L), delays)
        } finally {
            testScope.cancel()
        }
    }

    private fun activeSbn(
        channelId: String,
        tag: String?,
        id: Int,
        withPublicVersion: Boolean = false,
        flags: Int = 0,
    ): StatusBarNotification {
        val publicNotification = if (withPublicVersion) {
            mockk<Notification>(relaxed = true).also { pub ->
                every { pub.channelId } returns channelId
                pub.publicVersion = null
            }
        } else {
            null
        }
        val notification = mockk<Notification>(relaxed = true).also { notif ->
            every { notif.channelId } returns channelId
            notif.flags = flags
            notif.publicVersion = publicNotification
        }
        return mockk<StatusBarNotification>().also { sbn ->
            every { sbn.notification } returns notification
            every { sbn.tag } returns tag
            every { sbn.id } returns id
        }
    }

    private fun matchingSbn(
        channelId: String,
        tag: String?,
        id: Int,
        iconRes: Int,
        color: Int,
        prefersSmallIcon: Boolean,
        publicVersionMatches: Boolean,
    ): StatusBarNotification {
        val matchingIcon = mockk<Icon>().also { icon ->
            every { icon.type } returns Icon.TYPE_RESOURCE
            every { icon.resId } returns iconRes
        }
        val staleIcon = mockk<Icon>().also { icon ->
            every { icon.type } returns Icon.TYPE_RESOURCE
            every { icon.resId } returns R.mipmap.ic_launcher
        }
        val extrasBundle = mockk<Bundle>().also { bundle ->
            every { bundle.getBoolean(NotificationUtils.EXTRA_PREFER_SMALL_ICON, false) } returns prefersSmallIcon
        }
        val publicNotification = mockk<Notification>(relaxed = true).also { pub ->
            every { pub.channelId } returns channelId
            every { pub.smallIcon } returns if (publicVersionMatches) matchingIcon else staleIcon
            pub.color = color
            pub.extras = extrasBundle
            pub.publicVersion = null
        }
        val notification = mockk<Notification>(relaxed = true).also { notif ->
            every { notif.channelId } returns channelId
            every { notif.smallIcon } returns matchingIcon
            notif.color = color
            notif.extras = extrasBundle
            notif.publicVersion = publicNotification
        }
        return mockk<StatusBarNotification>().also { sbn ->
            every { sbn.notification } returns notification
            every { sbn.tag } returns tag
            every { sbn.id } returns id
        }
    }

    private fun mockPlatformBuilder(): Notification.Builder {
        val builder = mockk<Notification.Builder>(relaxed = true)
        every { builder.setSmallIcon(any<Int>()) } returns builder
        every { builder.setColor(any()) } returns builder
        every { builder.setOnlyAlertOnce(any()) } returns builder
        every { builder.addExtras(any()) } returns builder
        every { builder.setPublicVersion(any()) } returns builder
        every { builder.build() } returns mockk<Notification>(relaxed = true)
        return builder
    }
}
