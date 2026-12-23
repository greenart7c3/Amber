package com.greenart7c3.nostrsigner.desktop.core

import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Guid
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.lang.ref.Reference
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class WindowsHelloAvailability {
    AVAILABLE,
    NOT_CONFIGURED,
    UNAVAILABLE,
}

enum class WindowsHelloResult {
    VERIFIED,
    CANCELED,
    UNAVAILABLE,
    FAILED,
}

internal enum class HelloKeyPresence {
    PRESENT,
    MISSING,
    UNKNOWN,
}

internal sealed class HelloKeyOpResult<out T> {
    data class Success<T>(val value: T) : HelloKeyOpResult<T>()

    data object Canceled : HelloKeyOpResult<Nothing>()

    data object KeyMissing : HelloKeyOpResult<Nothing>()

    data object Unavailable : HelloKeyOpResult<Nothing>()

    data object Failed : HelloKeyOpResult<Nothing>()
}

internal interface WindowsHelloClient {
    fun isSupportedPlatform(): Boolean

    fun checkAvailability(): WindowsHelloAvailability

    fun verify(reason: String): WindowsHelloResult

    fun createAndWrapKey(keyId: String, secret: ByteArray, reason: String): HelloKeyOpResult<ByteArray>

    fun wrapWithExistingKey(keyId: String, secret: ByteArray): HelloKeyOpResult<ByteArray>

    fun unwrapKey(keyId: String, wrapped: ByteArray, reason: String): HelloKeyOpResult<ByteArray>

    fun checkKeyPresence(keyId: String): HelloKeyPresence

    fun deleteKey(keyId: String): Boolean
}

object WindowsHello {
    @Volatile
    internal var client: WindowsHelloClient = NativeWindowsHelloClient

    @Volatile
    internal var windowHandleProvider: () -> Pointer? = { null }

    fun isSupportedPlatform(): Boolean = client.isSupportedPlatform()

    fun checkAvailability(): WindowsHelloAvailability = client.checkAvailability()

    fun isAvailable(): Boolean = checkAvailability() == WindowsHelloAvailability.AVAILABLE

    fun verify(reason: String): WindowsHelloResult = client.verify(reason)

    internal fun createAndWrapKey(keyId: String, secret: ByteArray, reason: String): HelloKeyOpResult<ByteArray> = client.createAndWrapKey(keyId, secret, reason)

    internal fun wrapWithExistingKey(keyId: String, secret: ByteArray): HelloKeyOpResult<ByteArray> = client.wrapWithExistingKey(keyId, secret)

    internal fun unwrapKey(keyId: String, wrapped: ByteArray, reason: String): HelloKeyOpResult<ByteArray> = client.unwrapKey(keyId, wrapped, reason)

    internal fun checkKeyPresence(keyId: String): HelloKeyPresence = client.checkKeyPresence(keyId)

    internal fun deleteKey(keyId: String): Boolean = client.deleteKey(keyId)
}

@Suppress("NoComments")
internal object NativeWindowsHelloClient : WindowsHelloClient {
    internal const val RUNTIME_CLASS = "Windows.Security.Credentials.UI.UserConsentVerifier"
    internal const val IID_VERIFIER_STATICS = "{AF4F3F91-564C-4DDC-B8B5-973447627C65}"
    internal const val IID_VERIFIER_INTEROP = "{39E050C3-4E74-441A-8DC0-B81104DF949C}"
    internal const val IID_OP_RESULT = "{FD596FFD-2318-558F-9DBE-D21DF43764A5}"
    internal const val IID_HANDLER_RESULT = "{0CFFC6C9-4C2B-5CD4-B38C-7B8DF3FF5AFB}"
    internal const val IID_OP_AVAILABILITY = "{DDD384F3-D818-5D83-AB4B-32119C28587C}"
    internal const val IID_HANDLER_AVAILABILITY = "{28988174-ACE2-5C15-A0DF-580A26D94294}"

    // IInspectable takes slots 0..5; interface methods start at 6.
    private const val STATICS_CHECK_AVAILABILITY_ASYNC = 6
    private const val STATICS_REQUEST_VERIFICATION_ASYNC = 7
    private const val INTEROP_REQUEST_VERIFICATION_FOR_WINDOW_ASYNC = 6
    private const val ASYNC_OP_PUT_COMPLETED = 6
    private const val ASYNC_OP_GET_RESULTS = 8

    private const val ASYNC_STATUS_COMPLETED = 1
    private const val ASYNC_STATUS_CANCELED = 2

    private const val AVAILABILITY_TIMEOUT_SECONDS = 10L
    private const val VERIFY_TIMEOUT_SECONDS = 120L
    private const val RELEASE_TIMEOUT_SECONDS = 2L
    private const val WORKER_JOIN_GRACE_SECONDS = 5L

    private const val AVAILABILITY_AVAILABLE = 0
    private const val AVAILABILITY_NOT_CONFIGURED = 2

    private const val RESULT_VERIFIED = 0
    private const val RESULT_DEVICE_NOT_PRESENT = 1
    private const val RESULT_NOT_CONFIGURED = 2
    private const val RESULT_DISABLED_BY_POLICY = 3
    private const val RESULT_CANCELED = 6

    private val winrtPinterfaceNamespace = UUID.fromString("11f47ad5-7b73-42c0-abae-878b1e16adee")

    private val availabilityWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "amber-hello-availability").apply { isDaemon = true }
    }
    private val promptWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "amber-hello-prompt").apply { isDaemon = true }
    }

    internal var availabilityTimeoutSeconds: Long = AVAILABILITY_TIMEOUT_SECONDS
    internal var verifyTimeoutSeconds: Long = VERIFY_TIMEOUT_SECONDS
    internal var releaseTimeoutSeconds: Long = RELEASE_TIMEOUT_SECONDS

    override fun isSupportedPlatform(): Boolean = AutoStart.isWindows

    override fun checkAvailability(): WindowsHelloAvailability {
        if (!isSupportedPlatform()) return WindowsHelloAvailability.UNAVAILABLE
        return try {
            runOnExecutor(availabilityWorker, availabilityTimeoutSeconds + WORKER_JOIN_GRACE_SECONDS) {
                WinRt.ensureRoInitialized()
                val statics = WinRt.activationFactory(RUNTIME_CLASS, IID_VERIFIER_STATICS)
                val opOut = PointerByReference()
                try {
                    WinRt.checkHresult(statics.call(STATICS_CHECK_AVAILABILITY_ASYNC, opOut), "CheckAvailabilityAsync")
                } finally {
                    statics.releaseCom()
                }
                val op = WinRt.wrapCom(opOut.value)
                val code = awaitIntResult(op, IID_HANDLER_AVAILABILITY, availabilityTimeoutSeconds)
                val winRtAvailability = code?.let(::mapAvailability) ?: WindowsHelloAvailability.UNAVAILABLE
                if (winRtAvailability == WindowsHelloAvailability.AVAILABLE && !WindowsHelloNgc.isProvisioned()) {
                    WindowsHelloAvailability.UNAVAILABLE
                } else {
                    winRtAvailability
                }
            }
        } catch (e: Throwable) {
            AmberLogger.d("WindowsHello", "checkAvailability failed: ${e.message}")
            WindowsHelloAvailability.UNAVAILABLE
        }
    }

    override fun verify(reason: String): WindowsHelloResult {
        if (!isSupportedPlatform()) return WindowsHelloResult.UNAVAILABLE
        return try {
            val hwnd = amberWindowPointerOrNull()
            runOnExecutor(promptWorker, verifyTimeoutSeconds + WORKER_JOIN_GRACE_SECONDS) {
                WinRt.ensureRoInitialized()
                val op = startVerification(hwnd, reason)
                val code = awaitIntResult(op, IID_HANDLER_RESULT, verifyTimeoutSeconds)
                code?.let(::mapVerificationResult) ?: WindowsHelloResult.FAILED
            }
        } catch (e: Throwable) {
            AmberLogger.d("WindowsHello", "verify failed: ${e.message}")
            WindowsHelloResult.FAILED
        }
    }

    override fun createAndWrapKey(keyId: String, secret: ByteArray, reason: String): HelloKeyOpResult<ByteArray> {
        if (!isSupportedPlatform()) return HelloKeyOpResult.Unavailable
        val hwnd = amberWindowPointerOrNull()
        return try {
            runInteractivePrompt(onAbandoned = { WindowsHelloNgc.deleteKey(keyId) }) {
                WindowsHelloNgc.createAndEncrypt(keyId, secret, hwnd, reason)
            }
        } catch (e: Throwable) {
            AmberLogger.d("WindowsHello", "createAndWrapKey failed: ${e.message}")
            HelloKeyOpResult.Failed
        }
    }

    override fun wrapWithExistingKey(keyId: String, secret: ByteArray): HelloKeyOpResult<ByteArray> {
        if (!isSupportedPlatform()) return HelloKeyOpResult.Unavailable
        return try {
            runOnExecutor(availabilityWorker, AVAILABILITY_TIMEOUT_SECONDS) {
                WindowsHelloNgc.encryptWithExistingKey(keyId, secret)
            }
        } catch (e: Throwable) {
            AmberLogger.d("WindowsHello", "wrapWithExistingKey failed: ${e.message}")
            HelloKeyOpResult.Failed
        }
    }

    override fun unwrapKey(keyId: String, wrapped: ByteArray, reason: String): HelloKeyOpResult<ByteArray> {
        if (!isSupportedPlatform()) return HelloKeyOpResult.Unavailable
        val hwnd = amberWindowPointerOrNull()
        return try {
            runInteractivePrompt(
                onAbandoned = { result ->
                    if (result is HelloKeyOpResult.Success) result.value.fill(0)
                },
            ) {
                WindowsHelloNgc.decrypt(keyId, wrapped, hwnd, reason)
            }
        } catch (e: Throwable) {
            AmberLogger.d("WindowsHello", "unwrapKey failed: ${e.message}")
            HelloKeyOpResult.Failed
        }
    }

    override fun checkKeyPresence(keyId: String): HelloKeyPresence {
        if (!isSupportedPlatform()) return HelloKeyPresence.UNKNOWN
        return try {
            runOnExecutor(availabilityWorker, AVAILABILITY_TIMEOUT_SECONDS) {
                WindowsHelloNgc.checkKeyPresence(keyId)
            }
        } catch (e: Throwable) {
            AmberLogger.d("WindowsHello", "checkKeyPresence failed: ${e.message}")
            HelloKeyPresence.UNKNOWN
        }
    }

    override fun deleteKey(keyId: String): Boolean {
        if (!isSupportedPlatform()) return false
        return try {
            runOnExecutor(availabilityWorker, AVAILABILITY_TIMEOUT_SECONDS) {
                WindowsHelloNgc.deleteKey(keyId)
            }
        } catch (e: Throwable) {
            AmberLogger.d("WindowsHello", "deleteKey failed: ${e.message}")
            false
        }
    }

    internal fun mapAvailability(code: Int): WindowsHelloAvailability = when (code) {
        AVAILABILITY_AVAILABLE -> WindowsHelloAvailability.AVAILABLE
        AVAILABILITY_NOT_CONFIGURED -> WindowsHelloAvailability.NOT_CONFIGURED
        else -> WindowsHelloAvailability.UNAVAILABLE
    }

    internal fun mapVerificationResult(code: Int): WindowsHelloResult = when (code) {
        RESULT_VERIFIED -> WindowsHelloResult.VERIFIED
        RESULT_CANCELED -> WindowsHelloResult.CANCELED
        RESULT_DEVICE_NOT_PRESENT, RESULT_NOT_CONFIGURED, RESULT_DISABLED_BY_POLICY -> WindowsHelloResult.UNAVAILABLE
        else -> WindowsHelloResult.FAILED
    }

    internal fun parameterizedIid(signature: String): String {
        val nsBytes = ByteBuffer.allocate(16)
            .putLong(winrtPinterfaceNamespace.mostSignificantBits)
            .putLong(winrtPinterfaceNamespace.leastSignificantBits)
            .array()
        val digest = MessageDigest.getInstance("SHA-1")
        digest.update(nsBytes)
        digest.update(signature.toByteArray(Charsets.UTF_8))
        val hash = digest.digest()
        hash[6] = ((hash[6].toInt() and 0x0F) or 0x50).toByte()
        hash[8] = ((hash[8].toInt() and 0x3F) or 0x80).toByte()
        val buf = ByteBuffer.wrap(hash, 0, 16)
        val uuid = UUID(buf.getLong(), buf.getLong())
        return "{${uuid.toString().uppercase()}}"
    }

    private fun amberWindowPointerOrNull(): Pointer? = WindowsHello.windowHandleProvider()
        ?.takeIf { it != Pointer.NULL }

    private fun startVerification(hwnd: Pointer?, reason: String): WinRt.Com = WinRt.withHString(reason) { message ->
        if (hwnd != null) {
            try {
                return@withHString startVerificationForWindow(hwnd, message)
            } catch (e: Throwable) {
                AmberLogger.d("WindowsHello", "RequestVerificationForWindowAsync failed, falling back: ${e.message}")
            }
        }
        val opOut = PointerByReference()
        val statics = WinRt.activationFactory(RUNTIME_CLASS, IID_VERIFIER_STATICS)
        try {
            WinRt.checkHresult(statics.call(STATICS_REQUEST_VERIFICATION_ASYNC, message, opOut), "RequestVerificationAsync")
        } finally {
            statics.releaseCom()
        }
        WinRt.wrapCom(opOut.value)
    }

    private fun startVerificationForWindow(hwnd: Pointer, message: Pointer?): WinRt.Com {
        val opOut = PointerByReference()
        val interop = WinRt.activationFactory(RUNTIME_CLASS, IID_VERIFIER_INTEROP)
        val opIid = Guid.IID(IID_OP_RESULT)
        try {
            val hr = interop.call(
                INTEROP_REQUEST_VERIFICATION_FOR_WINDOW_ASYNC,
                hwnd,
                message,
                Guid.REFIID(opIid),
                opOut,
            )
            Reference.reachabilityFence(opIid)
            WinRt.checkHresult(hr, "RequestVerificationForWindowAsync")
        } finally {
            interop.releaseCom()
        }
        return WinRt.wrapCom(opOut.value)
    }

    private fun awaitIntResult(op: WinRt.Com, handlerIid: String, timeoutSeconds: Long): Int? {
        val handler = WinRtCompletedHandler(handlerIid)
        return try {
            WinRt.checkHresult(op.call(ASYNC_OP_PUT_COMPLETED, handler.pointer), "put_Completed")
            val status = handler.awaitCompletion(timeoutSeconds)
            when (status) {
                ASYNC_STATUS_COMPLETED -> {
                    val result = IntByReference()
                    WinRt.checkHresult(op.call(ASYNC_OP_GET_RESULTS, result), "GetResults")
                    result.value
                }
                ASYNC_STATUS_CANCELED -> RESULT_CANCELED
                else -> {
                    WinRt.cancelAsyncInfo(op)
                    null
                }
            }
        } finally {
            op.releaseCom()
            handler.releaseSelfAndWait(releaseTimeoutSeconds)
        }
    }

    private fun <T> runOnExecutor(executor: ExecutorService, timeoutSeconds: Long, block: () -> T): T {
        val future = executor.submit(Callable { block() })
        return try {
            future.get(timeoutSeconds, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } catch (e: Exception) {
            future.cancel(true)
            if (e is InterruptedException) Thread.currentThread().interrupt()
            throw e
        }
    }

    private fun <T> runInteractivePrompt(onAbandoned: (T) -> Unit, block: () -> T): T {
        val abandoned = AtomicBoolean(false)
        val future = CompletableFuture.supplyAsync(
            {
                val result = block()
                if (abandoned.get()) onAbandoned(result)
                result
            },
            promptWorker,
        )
        return try {
            future.get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } catch (e: InterruptedException) {
            abandoned.set(true)
            if (future.isDone && !future.isCompletedExceptionally) {
                runCatching { future.getNow(null)?.let(onAbandoned) }
            }
            Thread.currentThread().interrupt()
            throw e
        }
    }
}
