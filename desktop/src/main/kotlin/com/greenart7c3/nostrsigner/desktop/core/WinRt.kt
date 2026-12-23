package com.greenart7c3.nostrsigner.desktop.core

import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.lang.ref.Reference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@Suppress("NoComments")
internal object WinRt {
    const val IID_UNKNOWN = "{00000000-0000-0000-C000-000000000046}"

    const val IID_AGILE_OBJECT = "{94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90}"
    const val IID_ASYNC_INFO = "{00000036-0000-0000-C000-000000000046}"

    const val S_OK = 0
    const val S_FALSE = 1
    const val RPC_E_CHANGED_MODE = 0x80010106.toInt()
    const val E_NOINTERFACE = 0x80004002.toInt()
    const val RO_INIT_MULTITHREADED = 1

    // IInspectable uses vtable slots 0..5; IAsyncInfo::Cancel is slot 9.
    private const val ASYNC_INFO_CANCEL = 9

    @Suppress("FunctionName")
    interface Combase : StdCallLibrary {
        fun RoInitialize(type: Int): Int

        fun WindowsCreateString(source: WString, length: Int, string: PointerByReference): Int

        fun WindowsDeleteString(string: Pointer?): Int

        fun WindowsGetStringRawBuffer(string: Pointer?, length: IntByReference?): Pointer?

        fun RoGetActivationFactory(classId: Pointer?, iid: Guid.REFIID, factory: PointerByReference): Int

        fun RoActivateInstance(classId: Pointer?, instance: PointerByReference): Int
    }

    private val defaultCombase: Combase by lazy { Native.load("combase", Combase::class.java) }

    internal var combaseOverride: Combase? = null
    internal var wrapCom: (Pointer) -> Com = ::Com
    internal var readWideStringOverride: ((Pointer) -> String)? = null

    val combase: Combase get() = combaseOverride ?: defaultCombase

    internal fun resetForTest() {
        combaseOverride = null
        wrapCom = ::Com
        readWideStringOverride = null
    }

    internal val liveHandlers: MutableSet<WinRtCompletedHandler> = ConcurrentHashMap.newKeySet()

    open class Com(pointer: Pointer) : Unknown(pointer) {
        open fun call(slot: Int, vararg args: Any?): Int = _invokeNativeInt(slot, arrayOf(pointer, *args))

        open fun query(iid: String): Com {
            val out = PointerByReference()
            val iidObj = Guid.IID(iid)
            val hr = QueryInterface(Guid.REFIID(iidObj), out).toInt()
            Reference.reachabilityFence(iidObj)
            checkHresult(hr, "QueryInterface $iid")
            return wrapCom(out.value)
        }

        open fun releaseCom() {
            Release()
        }
    }

    fun checkHresult(hresult: Int, what: String) {
        if (hresult < 0) throw IllegalStateException("$what failed: 0x${Integer.toHexString(hresult)}")
    }

    fun ensureRoInitialized() {
        val hr = combase.RoInitialize(RO_INIT_MULTITHREADED)
        // S_FALSE (already MTA) and RPC_E_CHANGED_MODE (thread already has an STA) are non-fatal.
        if (hr != S_OK && hr != S_FALSE && hr != RPC_E_CHANGED_MODE) {
            checkHresult(hr, "RoInitialize")
        }
    }

    fun <T> withHString(text: String, block: (Pointer?) -> T): T {
        val out = PointerByReference()
        checkHresult(combase.WindowsCreateString(WString(text), text.length, out), "WindowsCreateString")
        return try {
            block(out.value)
        } finally {
            combase.WindowsDeleteString(out.value)
        }
    }

    fun readAndDeleteHString(hstring: Pointer?): String = try {
        combase.WindowsGetStringRawBuffer(hstring, null)?.let { ptr ->
            readWideStringOverride?.invoke(ptr) ?: ptr.getWideString(0)
        }.orEmpty()
    } finally {
        combase.WindowsDeleteString(hstring)
    }

    fun activationFactory(className: String, iid: String): Com = withHString(className) { name ->
        val out = PointerByReference()
        val iidObj = Guid.IID(iid)
        val hr = combase.RoGetActivationFactory(name, Guid.REFIID(iidObj), out)
        Reference.reachabilityFence(iidObj)
        checkHresult(hr, "RoGetActivationFactory $className")
        wrapCom(out.value)
    }

    fun activateInstance(className: String): Com = withHString(className) { name ->
        val out = PointerByReference()
        checkHresult(combase.RoActivateInstance(name, out), "RoActivateInstance $className")
        wrapCom(out.value)
    }

    fun cancelAsyncInfo(op: Com) {
        try {
            val asyncInfo = op.query(IID_ASYNC_INFO)
            try {
                asyncInfo.call(ASYNC_INFO_CANCEL)
            } finally {
                asyncInfo.releaseCom()
            }
        } catch (e: Throwable) {
            AmberLogger.d("WinRt", "IAsyncInfo::Cancel failed: ${e.message}")
        }
    }
}

@Suppress("NoComments")
internal class WinRtCompletedHandler(handlerIid: String) {
    private fun interface QueryInterface : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer?, iid: Pointer?, out: Pointer?): Int
    }

    private fun interface RefCount : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer?): Int
    }

    private fun interface Invoke : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer?, asyncOp: Pointer?, status: Int): Int
    }

    private val accepted = setOf(WinRt.IID_UNKNOWN, WinRt.IID_AGILE_OBJECT, handlerIid.uppercase())
    private val refCount = AtomicInteger(1)
    private val released = CountDownLatch(1)
    private val completed = CountDownLatch(1)
    private val disposed = AtomicBoolean(false)

    @Volatile
    private var completedStatus: Int = -1

    private val self = Memory(Native.POINTER_SIZE.toLong())
    private val vtable = Memory(4L * Native.POINTER_SIZE)

    private val queryInterface = QueryInterface { _, iid, out ->
        val asked = iid?.let { Guid.GUID(it).toGuidString().uppercase() }
        if (asked in accepted) {
            addRef()
            out?.setPointer(0, self)
            WinRt.S_OK
        } else {
            out?.setPointer(0, Pointer.NULL)
            WinRt.E_NOINTERFACE
        }
    }
    private val comAddRef = RefCount { addRef() }
    private val comRelease = RefCount { releaseRef() }
    private val invoke = Invoke { _, _, status ->
        completedStatus = status
        completed.countDown()
        WinRt.S_OK
    }

    val pointer: Pointer get() = self

    val isDisposed: Boolean get() = disposed.get()

    init {
        if (AutoStart.isWindows && WinRt.combaseOverride == null) {
            vtable.setPointer(0L, CallbackReference.getFunctionPointer(queryInterface))
            vtable.setPointer(1L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(comAddRef))
            vtable.setPointer(2L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(comRelease))
            vtable.setPointer(3L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(invoke))
            self.setPointer(0, vtable)
        }
        // Pin until COM refCount reaches zero so GC cannot free native memory while Windows holds it.
        WinRt.liveHandlers.add(this)
    }

    internal fun queryInterfaceForTest(iid: Pointer?, out: Pointer?): Int = queryInterface.invoke(self, iid, out)

    internal fun comAddRefForTest(): Int = comAddRef.invoke(self)

    internal fun comReleaseForTest(): Int = comRelease.invoke(self)

    internal fun invokeForTest(status: Int): Int = invoke.invoke(self, null, status)

    fun addRef(): Int = refCount.incrementAndGet()

    fun releaseRef(): Int {
        val remaining = refCount.decrementAndGet()
        if (remaining <= 0) {
            WinRt.liveHandlers.remove(this)
            if (disposed.compareAndSet(false, true)) {
                self.close()
                vtable.close()
            }
            released.countDown()
        }
        return remaining.coerceAtLeast(0)
    }

    fun awaitCompletion(timeoutSeconds: Long): Int? {
        val finished = completed.await(timeoutSeconds, TimeUnit.SECONDS)
        return if (finished) completedStatus else null
    }

    fun releaseSelfAndWait(timeoutSeconds: Long) {
        releaseRef()
        released.await(timeoutSeconds, TimeUnit.SECONDS)
    }
}
