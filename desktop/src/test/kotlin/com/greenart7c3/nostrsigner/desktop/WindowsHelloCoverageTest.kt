package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.AutoStart
import com.greenart7c3.nostrsigner.desktop.core.AutoStartBackend
import com.greenart7c3.nostrsigner.desktop.core.HelloKeyOpResult
import com.greenart7c3.nostrsigner.desktop.core.HelloKeyPresence
import com.greenart7c3.nostrsigner.desktop.core.NativeWindowsHelloClient
import com.greenart7c3.nostrsigner.desktop.core.WinRt
import com.greenart7c3.nostrsigner.desktop.core.WinRtCompletedHandler
import com.greenart7c3.nostrsigner.desktop.core.WindowsHello
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloAvailability
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloClient
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloKeyWrap
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloNgc
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloResult
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WindowsHelloCoverageTest {
    private var previousClient: WindowsHelloClient = NativeWindowsHelloClient

    @Before
    fun setUp() {
        previousClient = WindowsHello.client
        WindowsHello.client = NativeWindowsHelloClient
        WindowsHello.windowHandleProvider = { null }
        AutoStart.resetForTest()
        WinRt.resetForTest()
        WindowsHelloNgc.resetForTest()
        NativeWindowsHelloClient.availabilityTimeoutSeconds = 10L
        NativeWindowsHelloClient.verifyTimeoutSeconds = 120L
        NativeWindowsHelloClient.releaseTimeoutSeconds = 2L
    }

    @After
    fun tearDown() {
        WindowsHello.client = previousClient
        WindowsHello.windowHandleProvider = { null }
        AutoStart.resetForTest()
        WinRt.resetForTest()
        WindowsHelloNgc.resetForTest()
        NativeWindowsHelloClient.availabilityTimeoutSeconds = 10L
        NativeWindowsHelloClient.verifyTimeoutSeconds = 120L
        NativeWindowsHelloClient.releaseTimeoutSeconds = 2L
        WindowsHelloKeyWrap.clear()
    }

    private fun enableWindowsPlatform() {
        AutoStart.backend = AutoStartBackend(isLinux = false, isWindows = true, isMac = false)
    }

    private class FakeNCrypt(
        var openStatus: Int = 0,
        var deleteStatus: Int = 0,
        var finalizeStatus: Int = 0,
        var encryptStatus: Int = 0,
        var decryptStatus: Int = 0,
        var rejectPrimaryCacheType: Boolean = false,
    ) : WindowsHelloNgc.NCrypt {
        val properties = mutableListOf<String>()
        val freed = AtomicInteger()
        val deleted = AtomicInteger()
        private var nextHandle = 0x2000L

        private fun nextPtr(): Pointer = Pointer.createConstant(nextHandle++)

        override fun NCryptOpenStorageProvider(phProvider: PointerByReference, pszProviderName: WString, dwFlags: Int): Int {
            phProvider.value = nextPtr()
            return 0
        }

        override fun NCryptCreatePersistedKey(
            hProvider: Pointer,
            phKey: PointerByReference,
            pszAlgId: WString,
            pszKeyName: WString,
            dwLegacyKeySpec: Int,
            dwFlags: Int,
        ): Int {
            phKey.value = nextPtr()
            return 0
        }

        override fun NCryptOpenKey(hProvider: Pointer, phKey: PointerByReference, pszKeyName: WString, dwLegacyKeySpec: Int, dwFlags: Int): Int {
            if (openStatus == 0) phKey.value = nextPtr()
            return openStatus
        }

        override fun NCryptSetProperty(hObject: Pointer, pszProperty: WString, pbInput: ByteArray, cbInput: Int, dwFlags: Int): Int {
            val name = pszProperty.toString()
            properties += name
            if (rejectPrimaryCacheType && name == "NgcCacheType") return -1
            return 0
        }

        override fun NCryptFinalizeKey(hKey: Pointer, dwFlags: Int): Int = finalizeStatus

        override fun NCryptEncrypt(
            hKey: Pointer,
            pbInput: ByteArray,
            cbInput: Int,
            pPaddingInfo: Pointer?,
            pbOutput: ByteArray?,
            cbOutput: Int,
            pcbResult: IntByReference,
            dwFlags: Int,
        ): Int {
            if (encryptStatus != 0) return encryptStatus
            pcbResult.value = cbInput
            if (pbOutput != null) {
                for (i in 0 until cbInput) pbOutput[i] = (pbInput[i].toInt() xor 0x5A).toByte()
            }
            return 0
        }

        override fun NCryptDecrypt(
            hKey: Pointer,
            pbInput: ByteArray,
            cbInput: Int,
            pPaddingInfo: Pointer?,
            pbOutput: ByteArray?,
            cbOutput: Int,
            pcbResult: IntByReference,
            dwFlags: Int,
        ): Int {
            if (decryptStatus != 0) return decryptStatus
            pcbResult.value = cbInput
            if (pbOutput != null) {
                for (i in 0 until cbInput) pbOutput[i] = (pbInput[i].toInt() xor 0x5A).toByte()
            }
            return 0
        }

        override fun NCryptDeleteKey(hKey: Pointer, dwFlags: Int): Int {
            deleted.incrementAndGet()
            return deleteStatus
        }

        override fun NCryptFreeObject(hObject: Pointer): Int {
            freed.incrementAndGet()
            return 0
        }
    }

    private class FakeCombase(
        var roInitHr: Int = WinRt.S_OK,
        var activationHr: Int = WinRt.S_OK,
        var activateInstanceHr: Int = WinRt.S_OK,
    ) : WinRt.Combase {
        private var nextPtr = 0x3000L
        val hstrings = mutableMapOf<Pointer, String>()
        val deletedStrings = AtomicInteger()

        private fun ptr(): Pointer = Pointer.createConstant(nextPtr++)

        override fun RoInitialize(type: Int): Int = roInitHr

        override fun WindowsCreateString(source: WString, length: Int, string: PointerByReference): Int {
            val p = ptr()
            hstrings[p] = source.toString()
            string.value = p
            return WinRt.S_OK
        }

        override fun WindowsDeleteString(string: Pointer?): Int {
            if (string != null) {
                hstrings.remove(string)
                deletedStrings.incrementAndGet()
            }
            return WinRt.S_OK
        }

        override fun WindowsGetStringRawBuffer(string: Pointer?, length: IntByReference?): Pointer? = string

        override fun RoGetActivationFactory(classId: Pointer?, iid: Guid.REFIID, factory: PointerByReference): Int {
            factory.value = ptr()
            return activationHr
        }

        override fun RoActivateInstance(classId: Pointer?, instance: PointerByReference): Int {
            instance.value = ptr()
            return activateInstanceHr
        }
    }

    private class FakeWinRtCom(
        pointer: Pointer,
        private val onCall: (Int, Array<out Any?>) -> Int = { _, _ -> WinRt.S_OK },
        private val onQuery: ((String) -> WinRt.Com)? = null,
    ) : WinRt.Com(pointer) {
        val releases = AtomicInteger()

        override fun call(slot: Int, vararg args: Any?): Int = onCall(slot, args)

        override fun query(iid: String): WinRt.Com = onQuery?.invoke(iid) ?: this

        override fun releaseCom() {
            releases.incrementAndGet()
        }
    }

    @Test
    fun windowsHelloNgcCoversProvisioningPresenceEncryptDecryptDeleteAndErrors() {
        AutoStart.backend = AutoStartBackend(isLinux = true, isWindows = false, isMac = false)
        assertFalse(WindowsHelloNgc.isProvisioned())
        assertEquals(HelloKeyPresence.UNKNOWN, WindowsHelloNgc.checkKeyPresence("k1"))
        assertFalse(WindowsHelloNgc.deleteKey("k1"))
        assertEquals(HelloKeyOpResult.Unavailable, WindowsHelloNgc.createAndEncrypt("k1", ByteArray(32), null, "reason"))
        assertEquals(HelloKeyOpResult.Unavailable, WindowsHelloNgc.encryptWithExistingKey("k1", ByteArray(32)))
        assertEquals(HelloKeyOpResult.Unavailable, WindowsHelloNgc.decrypt("k1", ByteArray(32), null, "reason"))

        enableWindowsPlatform()
        val freedMem = AtomicInteger()
        var ngcStatus = 0
        val ngcPtr = Pointer.createConstant(0x7001L)
        WindowsHelloNgc.currentUserSidOverride = { "S-1-5-21-1000" }
        WindowsHelloNgc.readWideStringOverride = { "default-key" }
        WindowsHelloNgc.coTaskMemFreeOverride = { freedMem.incrementAndGet() }
        WindowsHelloNgc.cryptNgcOverride = object : WindowsHelloNgc.CryptNgc {
            override fun NgcGetDefaultDecryptionKeyName(pszSid: WString, dwReserved1: Int, dwReserved2: Int, ppszKeyName: PointerByReference): Int {
                ppszKeyName.value = ngcPtr
                return ngcStatus
            }
        }
        assertTrue(WindowsHelloNgc.isProvisioned())
        assertEquals(1, freedMem.get())
        ngcStatus = -1
        assertFalse(WindowsHelloNgc.isProvisioned())

        val fake = FakeNCrypt(rejectPrimaryCacheType = true)
        WindowsHelloNgc.nCryptOverride = fake
        val secret = ByteArray(32) { it.toByte() }
        val created = WindowsHelloNgc.createAndEncrypt("k1", secret, Pointer.createConstant(0x1234L), "Unlock Amber")
        assertTrue(created is HelloKeyOpResult.Success)
        assertTrue(fake.properties.contains("NgcCacheTypeProperty"))
        assertTrue(fake.properties.contains("HWND Handle"))
        assertTrue(fake.properties.contains("Use Context"))

        val wrapped = (created as HelloKeyOpResult.Success).value
        val existingEnc = WindowsHelloNgc.encryptWithExistingKey("k1", secret)
        assertArrayEquals(wrapped, (existingEnc as HelloKeyOpResult.Success).value)

        val unwrapped = WindowsHelloNgc.decrypt("k1", wrapped, Pointer.createConstant(0x1234L), "Unlock Amber")
        assertArrayEquals(secret, (unwrapped as HelloKeyOpResult.Success).value)

        assertEquals(HelloKeyPresence.PRESENT, WindowsHelloNgc.checkKeyPresence("k1"))
        assertTrue(WindowsHelloNgc.deleteKey("k1"))

        fake.openStatus = 0x80090016.toInt()
        assertEquals(HelloKeyPresence.MISSING, WindowsHelloNgc.checkKeyPresence("k1"))
        assertTrue(WindowsHelloNgc.deleteKey("k1"))
        assertEquals(HelloKeyOpResult.KeyMissing, WindowsHelloNgc.encryptWithExistingKey("k1", secret))

        fake.openStatus = 0
        fake.decryptStatus = 0x80090036.toInt()
        assertEquals(HelloKeyOpResult.Canceled, WindowsHelloNgc.decrypt("k1", wrapped, null, "r"))

        fake.decryptStatus = 0x80090029.toInt()
        assertEquals(HelloKeyOpResult.Unavailable, WindowsHelloNgc.decrypt("k1", wrapped, null, "r"))

        fake.decryptStatus = 0x80090099.toInt()
        assertEquals(HelloKeyOpResult.Failed, WindowsHelloNgc.decrypt("k1", wrapped, null, "r"))

        fake.finalizeStatus = 0x800704C7.toInt()
        assertEquals(HelloKeyOpResult.Canceled, WindowsHelloNgc.createAndEncrypt("k2", secret, null, "r"))

        fake.finalizeStatus = 0
        fake.encryptStatus = -1
        fake.deleteStatus = -1
        assertEquals(HelloKeyOpResult.Failed, WindowsHelloNgc.createAndEncrypt("k3", secret, null, "r"))
    }

    @Test
    fun winRtCoversHResultRoInitStringsActivationCancelAndCompletedHandler() {
        val combase = FakeCombase()
        WinRt.combaseOverride = combase
        WinRt.readWideStringOverride = { ptr -> combase.hstrings[ptr].orEmpty() }

        WinRt.checkHresult(WinRt.S_OK, "ok")
        assertThrows(IllegalStateException::class.java) { WinRt.checkHresult(-1, "fail") }

        combase.roInitHr = WinRt.S_OK
        WinRt.ensureRoInitialized()
        combase.roInitHr = WinRt.S_FALSE
        WinRt.ensureRoInitialized()
        combase.roInitHr = WinRt.RPC_E_CHANGED_MODE
        WinRt.ensureRoInitialized()
        combase.roInitHr = -2
        assertThrows(IllegalStateException::class.java) { WinRt.ensureRoInitialized() }

        combase.roInitHr = WinRt.S_OK
        val roundTrip = WinRt.withHString("hello") { ptr ->
            WinRt.readAndDeleteHString(ptr)
        }
        assertEquals("hello", roundTrip)

        val cancelCalls = AtomicInteger()
        WinRt.wrapCom = { p ->
            FakeWinRtCom(
                p,
                onCall = { slot, _ ->
                    if (slot == 9) cancelCalls.incrementAndGet()
                    WinRt.S_OK
                },
            )
        }
        val factory = WinRt.activationFactory("TestClass", WinRt.IID_UNKNOWN)
        val instance = WinRt.activateInstance("TestClass")
        WinRt.cancelAsyncInfo(factory)
        assertEquals(1, cancelCalls.get())
        WinRt.cancelAsyncInfo(FakeWinRtCom(instance.pointer, onQuery = { throw IllegalStateException("no async info") }))

        val handler = WinRtCompletedHandler(NativeWindowsHelloClient.IID_HANDLER_RESULT)
        assertTrue(WinRt.liveHandlers.contains(handler))
        val out = Memory(Native.POINTER_SIZE.toLong())
        val okGuid = Guid.IID(WinRt.IID_UNKNOWN).apply { write() }
        assertEquals(WinRt.S_OK, handler.queryInterfaceForTest(okGuid.pointer, out))
        val badGuid = Guid.IID("{22222222-3333-4444-5555-666666666666}").apply { write() }
        assertEquals(WinRt.E_NOINTERFACE, handler.queryInterfaceForTest(badGuid.pointer, out))
        assertEquals(3, handler.comAddRefForTest())
        assertEquals(2, handler.comReleaseForTest())
        assertEquals(1, handler.comReleaseForTest())
        assertEquals(WinRt.S_OK, handler.invokeForTest(1))
        assertEquals(1, handler.awaitCompletion(1))
        handler.releaseSelfAndWait(1)
        assertTrue(handler.isDisposed)
        assertFalse(WinRt.liveHandlers.contains(handler))
        out.close()
    }

    @Test
    fun nativeWindowsHelloClientUnsupportedPlatformReturnsSafeDefaults() {
        AutoStart.backend = AutoStartBackend(isLinux = true, isWindows = false, isMac = false)
        assertFalse(WindowsHello.isSupportedPlatform())
        assertEquals(WindowsHelloAvailability.UNAVAILABLE, WindowsHello.checkAvailability())
        assertFalse(WindowsHello.isAvailable())
        assertEquals(WindowsHelloResult.UNAVAILABLE, WindowsHello.verify("r"))
        assertEquals(HelloKeyOpResult.Unavailable, WindowsHello.createAndWrapKey("k", ByteArray(32), "r"))
        assertEquals(HelloKeyOpResult.Unavailable, WindowsHello.wrapWithExistingKey("k", ByteArray(32)))
        assertEquals(HelloKeyOpResult.Unavailable, WindowsHello.unwrapKey("k", ByteArray(32), "r"))
        assertEquals(HelloKeyPresence.UNKNOWN, WindowsHello.checkKeyPresence("k"))
        assertFalse(WindowsHello.deleteKey("k"))
        assertEquals(WindowsHelloResult.UNAVAILABLE, NativeWindowsHelloClient.mapVerificationResult(3))
        assertEquals(WindowsHelloResult.FAILED, NativeWindowsHelloClient.mapVerificationResult(99))
        assertTrue(NativeWindowsHelloClient.parameterizedIid("pinterface({9fc2b2bb-019d-4c88-90b7-667a8a39199c};i4)").startsWith("{"))
    }

    private fun installFakeHelloWinRt(
        resultCode: () -> Int,
        status: () -> Int,
        interopFails: () -> Boolean,
    ) {
        val opPtr = Pointer.createConstant(0x8888L)
        WinRt.wrapCom = { p ->
            if (p == opPtr) {
                FakeWinRtCom(p, onCall = { slot, args ->
                    if (slot == 6) WinRt.liveHandlers.firstOrNull { it.pointer == args[0] as Pointer }?.invokeForTest(status())
                    if (slot == 8) (args[0] as IntByReference).value = resultCode()
                    WinRt.S_OK
                })
            } else {
                FakeWinRtCom(p, onCall = { slot, args ->
                    if (slot == 6 && args.size == 4 && interopFails()) return@FakeWinRtCom -1
                    (args.last() as PointerByReference).value = opPtr
                    WinRt.S_OK
                })
            }
        }
    }

    @Test
    fun nativeWindowsHelloClientCoversAvailabilityVerifyInteropAndNgcDelegation() {
        enableWindowsPlatform()
        WinRt.combaseOverride = FakeCombase()
        WindowsHelloNgc.currentUserSidOverride = { "S-1-5-21-1000" }
        WindowsHelloNgc.readWideStringOverride = { "prov-key" }
        WindowsHelloNgc.coTaskMemFreeOverride = {}
        var provisioned = true
        WindowsHelloNgc.cryptNgcOverride = object : WindowsHelloNgc.CryptNgc {
            override fun NgcGetDefaultDecryptionKeyName(pszSid: WString, dwReserved1: Int, dwReserved2: Int, ppszKeyName: PointerByReference): Int {
                ppszKeyName.value = Pointer.createConstant(0x7002L)
                return if (provisioned) 0 else -1
            }
        }
        WindowsHelloNgc.nCryptOverride = FakeNCrypt()

        var nextResultCode = 0
        var nextStatus = 1
        var interopFails = false
        installFakeHelloWinRt({ nextResultCode }, { nextStatus }, { interopFails })
        NativeWindowsHelloClient.availabilityTimeoutSeconds = 1L
        NativeWindowsHelloClient.verifyTimeoutSeconds = 1L
        NativeWindowsHelloClient.releaseTimeoutSeconds = 0L

        assertTrue(WindowsHello.isAvailable())
        provisioned = false
        assertEquals(WindowsHelloAvailability.UNAVAILABLE, WindowsHello.checkAvailability())
        provisioned = true
        nextResultCode = 2
        assertEquals(WindowsHelloAvailability.NOT_CONFIGURED, WindowsHello.checkAvailability())

        nextResultCode = 0
        WindowsHello.windowHandleProvider = { Pointer.createConstant(0x4444L) }
        assertEquals(WindowsHelloResult.VERIFIED, WindowsHello.verify("Sign"))
        interopFails = true
        assertEquals(WindowsHelloResult.VERIFIED, WindowsHello.verify("Sign fallback"))
        nextStatus = 2
        assertEquals(WindowsHelloResult.CANCELED, WindowsHello.verify("Cancel"))

        val secret = ByteArray(32) { 7 }
        val wrapped = WindowsHello.createAndWrapKey("hk", secret, "Create") as HelloKeyOpResult.Success
        assertTrue(WindowsHello.wrapWithExistingKey("hk", secret) is HelloKeyOpResult.Success)
        assertArrayEquals(secret, (WindowsHello.unwrapKey("hk", wrapped.value, "Open") as HelloKeyOpResult.Success).value)
        assertEquals(HelloKeyPresence.PRESENT, WindowsHello.checkKeyPresence("hk"))
        assertTrue(WindowsHello.deleteKey("hk"))
    }

    @Test
    fun windowsHelloKeyWrapCoversErrorAndCorruptionBranches() {
        val fakeClient = object : WindowsHelloClient {
            var nextUnwrap: HelloKeyOpResult<ByteArray> = HelloKeyOpResult.Failed
            var nextWrapExisting: HelloKeyOpResult<ByteArray> = HelloKeyOpResult.Failed

            override fun isSupportedPlatform(): Boolean = true

            override fun checkAvailability(): WindowsHelloAvailability = WindowsHelloAvailability.AVAILABLE

            override fun verify(reason: String): WindowsHelloResult = WindowsHelloResult.VERIFIED

            override fun createAndWrapKey(keyId: String, secret: ByteArray, reason: String): HelloKeyOpResult<ByteArray> = HelloKeyOpResult.Success(secret.copyOf())

            override fun wrapWithExistingKey(keyId: String, secret: ByteArray): HelloKeyOpResult<ByteArray> = nextWrapExisting

            override fun unwrapKey(keyId: String, wrapped: ByteArray, reason: String): HelloKeyOpResult<ByteArray> = nextUnwrap

            override fun checkKeyPresence(keyId: String): HelloKeyPresence = HelloKeyPresence.PRESENT

            override fun deleteKey(keyId: String): Boolean = false
        }
        WindowsHello.client = fakeClient
        WindowsHelloKeyWrap.clear()
        assertFalse(WindowsHelloKeyWrap.isConfigured())
        assertEquals(WindowsHelloKeyWrap.ReadBlobResult.KeyMissing, WindowsHelloKeyWrap.readBlobForUnwrap())

        val badBase64Blob = WindowsHelloKeyWrap.HelloKeyBlob(1, "k1", "!!!not-base64!!!", "aXY", "Y3Q")
        assertEquals(WindowsHelloKeyWrap.UnwrapResult.BlobCorrupt, WindowsHelloKeyWrap.unwrap(badBase64Blob, ByteArray(32), "r"))

        val validBase64Blob = WindowsHelloKeyWrap.HelloKeyBlob(1, "k1", "AAAA", "AAAAAAAAAAAAAAAA", "AAAAAAAAAAAAAAAAAAAAAA")
        fakeClient.nextUnwrap = HelloKeyOpResult.Canceled
        assertEquals(WindowsHelloKeyWrap.UnwrapResult.Canceled, WindowsHelloKeyWrap.unwrap(validBase64Blob, ByteArray(32), "r"))
        fakeClient.nextUnwrap = HelloKeyOpResult.KeyMissing
        assertEquals(WindowsHelloKeyWrap.UnwrapResult.KeyMissing, WindowsHelloKeyWrap.unwrap(validBase64Blob, ByteArray(32), "r"))
        fakeClient.nextUnwrap = HelloKeyOpResult.Unavailable
        assertEquals(WindowsHelloKeyWrap.UnwrapResult.Unavailable, WindowsHelloKeyWrap.unwrap(validBase64Blob, ByteArray(32), "r"))
        fakeClient.nextUnwrap = HelloKeyOpResult.Failed
        assertEquals(WindowsHelloKeyWrap.UnwrapResult.Failed, WindowsHelloKeyWrap.unwrap(validBase64Blob, ByteArray(32), "r"))
        fakeClient.nextUnwrap = HelloKeyOpResult.Success(ByteArray(16))
        assertEquals(WindowsHelloKeyWrap.UnwrapResult.BlobCorrupt, WindowsHelloKeyWrap.unwrap(validBase64Blob, ByteArray(32), "r"))
        fakeClient.nextUnwrap = HelloKeyOpResult.Success(ByteArray(32))
        assertEquals(WindowsHelloKeyWrap.UnwrapResult.BlobCorrupt, WindowsHelloKeyWrap.unwrap(validBase64Blob, ByteArray(32), "r"))
        assertNull(WindowsHelloKeyWrap.removeBlobForDisable().second)
    }
}
