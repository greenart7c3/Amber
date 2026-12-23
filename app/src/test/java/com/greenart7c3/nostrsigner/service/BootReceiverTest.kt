package com.greenart7c3.nostrsigner.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.DevicePreferences
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BootReceiverTest {
    private lateinit var amber: Amber
    private lateinit var context: Context

    @Before
    fun setUp() {
        amber = mockk(relaxed = true)
        context = mockk { every { applicationContext } returns amber }
        mockkObject(AmberLog)
        every { AmberLog.d(any(), any<String>()) } returns Unit
        mockkObject(BuildFlavorChecker)
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        mockkObject(DevicePreferences)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun receive(action: String, startServiceOnBoot: Boolean): BroadcastReceiver.PendingResult {
        val pendingResult = mockk<BroadcastReceiver.PendingResult>(relaxed = true)
        runTest {
            every { DevicePreferences.getStartServiceOnBoot(any()) } returns startServiceOnBoot
            val intent = mockk<Intent>()
            every { intent.action } returns action
            val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
            BootReceiver(scope) { pendingResult }.onReceive(context, intent)
            advanceUntilIdle()
        }
        return pendingResult
    }

    @Test
    fun `package replaced with toggle off does not sync service`() {
        val pendingResult = receive(Intent.ACTION_MY_PACKAGE_REPLACED, startServiceOnBoot = false)
        coVerify(exactly = 0) { amber.syncConnectivityService() }
        verify(exactly = 1) { pendingResult.finish() }
    }

    @Test
    fun `package replaced with toggle on syncs service`() {
        val pendingResult = receive(Intent.ACTION_MY_PACKAGE_REPLACED, startServiceOnBoot = true)
        coVerify(exactly = 1) { amber.syncConnectivityService() }
        verify(exactly = 1) { pendingResult.finish() }
    }

    @Test
    fun `boot completed with toggle off does not sync service`() {
        val pendingResult = receive(Intent.ACTION_BOOT_COMPLETED, startServiceOnBoot = false)
        coVerify(exactly = 0) { amber.syncConnectivityService() }
        verify(exactly = 1) { pendingResult.finish() }
    }

    @Test
    fun `boot completed with toggle on syncs service`() {
        val pendingResult = receive(Intent.ACTION_BOOT_COMPLETED, startServiceOnBoot = true)
        coVerify(exactly = 1) { amber.syncConnectivityService() }
        verify(exactly = 1) { pendingResult.finish() }
    }
}
