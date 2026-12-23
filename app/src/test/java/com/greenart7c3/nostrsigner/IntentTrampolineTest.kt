package com.greenart7c3.nostrsigner

import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.service.EphemeralPayloadStore
import com.greenart7c3.nostrsigner.service.IntentUtils
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentTrampolineTest {
    @Test
    fun `isIntentTrampolineProcessName matches only the isolated intent process`() {
        assertTrue(isIntentTrampolineProcessName("com.greenart7c3.nostrsigner:intent"))
        assertTrue(isIntentTrampolineProcessName("com.greenart7c3.nostrsigner.debug:intent"))
        assertFalse(isIntentTrampolineProcessName("com.greenart7c3.nostrsigner"))
        assertFalse(isIntentTrampolineProcessName("com.greenart7c3.nostrsigner:other"))
        assertFalse(isIntentTrampolineProcessName(null))
        assertFalse(isIntentTrampolineProcess())
    }

    @Test
    fun `IntentUtils rejects forwarded intents flagged as malformed by the trampoline`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = mockk<AccountRepository>(relaxed = true)
        val account = mockk<Account>(relaxed = true)
        val context = mockk<Context>(relaxed = true)
        val intent = mockk<Intent>(relaxed = true)
        every { intent.extras } returns null
        every { intent.getBooleanExtra(EXTRA_MALFORMED_EXTRAS, false) } returns true

        mockkObject(AmberLog)
        every { AmberLog.e(any(), any(), any()) } returns Unit
        IntentUtils.clear()
        IntentUtils.clearInvalidIntents()
        IntentUtils.install(repo, scope, EphemeralPayloadStore(scope)) { null }
        try {
            assertNull(IntentUtils.getIntentData(context, intent, "com.example.client", null, account))
            val invalid = IntentUtils.invalidIntents.replayCache.single()
            assertEquals("Malformed intent extras", invalid.message)
        } finally {
            IntentUtils.clearInvalidIntents()
            IntentUtils.clear()
            unmockkObject(AmberLog)
            scope.cancel()
        }
    }

    @Test
    fun `IntentTrampolineWarmup binds once and rebinds after trampoline process death`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val context = mockk<Context>(relaxed = true)
        val connectionSlot = slot<ServiceConnection>()
        val boundTwice = CountDownLatch(2)
        every { context.bindService(any(), capture(connectionSlot), Context.BIND_AUTO_CREATE) } answers {
            boundTwice.countDown()
            true
        }

        val warmup = IntentTrampolineWarmup(context, scope, rebindDelayMs = 10L)
        try {
            warmup.ensureWarm()
            warmup.ensureWarm()
            verify(exactly = 1) { context.bindService(any(), any(), Context.BIND_AUTO_CREATE) }

            connectionSlot.captured.onServiceConnected(null, mockk<IBinder>(relaxed = true))
            warmup.ensureWarm()
            verify(exactly = 1) { context.bindService(any(), any(), Context.BIND_AUTO_CREATE) }

            connectionSlot.captured.onServiceDisconnected(null)
            assertTrue(boundTwice.await(3, TimeUnit.SECONDS))
            verify(exactly = 1) { context.unbindService(connectionSlot.captured) }
            verify(exactly = 2) { context.bindService(any(), any(), Context.BIND_AUTO_CREATE) }
        } finally {
            scope.cancel()
        }
    }
}
