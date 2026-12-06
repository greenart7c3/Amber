package com.greenart7c3.nostrsigner.service

import android.content.Context
import android.os.Process
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.relays.AppRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class StopServiceReceiverTest {
    private lateinit var amber: Amber
    private lateinit var context: Context
    private lateinit var client: NostrClient
    private lateinit var notificationManager: NotificationManagerCompat
    private lateinit var mainActivity: AppCompatActivity

    @Before
    fun setUp() {
        client = mockk(relaxed = true)
        val relayClient = mockk<AppRelayClient> {
            every { this@mockk.client } returns this@StopServiceReceiverTest.client
        }
        mainActivity = mockk(relaxed = true)
        amber = mockk(relaxed = true) {
            every { this@mockk.relayClient } returns relayClient
            every { getMainActivity() } returns mainActivity
        }
        context = mockk(relaxed = true) {
            every { applicationContext } returns amber
        }
        notificationManager = mockk(relaxed = true)

        mockkObject(AmberLog)
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit

        mockkStatic(NotificationManagerCompat::class)
        every { NotificationManagerCompat.from(context) } returns notificationManager

        mockkStatic(Process::class)
        every { Process.killProcess(any()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `stopping service exits cleanly without SIGKILL`() {
        var exitCode: Int? = null
        val receiver = StopServiceReceiver { exitCode = it }

        receiver.onReceive(context, mockk())

        verify(exactly = 1) { client.disconnect() }
        verify(exactly = 1) { context.stopService(any()) }
        verify(exactly = 1) { mainActivity.finishAndRemoveTask() }
        verify(exactly = 1) { notificationManager.cancelAll() }
        verify(exactly = 0) { Process.killProcess(any()) }
        assertEquals(0, exitCode)
    }

    @Test
    fun `stopping service still cancels notifications and exits cleanly when cleanup throws`() {
        every { client.disconnect() } throws IllegalStateException("disconnect failed")
        every { context.stopService(any()) } throws SecurityException("stop failed")
        every { mainActivity.finishAndRemoveTask() } throws IllegalStateException("finish failed")

        var exitCode: Int? = null
        val receiver = StopServiceReceiver { exitCode = it }

        receiver.onReceive(context, mockk())

        verify(exactly = 1) { notificationManager.cancelAll() }
        verify(exactly = 0) { Process.killProcess(any()) }
        assertEquals(0, exitCode)
    }

    @Test
    fun `no-arg constructor is available for Android broadcast delivery`() {
        StopServiceReceiver::class.java.getDeclaredConstructor().newInstance()
    }
}
