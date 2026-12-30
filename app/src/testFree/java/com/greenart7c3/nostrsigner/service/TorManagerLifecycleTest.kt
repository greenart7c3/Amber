package com.greenart7c3.nostrsigner.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TorManagerLifecycleTest {
    private val defaultDestroy = TorManager.destroyArtiClient
    private val defaultCheckBootstrapped = TorManager.checkBootstrapped
    private val defaultProgress = TorManager.readBootstrapProgressPermille
    private val defaultTimeout = TorManager.bootstrapTimeoutMs
    private val defaultPoll = TorManager.bootstrapPollMs
    private val destroyCalls = AtomicInteger(0)

    @Before
    fun setUp() {
        mockkObject(AmberLog)
        every { AmberLog.d(any(), any()) } returns Unit
        every { AmberLog.i(any(), any()) } returns Unit
        every { AmberLog.e(any(), any()) } returns Unit
        every { AmberLog.e(any(), any(), any()) } returns Unit

        TorManager.destroyArtiClient = { destroyCalls.incrementAndGet() }
        TorManager.stop()
        destroyCalls.set(0)
    }

    @After
    fun tearDown() {
        TorManager.destroyArtiClient = {}
        TorManager.stop()
        TorManager.destroyArtiClient = defaultDestroy
        TorManager.checkBootstrapped = defaultCheckBootstrapped
        TorManager.readBootstrapProgressPermille = defaultProgress
        TorManager.bootstrapTimeoutMs = defaultTimeout
        TorManager.bootstrapPollMs = defaultPoll
        unmockkObject(AmberLog)
    }

    @Test
    fun `stop invokes destroyArtiClient and sets status to Stopped`() {
        TorManager.showFailed()

        TorManager.stop()

        assertEquals(1, destroyCalls.get())
        assertFalse(TorManager.isRunning.value)
        assertEquals(TorStatus.Stopped, TorManager.status.value)
    }

    @Test
    fun `fail invokes destroyArtiClient and sets status to Failed`() {
        val failMethod = TorManager::class.java.getDeclaredMethod("fail", String::class.java).apply { isAccessible = true }
        failMethod.invoke(TorManager, "boom")

        assertEquals(1, destroyCalls.get())
        assertFalse(TorManager.isRunning.value)
        assertEquals(TorStatus.Failed("boom"), TorManager.status.value)
    }

    @Test
    fun `showFailed updates status to Failed`() {
        TorManager.showFailed()

        assertEquals(TorStatus.Failed(null), TorManager.status.value)
    }

    @Test
    fun `reportConnectedOnceBootstrapped exits on timeout, destroys Arti, and sets Failed`() = runBlocking {
        TorManager.checkBootstrapped = { 0 }
        TorManager.readBootstrapProgressPermille = { 250 }
        TorManager.bootstrapTimeoutMs = 80L
        TorManager.bootstrapPollMs = 10L

        TorManager.reportConnectedOnceBootstrapped()

        assertEquals(1, destroyCalls.get())
        assertFalse(TorManager.isRunning.value)
        assertTrue(TorManager.status.value is TorStatus.Failed)
    }

    @Test
    fun `reportConnectedOnceBootstrapped marks Tor running once bootstrapped`() = runBlocking {
        TorManager.checkBootstrapped = { 1 }
        TorManager.bootstrapTimeoutMs = 500L
        TorManager.bootstrapPollMs = 10L

        TorManager.reportConnectedOnceBootstrapped()

        assertEquals(0, destroyCalls.get())
        assertTrue(TorManager.isRunning.value)
        assertEquals(TorStatus.Connected, TorManager.status.value)
    }

    @Test
    fun `buildNotification keeps Tor small icon and sets preferSmallIcon extra`() {
        val context = mockk<Context>(relaxed = true)
        mockkStatic(PendingIntent::class)
        mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
        mockkConstructor(Bundle::class, Intent::class, NotificationCompat.Builder::class)
        try {
            every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk(relaxed = true)
            every { PendingIntent.getBroadcast(any(), any(), any(), any()) } returns mockk(relaxed = true)
            every { getStringBlocking(any(), *anyVararg()) } returns "Built-in Tor"
            every { anyConstructed<Bundle>().putBoolean(any(), any()) } returns Unit
            every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
            every { anyConstructed<NotificationCompat.Builder>().setContentTitle(any()) } answers { self as NotificationCompat.Builder }
            every { anyConstructed<NotificationCompat.Builder>().setContentText(any()) } answers { self as NotificationCompat.Builder }
            every { anyConstructed<NotificationCompat.Builder>().setSmallIcon(any<Int>()) } answers { self as NotificationCompat.Builder }
            every { anyConstructed<NotificationCompat.Builder>().setGroup(any()) } answers { self as NotificationCompat.Builder }
            every { anyConstructed<NotificationCompat.Builder>().addExtras(any()) } answers { self as NotificationCompat.Builder }
            every { anyConstructed<NotificationCompat.Builder>().setOngoing(any()) } answers { self as NotificationCompat.Builder }
            every { anyConstructed<NotificationCompat.Builder>().setOnlyAlertOnce(any()) } answers { self as NotificationCompat.Builder }
            every { anyConstructed<NotificationCompat.Builder>().setContentIntent(any()) } answers { self as NotificationCompat.Builder }
            every { anyConstructed<NotificationCompat.Builder>().addAction(any<Int>(), any(), any()) } answers { self as NotificationCompat.Builder }
            every { anyConstructed<NotificationCompat.Builder>().build() } returns mockk<Notification>(relaxed = true)

            TorManager.buildNotification(context, "Built-in Tor active")

            verify(exactly = 1) { anyConstructed<NotificationCompat.Builder>().setSmallIcon(R.drawable.ic_tor) }
            verify(exactly = 1) { anyConstructed<NotificationCompat.Builder>().setGroup(NotificationUtils.SERVICE_NOTIFICATION_GROUP_KEY) }
            verify(exactly = 1) { anyConstructed<Bundle>().putBoolean(NotificationUtils.EXTRA_PREFER_SMALL_ICON, true) }
            verify(exactly = 1) { anyConstructed<NotificationCompat.Builder>().addExtras(any()) }
        } finally {
            unmockkConstructor(Bundle::class, Intent::class, NotificationCompat.Builder::class)
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            unmockkStatic(PendingIntent::class)
        }
    }
}
