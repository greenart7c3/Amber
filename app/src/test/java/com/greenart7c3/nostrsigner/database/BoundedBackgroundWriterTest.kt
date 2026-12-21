package com.greenart7c3.nostrsigner.database

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedBackgroundWriterTest {
    @Test
    fun `drops launches past maxPending and reclaims capacity when tasks finish`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val writer = BoundedBackgroundWriter(maxPending = 3)
            val gate = CompletableDeferred<Unit>()
            val started = AtomicInteger(0)
            val finished = AtomicInteger(0)

            assertTrue(
                writer.launchIfCapacity(scope) {
                    started.incrementAndGet()
                    gate.await()
                    finished.incrementAndGet()
                },
            )
            assertTrue(
                writer.launchIfCapacity(scope) {
                    started.incrementAndGet()
                    gate.await()
                    finished.incrementAndGet()
                },
            )
            assertTrue(
                writer.launchIfCapacity(scope) {
                    started.incrementAndGet()
                    gate.await()
                    finished.incrementAndGet()
                },
            )
            assertFalse(writer.launchIfCapacity(scope) { started.incrementAndGet() })

            withTimeout(5_000) {
                while (started.get() < 3) delay(5)
            }
            gate.complete(Unit)
            withTimeout(5_000) {
                while (finished.get() < 3) delay(5)
            }
            delay(20)

            val afterRelease = CompletableDeferred<Unit>()
            assertTrue(writer.launchIfCapacity(scope) { afterRelease.complete(Unit) })
            withTimeout(5_000) { afterRelease.await() }
            assertEquals(3, finished.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `reclaims capacity when a launched task fails`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val writer = BoundedBackgroundWriter(maxPending = 1)
            assertTrue(writer.launchIfCapacity(scope) { throw IllegalStateException("boom") })
            val recovered = CompletableDeferred<Unit>()
            assertTrue(writer.launchIfCapacity(scope) { recovered.complete(Unit) })
            recovered.await()
        } finally {
            scope.cancel()
        }
    }
}
