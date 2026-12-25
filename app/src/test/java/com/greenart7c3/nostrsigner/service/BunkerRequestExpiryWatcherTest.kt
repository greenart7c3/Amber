package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BunkerRequestExpiryWatcherTest {
    private fun request(id: String, expiresAt: Long?): AmberBunkerRequest {
        val bunkerRequest = mockk<BunkerRequest>(relaxed = true) {
            every { this@mockk.id } returns id
            every { this@mockk.method } returns "sign_event"
        }
        return AmberBunkerRequest(
            request = bunkerRequest,
            localKey = "clientKey",
            relays = emptyList(),
            currentAccount = "npub1test",
            nostrConnectSecret = "",
            closeApplication = true,
            name = "TestApp",
            signedEvent = null,
            encryptedData = null,
            encryptionType = EncryptionType.NIP44,
            isNostrConnectUri = expiresAt == null,
            expiresAt = expiresAt,
        )
    }

    @Test
    fun `empty queue and non-expiring requests schedule zero prunes`() = runTest {
        val queue = MutableStateFlow<List<AmberBunkerRequest>>(emptyList())
        val prunes = mutableListOf<Long>()
        val baseSeconds = 1_800_000_000L

        val job = watchBunkerRequestExpiry(
            scope = this,
            state = queue,
            nowProvider = { baseSeconds + testScheduler.currentTime / 1_000L },
        ) { prunes += it }

        advanceTimeBy(300_000L)
        runCurrent()
        assertTrue(prunes.isEmpty())

        queue.value = listOf(request("nc-1", expiresAt = null))
        advanceTimeBy(600_000L)
        runCurrent()
        assertTrue(prunes.isEmpty())

        job.cancel()
    }

    @Test
    fun `expiring requests prune sequentially in order of earliest expiry`() = runTest {
        val baseSeconds = 1_800_000_000L
        val first = request("req-1", expiresAt = baseSeconds + 15L)
        val second = request("req-2", expiresAt = baseSeconds + 45L)
        val nonExpiring = request("nc-1", expiresAt = null)
        val queue = MutableStateFlow(listOf(second, nonExpiring, first))
        val prunes = mutableListOf<Long>()

        val job = watchBunkerRequestExpiry(
            scope = this,
            state = queue,
            nowProvider = { baseSeconds + testScheduler.currentTime / 1_000L },
            maxSleepMillis = 10_000L,
        ) { now ->
            prunes += now
            queue.value = queue.value.filterNot { it.isExpired(now) }
        }

        advanceTimeBy(14_000L)
        runCurrent()
        assertTrue(prunes.isEmpty())
        assertEquals(3, queue.value.size)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(listOf(baseSeconds + 15L), prunes)
        assertEquals(listOf("req-2", "nc-1"), queue.value.map { it.request.id })

        advanceTimeBy(29_000L)
        runCurrent()
        assertEquals(listOf(baseSeconds + 15L), prunes)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(listOf(baseSeconds + 15L, baseSeconds + 45L), prunes)
        assertEquals(listOf("nc-1"), queue.value.map { it.request.id })

        job.cancel()
    }

    @Test
    fun `backward clock shift re-waits without busy-looping and prunes at real deadline`() = runTest {
        val baseSeconds = 1_800_000_000L
        var clockOffsetSeconds = 0L
        val req = request("req-clock", expiresAt = baseSeconds + 20L)
        val queue = MutableStateFlow(listOf(req))
        val prunes = mutableListOf<Long>()

        val job = watchBunkerRequestExpiry(
            scope = this,
            state = queue,
            nowProvider = { baseSeconds + testScheduler.currentTime / 1_000L + clockOffsetSeconds },
            maxSleepMillis = 10_000L,
        ) { now ->
            prunes += now
            queue.value = queue.value.filterNot { it.isExpired(now) }
        }

        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue(prunes.isEmpty())

        clockOffsetSeconds = -30L
        advanceTimeBy(39_000L)
        runCurrent()
        assertTrue(prunes.isEmpty())
        assertEquals(1, queue.value.size)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(listOf(baseSeconds + 20L), prunes)
        assertTrue(queue.value.isEmpty())

        job.cancel()
    }
}
