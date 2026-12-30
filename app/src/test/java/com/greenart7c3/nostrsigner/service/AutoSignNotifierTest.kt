package com.greenart7c3.nostrsigner.service

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.AppIconManager
import com.greenart7c3.nostrsigner.MainViewModel
import com.greenart7c3.nostrsigner.PendingAccountSwitch
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.AutoSignFilterMode
import com.greenart7c3.nostrsigner.common.AutoSignNotificationConfig
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.AppDatabase
import com.greenart7c3.nostrsigner.database.ApplicationAutoSignInfo
import com.greenart7c3.nostrsigner.database.ApplicationListDao
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.AppIconColor
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.models.AppIconStyle
import com.greenart7c3.nostrsigner.routeBackStack
import com.greenart7c3.nostrsigner.service.AutoSignNotificationDispatcher.sendAutoSignNotification
import com.greenart7c3.nostrsigner.ui.navigation.Route
import com.greenart7c3.nostrsigner.ui.navigation.externalRoute
import io.mockk.clearMocks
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoSignNotifierTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            mockkObject(AmberLog, SavedAccounts)
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            unmockkObject(AmberLog, SavedAccounts)
        }
    }

    private val context = mockk<Context>(relaxed = true)
    private val settingsStore = mockk<SettingsStore>()
    private val accountRepository = mockk<AccountRepository>()
    private val database = mockk<AppDatabase>()
    private val applicationListDao = mockk<ApplicationListDao>()
    private val notificationManager = mockk<NotificationManager>(relaxed = true)
    private val account = mockk<Account>()

    @Before
    fun setUp() {
        AutoSignNotificationDispatcher.resetForTest()
        clearMocks(AmberLog, SavedAccounts, answers = true, recordedCalls = true, childMocks = false)
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any(), any()) } returns Unit
        every { SavedAccounts.all(any()) } returns emptyList()
        every { account.npub } returns "npub1test"
        every { account.isProxy } returns false
        every { account.name } returns MutableStateFlow("Alice")
        every { accountRepository.getDatabase("npub1test") } returns database
        every { database.applicationListDao() } returns applicationListDao
        every { context.getSystemService(NotificationManager::class.java) } returns notificationManager
        every { context.getSystemService(Context.NOTIFICATION_SERVICE) } returns notificationManager
        every { notificationManager.areNotificationsEnabled() } returns true
    }

    @After
    fun tearDown() {
        AutoSignNotificationDispatcher.resetForTest()
    }

    private fun sampleContent(
        requesterId: String = "com.example.app",
        type: SignerType = SignerType.SIGN_EVENT,
        kind: Int? = 1,
        preview: String? = "secret note preview",
        accountLine: String? = "Account: Alice",
    ) = AutoSignNotificationContent(
        accountNpub = "npub1test",
        requesterId = requesterId,
        type = type,
        kind = kind,
        title = "Amethyst",
        summaryForCount = { count -> if (count > 1) "Signed ($count)" else "Signed" },
        eventPreview = preview,
        accountLine = accountLine,
        targetRoute = Route.Activities.route,
    )

    @Test
    fun `disabled config returns immediately without touching database`() = runTest {
        every { settingsStore.settings } returns AmberSettings(
            autoSignNotifications = AutoSignNotificationConfig(enabled = false),
        )
        val notifier = AndroidAutoSignNotifier(context, settingsStore, accountRepository, CoroutineScope(StandardTestDispatcher(testScheduler)))

        notifier.notifyIfConfigured(
            AutoSignNotificationRequest(account, "com.example.app", "com.example.app", SignerType.SIGN_EVENT, 1, "hi"),
        )
        advanceUntilIdle()

        coVerify(exactly = 0) { applicationListDao.getAutoSignInfo(any()) }
    }

    @Test
    fun `proxy account skips local auto-sign notifications`() = runTest {
        every { account.isProxy } returns true
        every { settingsStore.settings } returns AmberSettings(
            autoSignNotifications = AutoSignNotificationConfig(enabled = true),
        )
        val notifier = AndroidAutoSignNotifier(context, settingsStore, accountRepository, CoroutineScope(StandardTestDispatcher(testScheduler)))

        notifier.notifyIfConfigured(
            AutoSignNotificationRequest(account, "com.example.app", "com.example.app", SignerType.SIGN_EVENT, 1, "hi"),
        )
        advanceUntilIdle()

        coVerify(exactly = 0) { applicationListDao.getAutoSignInfo(any()) }
    }

    @Test
    fun `muted app in database suppresses notification`() = runTest {
        every { settingsStore.settings } returns AmberSettings(
            autoSignNotifications = AutoSignNotificationConfig(
                enabled = true,
                mode = AutoSignFilterMode.ALL_EXCEPT_MUTED,
            ),
        )
        coEvery { applicationListDao.getAutoSignInfo("com.muted.app") } returns ApplicationAutoSignInfo("Muted", notifyOnAutoSign = false)

        val notifier = AndroidAutoSignNotifier(context, settingsStore, accountRepository, CoroutineScope(Dispatchers.Unconfined))
        notifier.notifyIfConfigured(
            AutoSignNotificationRequest(account, "com.muted.app", "com.muted.app", SignerType.SIGN_EVENT, 1, "hi"),
        )

        verify(exactly = 0) { notificationManager.notify(any(), any(), any()) }
    }

    @Test
    fun `cancelBunkerNotifications removes only bunker channel and keeps auto-sign notifications`() {
        val bunkerNotification = mockk<Notification>()
        every { bunkerNotification.channelId } returns NotificationUtils.BUNKER_CHANNEL_ID
        val bunkerSbn = mockk<StatusBarNotification>()
        every { bunkerSbn.notification } returns bunkerNotification
        every { bunkerSbn.tag } returns null
        every { bunkerSbn.id } returns 101

        val autoSignNotification = mockk<Notification>()
        every { autoSignNotification.channelId } returns AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID
        val autoSignSbn = mockk<StatusBarNotification>()
        every { autoSignSbn.notification } returns autoSignNotification
        every { autoSignSbn.tag } returns AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG
        every { autoSignSbn.id } returns 202

        val updatesNotification = mockk<Notification>()
        every { updatesNotification.channelId } returns "UpdatesID"
        val updatesSbn = mockk<StatusBarNotification>()
        every { updatesSbn.notification } returns updatesNotification
        every { updatesSbn.tag } returns null
        every { updatesSbn.id } returns NotificationUtils.UPDATE_NOTIFICATION_ID

        every { notificationManager.activeNotifications } returns arrayOf(bunkerSbn, autoSignSbn, updatesSbn)

        NotificationUtils.cancelBunkerNotifications(notificationManager)

        verify(exactly = 1) { notificationManager.cancel(null, 101) }
        verify(exactly = 0) { notificationManager.cancel(AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, 202) }
        verify(exactly = 0) { notificationManager.cancel(null, NotificationUtils.UPDATE_NOTIFICATION_ID) }
    }

    @Test
    fun `burst coalescing increments count sets onlyAlertOnce and resets after dismissal`() {
        var now = 10_000L
        AutoSignNotificationDispatcher.nowMillis = { now }
        val content = sampleContent()

        val first = AutoSignNotificationDispatcher.prepareDispatchPlan(content, emptyArray())
        assertEquals(1, first.count)
        assertEquals(1, first.totalCount)
        assertFalse(first.onlyAlertOnce)
        assertTrue(first.fullBody.contains("secret note preview"))
        assertFalse(first.publicBody.contains("secret note preview"))
        assertTrue(first.publicBody.contains("Account: Alice"))

        now += 100L
        val second = AutoSignNotificationDispatcher.prepareDispatchPlan(content, emptyArray())
        assertEquals(2, second.count)
        assertEquals(2, second.totalCount)
        assertTrue(second.onlyAlertOnce)

        now += AutoSignNotificationDispatcher.IPC_GRACE_WINDOW_MS + 1L
        val afterDismiss = AutoSignNotificationDispatcher.prepareDispatchPlan(content, emptyArray())
        assertEquals(1, afterDismiss.count)
        assertFalse(afterDismiss.onlyAlertOnce)
    }

    @Test
    fun `more than ten distinct auto-sign notifications evict the oldest first`() {
        var now = 1_000L
        AutoSignNotificationDispatcher.nowMillis = { now }
        val postedIds = mutableListOf<Int>()

        repeat(AutoSignNotificationDispatcher.MAX_ACTIVE_AUTO_SIGN_NOTIFICATIONS) { index ->
            now += 10L
            val plan = AutoSignNotificationDispatcher.prepareDispatchPlan(sampleContent(requesterId = "app-$index"), emptyArray())
            assertTrue(plan.evictedIds.isEmpty())
            postedIds += plan.notificationId
        }

        now += 10L
        val eleventh = AutoSignNotificationDispatcher.prepareDispatchPlan(sampleContent(requesterId = "app-10"), emptyArray())
        assertEquals(listOf(postedIds.first()), eleventh.evictedIds)
        assertEquals(AutoSignNotificationDispatcher.MAX_ACTIVE_AUTO_SIGN_NOTIFICATIONS, eleventh.totalCount)
    }

    private data class CapturedAutoSignNotification(
        val smallIcons: MutableList<Int> = mutableListOf(),
        val colors: MutableList<Int> = mutableListOf(),
        val contentTexts: MutableList<String> = mutableListOf(),
        val onlyAlertOnceFlags: MutableList<Boolean> = mutableListOf(),
        val publicVersions: MutableList<Notification> = mutableListOf(),
    )

    private fun stubAutoSignNotificationMocks(selectedIcon: AppIconSelection): CapturedAutoSignNotification {
        val captured = CapturedAutoSignNotification()
        every { AppIconManager.notificationSelection(any()) } returns selectedIcon
        every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { getStringBlocking(any(), *anyVararg()) } returns "Auto-sign"
        every { anyConstructed<NotificationChannel>().id } returns AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID
        every { anyConstructed<NotificationChannel>().description = any() } returns Unit
        every { anyConstructed<Bundle>().putBoolean(any(), any()) } returns Unit
        every { anyConstructed<Bundle>().putInt(any(), any()) } returns Unit
        every { anyConstructed<Bundle>().putString(any(), any()) } returns Unit
        every { anyConstructed<Intent>().putExtra(any<String>(), any<String>()) } returns mockk(relaxed = true)
        every { anyConstructed<Intent>().addFlags(any()) } returns mockk(relaxed = true)
        every { anyConstructed<NotificationCompat.BigTextStyle>().bigText(any()) } returns mockk(relaxed = true)
        every { anyConstructed<NotificationCompat.Builder>().setSmallIcon(capture(captured.smallIcons)) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setColor(capture(captured.colors)) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentTitle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentText(capture(captured.contentTexts)) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setGroup(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setGroupSummary(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setContentIntent(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setPriority(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setAutoCancel(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setSilent(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setStyle(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setPublicVersion(capture(captured.publicVersions)) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().setOnlyAlertOnce(capture(captured.onlyAlertOnceFlags)) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().addExtras(any()) } answers { self as NotificationCompat.Builder }
        every { anyConstructed<NotificationCompat.Builder>().build() } returns mockk(relaxed = true)
        every { notificationManager.activeNotifications } returns emptyArray()
        return captured
    }

    @Test
    fun `sendAutoSignNotification sets publicVersion without preview sets onlyAlertOnce on repeat and cancels evicted`() {
        mockkObject(AppIconManager)
        mockkStatic(PendingIntent::class)
        mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
        mockkConstructor(NotificationChannel::class, NotificationCompat.Builder::class, NotificationCompat.BigTextStyle::class, Bundle::class, Intent::class)
        try {
            val selectedIcon = AppIconSelection(AppIconStyle.KEY, AppIconColor.BLUE)
            val captured = stubAutoSignNotificationMocks(selectedIcon)

            var now = 5_000L
            AutoSignNotificationDispatcher.nowMillis = { now }
            val content = sampleContent()

            notificationManager.sendAutoSignNotification(content, context)
            now += 50L
            notificationManager.sendAutoSignNotification(content, context)

            assertEquals(listOf(false, true), captured.onlyAlertOnceFlags)
            assertEquals(2, captured.publicVersions.size)
            assertEquals(6, captured.smallIcons.size)
            assertTrue(captured.smallIcons.all { it == R.drawable.ic_notification_key })
            assertEquals(6, captured.colors.size)
            assertTrue(captured.colors.all { it == selectedIcon.notificationColor })
            verify(exactly = 0) { anyConstructed<Bundle>().putBoolean(NotificationUtils.EXTRA_PREFER_SMALL_ICON, any()) }
            verify(exactly = 2) { anyConstructed<Bundle>().putInt(AutoSignNotificationDispatcher.EXTRA_AUTO_SIGN_COUNT, any()) }
            verify(exactly = 2) { anyConstructed<Bundle>().putString("route", Route.Activities.route) }
            verify(exactly = 2) { anyConstructed<NotificationCompat.Builder>().addExtras(any()) }
            assertTrue(captured.contentTexts.any { it.contains("secret note preview") })
            assertTrue(captured.contentTexts.any { !it.contains("secret note preview") && it.contains("Account: Alice") })
            verify(atLeast = 2) { notificationManager.notify(AutoSignNotificationDispatcher.AUTO_SIGN_NOTIFICATION_TAG, any(), any()) }
        } finally {
            unmockkConstructor(NotificationChannel::class, NotificationCompat.Builder::class, NotificationCompat.BigTextStyle::class, Bundle::class, Intent::class)
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            unmockkStatic(PendingIntent::class)
            unmockkObject(AppIconManager)
        }
    }

    @Test
    fun `autoSignNotificationId never collides with summary id`() {
        val id = AutoSignNotificationDispatcher.notificationId("npub1", "app", SignerType.SIGN_EVENT, 1)
        assertNotEquals(AutoSignNotificationDispatcher.AUTO_SIGN_SUMMARY_ID, id)
    }

    @Test
    fun `external routes and back stack support activities and applications`() {
        assertEquals(Route.Activities.route, externalRoute(Route.Activities.route))
        assertEquals(Route.Applications.route, externalRoute(Route.Applications.route))
        assertEquals(listOf(Route.Applications.route, Route.Activities.route), routeBackStack(Route.Activities.route))
    }

    @Test
    fun `warm tap for non-active account queues pendingAccountSwitch instead of navigating old account`() {
        mockkObject(AccountStorage, IntentUtils)
        try {
            val application = mockk<Application>(relaxed = true)
            val viewModel = MainViewModel(application)
            val intent = mockk<Intent>(relaxed = true)
            every { intent.getStringExtra("route") } returns Route.Activities.route
            every { intent.getStringExtra("current_user") } returns "npub1other"
            every { SavedAccounts.current(any()) } returns "npub1current"
            every { SavedAccounts.contains(any(), "npub1other") } returns true
            every { SavedAccounts.contains(any(), "npub1current") } returns true
            coEvery { AccountStorage.load(any()) } returns account
            coEvery { IntentUtils.getIntentData(any(), any(), any(), any(), any(), any()) } returns null

            viewModel.onNewIntent(intent, null)

            val deadline = System.currentTimeMillis() + 2_000L
            while (viewModel.pendingAccountSwitch.value == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(10)
            }
            assertEquals(PendingAccountSwitch("npub1other", Route.Activities.route), viewModel.pendingAccountSwitch.value)
            assertNull(viewModel.pendingRoute.value)
        } finally {
            unmockkObject(AccountStorage, IntentUtils)
        }
    }
}
