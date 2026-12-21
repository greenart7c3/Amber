package com.greenart7c3.nostrsigner

import java.security.ProviderException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.AEADBadTagException
import javax.crypto.IllegalBlockSizeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureCryptoHelperRetryTest {
    private class KeystoreInvalidOperationHandle : Exception()

    private val isPrunedCause: (Throwable) -> Boolean = { it is KeystoreInvalidOperationHandle }

    private fun prunedOperation(): IllegalBlockSizeException = IllegalBlockSizeException().apply {
        initCause(KeystoreInvalidOperationHandle())
    }

    private fun retry(block: () -> String): String = SecureCryptoHelper.retryPrunedOperation(
        isPruned = { it.isPrunedKeystoreOperation(isExpiredKeystoreError = isPrunedCause) },
        block = block,
    )

    @Test
    fun `a pruned operation is retried until it succeeds`() {
        var attempts = 0
        val result = retry {
            attempts++
            if (attempts < 2) throw prunedOperation()
            "plaintext"
        }

        assertEquals("plaintext", result)
        assertEquals(2, attempts)
    }

    @Test
    fun `a pruned operation that keeps failing is rethrown after three attempts`() {
        var attempts = 0
        val failure = runCatching {
            retry {
                attempts++
                throw prunedOperation()
            }
        }.exceptionOrNull()

        assertEquals(3, attempts)
        assertTrue(failure is IllegalBlockSizeException)
        assertTrue(failure?.cause is KeystoreInvalidOperationHandle)
    }

    @Test
    fun `a wrong key tag is not retried`() {
        var attempts = 0
        val failure = runCatching {
            retry {
                attempts++
                throw AEADBadTagException("tag mismatch")
            }
        }.exceptionOrNull()

        assertEquals(1, attempts)
        assertTrue(failure is AEADBadTagException)
    }

    @Test
    fun `the default classifier does not retry a block size failure without the keystore's own cause`() {
        var attempts = 0
        val failure = runCatching {
            SecureCryptoHelper.retryPrunedOperation<Unit> {
                attempts++
                throw IllegalBlockSizeException("block size mismatch")
            }
        }.exceptionOrNull()

        assertEquals(1, attempts)
        assertTrue(failure is IllegalBlockSizeException)
        assertNull(failure?.cause)
    }

    @Test
    fun `a wrapped failure without a keystore cause is not retried`() {
        var attempts = 0
        val failure = runCatching {
            retry {
                attempts++
                throw ProviderException("keystore failed")
            }
        }.exceptionOrNull()

        assertEquals(1, attempts)
        assertTrue(failure is ProviderException)
    }

    @Test
    fun `withKeystoreLock allows at most one concurrent cipher operation`() {
        val workers = 16
        val start = CountDownLatch(1)
        val done = CountDownLatch(workers)
        val active = AtomicInteger(0)
        val peakActive = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(workers)
        try {
            repeat(workers) {
                pool.execute {
                    start.await()
                    SecureCryptoHelper.withKeystoreLock {
                        val current = active.incrementAndGet()
                        peakActive.accumulateAndGet(current, ::maxOf)
                        Thread.sleep(5)
                        active.decrementAndGet()
                    }
                    done.countDown()
                }
            }
            start.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertEquals(1, peakActive.get())
        } finally {
            pool.shutdownNow()
        }
    }
}
