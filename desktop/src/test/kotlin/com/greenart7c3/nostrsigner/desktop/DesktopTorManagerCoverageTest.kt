package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.TorManager
import com.greenart7c3.nostrsigner.desktop.core.TorNativeBridge
import com.greenart7c3.nostrsigner.desktop.core.TorStatus
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DesktopTorManagerCoverageTest {
    private lateinit var tempDir: File
    private lateinit var scope: CoroutineScope

    private class FakeTorBridge(
        var initResult: Int = 0,
        var bindResults: ArrayDeque<Int> = ArrayDeque(listOf(0)),
        var bootstrappedOnCall: Int = 1,
        var progressPermille: Int = 450,
        var throwOnInit: Throwable? = null,
        var throwOnBootstrap: Throwable? = null,
        var throwOnDestroy: Throwable? = null,
    ) : TorNativeBridge {
        val initCalls = AtomicInteger()
        val bindCalls = AtomicInteger()
        val bootstrapChecks = AtomicInteger()
        val stopProxyCalls = AtomicInteger()
        val destroyCalls = AtomicInteger()
        var lastCallback: ((String) -> Unit)? = null

        override fun setLogCallback(callback: (String) -> Unit) {
            lastCallback = callback
            callback("arti test log")
        }

        override fun getVersion(): String = "arti-test-1.0"

        override fun initialize(dataDir: String): Int {
            initCalls.incrementAndGet()
            throwOnInit?.let { throw it }
            return initResult
        }

        override fun startSocksProxy(port: Int, username: String, password: String): Int {
            bindCalls.incrementAndGet()
            return if (bindResults.isNotEmpty()) bindResults.removeFirst() else -1
        }

        override fun isBootstrapped(): Int {
            val call = bootstrapChecks.incrementAndGet()
            throwOnBootstrap?.let { throw it }
            return if (call >= bootstrappedOnCall) 1 else 0
        }

        override fun bootstrapProgressPermille(): Int = progressPermille

        override fun stopSocksProxy() {
            stopProxyCalls.incrementAndGet()
        }

        override fun destroy() {
            destroyCalls.incrementAndGet()
            throwOnDestroy?.let { throw it }
        }
    }

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("amber-tor-test").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        TorManager.resetForTest()
        TorManager.dataDirProvider = { tempDir }
        TorManager.bootstrapPollMs = 5L
        TorManager.bootstrapTimeoutMs = 500L
    }

    @After
    fun tearDown() {
        scope.cancel()
        TorManager.resetForTest()
        tempDir.deleteRecursively()
    }

    @Test
    fun startBootstrapsThroughProgressToConnectedAndIgnoresDuplicateStart() = runBlocking {
        val bridge = FakeTorBridge(
            bindResults = ArrayDeque(listOf(-1, 0)),
            bootstrappedOnCall = 3,
            progressPermille = 550,
        )
        TorManager.nativeBridge = bridge

        TorManager.start(scope)
        withTimeout(2_000) { TorManager.status.first { it == TorStatus.Connected } }

        assertTrue(TorManager.isRunning.value)
        assertTrue(TorManager.socksPort.value > 0)
        assertEquals(2, bridge.bindCalls.get())
        assertTrue(bridge.bootstrapChecks.get() >= 3)

        TorManager.start(scope)
        assertEquals(1, bridge.initCalls.get())
    }

    @Test
    fun startFailsWhenArtiInitializeReturnsNonZero() = runBlocking {
        val bridge = FakeTorBridge(initResult = -42)
        TorManager.nativeBridge = bridge

        TorManager.start(scope)
        val failed = withTimeout(2_000) { TorManager.status.first { it is TorStatus.Failed } } as TorStatus.Failed

        assertTrue(failed.message.orEmpty().contains("-42"))
        assertFalse(TorManager.isRunning.value)
        assertEquals(0, TorManager.socksPort.value)
        assertEquals(1, bridge.destroyCalls.get())
    }

    @Test
    fun startFailsWhenAllSocksBindAttemptsFail() = runBlocking {
        val bridge = FakeTorBridge(bindResults = ArrayDeque(listOf(-1, -1, -1, -1, -1)))
        TorManager.nativeBridge = bridge

        TorManager.start(scope)
        val failed = withTimeout(2_000) { TorManager.status.first { it is TorStatus.Failed } } as TorStatus.Failed

        assertTrue(failed.message.orEmpty().contains("SOCKS"))
        assertEquals(5, bridge.bindCalls.get())
        assertEquals(0, TorManager.socksPort.value)
        assertEquals(1, bridge.destroyCalls.get())
    }

    @Test
    fun startFailsWhenNativeCallThrows() = runBlocking {
        val bridge = FakeTorBridge(throwOnInit = IllegalStateException("native crash"))
        TorManager.nativeBridge = bridge

        TorManager.start(scope)
        val failed = withTimeout(2_000) { TorManager.status.first { it is TorStatus.Failed } } as TorStatus.Failed

        assertEquals("native crash", failed.message)
        assertFalse(TorManager.isRunning.value)
    }

    @Test
    fun bootstrapTimeoutTransitionsToFailedAndClearsState() = runBlocking {
        val bridge = FakeTorBridge(bootstrappedOnCall = Int.MAX_VALUE, progressPermille = 1200)
        TorManager.nativeBridge = bridge
        TorManager.bootstrapPollMs = 5L
        TorManager.bootstrapTimeoutMs = 30L

        TorManager.start(scope)
        val failed = withTimeout(2_000) { TorManager.status.first { it is TorStatus.Failed } } as TorStatus.Failed

        assertTrue(failed.message.orEmpty().contains("timed out"))
        assertFalse(TorManager.isRunning.value)
        assertEquals(0, TorManager.socksPort.value)
    }

    @Test
    fun bootstrapExceptionTransitionsToFailed() = runBlocking {
        val bridge = FakeTorBridge(throwOnBootstrap = RuntimeException("poll boom"))
        TorManager.nativeBridge = bridge

        TorManager.start(scope)
        val failed = withTimeout(2_000) { TorManager.status.first { it is TorStatus.Failed } } as TorStatus.Failed

        assertEquals("poll boom", failed.message)
        assertFalse(TorManager.isRunning.value)
    }

    @Test
    fun stopRestartAndShutdownManageNativeLifecycleEvenWhenDestroyThrows() = runBlocking {
        val bridge = FakeTorBridge(
            bindResults = ArrayDeque(listOf(0, 0)),
            throwOnDestroy = IllegalStateException("destroy boom"),
        )
        TorManager.nativeBridge = bridge

        TorManager.shutdown()
        assertEquals(0, bridge.stopProxyCalls.get())

        TorManager.start(scope)
        withTimeout(2_000) { TorManager.status.first { it == TorStatus.Connected } }

        TorManager.restart(scope)
        withTimeout(2_000) {
            while (bridge.initCalls.get() < 2 || TorManager.status.value != TorStatus.Connected) {
                kotlinx.coroutines.delay(5)
            }
        }
        assertTrue(bridge.destroyCalls.get() >= 1)

        TorManager.shutdown()
        assertEquals(1, bridge.stopProxyCalls.get())

        TorManager.stop(scope)
        withTimeout(2_000) { TorManager.status.first { it == TorStatus.Stopped } }
        assertFalse(TorManager.isRunning.value)
        assertEquals(0, TorManager.socksPort.value)
    }
}
