package com.greenart7c3.nostrsigner.desktop.core

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Advapi32
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.nio.ByteBuffer
import java.nio.ByteOrder

@Suppress("NoComments")
internal object WindowsHelloNgc {
    private const val PROVIDER_NAME = "Microsoft Passport Key Storage Provider"
    private const val ALG_RSA = "RSA"
    private const val RSA_KEY_BITS = 2048

    private const val PROP_LENGTH = "Length"
    private const val PROP_KEY_USAGE = "Key Usage"
    private const val PROP_WINDOW_HANDLE = "HWND Handle"
    private const val PROP_USE_CONTEXT = "Use Context"

    // Undocumented Microsoft Passport KSP properties required by Win32 callers so key use enforces Windows Hello.
    private const val PROP_NGC_CACHE_TYPE = "NgcCacheType"
    private const val PROP_NGC_CACHE_TYPE_LEGACY = "NgcCacheTypeProperty"
    private const val PROP_PIN_CACHE_IS_GESTURE_REQUIRED = "PinCacheIsGestureRequired"

    private const val NCRYPT_ALLOW_DECRYPT_FLAG = 0x00000001
    private const val NCRYPT_OVERWRITE_KEY_FLAG = 0x00000080

    // Microsoft Passport KSP rejects OAEP with NTE_INVALID_PARAMETER and requires PKCS#1 v1.5 padding.
    private const val NCRYPT_PAD_PKCS1_FLAG = 0x00000002
    private const val NCRYPT_NGC_CACHE_TYPE_AUTH_MANDATORY = 0x00000001

    private const val NTE_USER_CANCELLED = 0x80090036.toInt()
    private const val SCARD_W_CANCELLED_BY_USER = 0x8010006E.toInt()
    private const val ERROR_CANCELLED_HR = 0x800704C7.toInt()
    private const val NTE_BAD_KEYSET = 0x80090016.toInt()
    private const val NTE_NO_KEY = 0x8009000D.toInt()
    private const val NTE_NOT_FOUND = 0x80090011.toInt()
    private const val NTE_NOT_SUPPORTED = 0x80090029.toInt()

    @Suppress("FunctionName")
    internal interface CryptNgc : StdCallLibrary {
        fun NgcGetDefaultDecryptionKeyName(
            pszSid: WString,
            dwReserved1: Int,
            dwReserved2: Int,
            ppszKeyName: PointerByReference,
        ): Int
    }

    @Suppress("FunctionName")
    internal interface NCrypt : StdCallLibrary {
        fun NCryptOpenStorageProvider(
            phProvider: PointerByReference,
            pszProviderName: WString,
            dwFlags: Int,
        ): Int

        fun NCryptCreatePersistedKey(
            hProvider: Pointer,
            phKey: PointerByReference,
            pszAlgId: WString,
            pszKeyName: WString,
            dwLegacyKeySpec: Int,
            dwFlags: Int,
        ): Int

        fun NCryptOpenKey(
            hProvider: Pointer,
            phKey: PointerByReference,
            pszKeyName: WString,
            dwLegacyKeySpec: Int,
            dwFlags: Int,
        ): Int

        fun NCryptSetProperty(
            hObject: Pointer,
            pszProperty: WString,
            pbInput: ByteArray,
            cbInput: Int,
            dwFlags: Int,
        ): Int

        fun NCryptFinalizeKey(hKey: Pointer, dwFlags: Int): Int

        fun NCryptEncrypt(
            hKey: Pointer,
            pbInput: ByteArray,
            cbInput: Int,
            pPaddingInfo: Pointer?,
            pbOutput: ByteArray?,
            cbOutput: Int,
            pcbResult: IntByReference,
            dwFlags: Int,
        ): Int

        fun NCryptDecrypt(
            hKey: Pointer,
            pbInput: ByteArray,
            cbInput: Int,
            pPaddingInfo: Pointer?,
            pbOutput: ByteArray?,
            cbOutput: Int,
            pcbResult: IntByReference,
            dwFlags: Int,
        ): Int

        fun NCryptDeleteKey(hKey: Pointer, dwFlags: Int): Int

        fun NCryptFreeObject(hObject: Pointer): Int
    }

    private val defaultCryptNgc: CryptNgc by lazy { Native.load("cryptngc", CryptNgc::class.java) }
    private val defaultNCrypt: NCrypt by lazy { Native.load("ncrypt", NCrypt::class.java) }

    internal var cryptNgcOverride: CryptNgc? = null
    internal var nCryptOverride: NCrypt? = null
    internal var currentUserSidOverride: (() -> String?)? = null
    internal var readWideStringOverride: ((Pointer) -> String)? = null
    internal var coTaskMemFreeOverride: ((Pointer) -> Unit)? = null

    private val cryptNgc: CryptNgc get() = cryptNgcOverride ?: defaultCryptNgc
    private val nCrypt: NCrypt get() = nCryptOverride ?: defaultNCrypt

    internal fun resetForTest() {
        cryptNgcOverride = null
        nCryptOverride = null
        currentUserSidOverride = null
        readWideStringOverride = null
        coTaskMemFreeOverride = null
    }

    fun isProvisioned(): Boolean = AutoStart.isWindows && defaultDecryptionKeyName() != null

    fun checkKeyPresence(keyId: String): HelloKeyPresence {
        if (!AutoStart.isWindows) return HelloKeyPresence.UNKNOWN
        val fullName = fullKeyName(keyId) ?: return HelloKeyPresence.UNKNOWN
        return try {
            withProvider { hProvider ->
                val keyRef = PointerByReference()
                val status = nCrypt.NCryptOpenKey(hProvider, keyRef, WString(fullName), 0, 0)
                when {
                    status == 0 -> {
                        nCrypt.NCryptFreeObject(keyRef.value)
                        HelloKeyPresence.PRESENT
                    }
                    isMissingStatus(status) -> HelloKeyPresence.MISSING
                    else -> HelloKeyPresence.UNKNOWN
                }
            }
        } catch (e: Throwable) {
            AmberLogger.d("WindowsHelloNgc", "checkKeyPresence failed: ${e.message}")
            HelloKeyPresence.UNKNOWN
        }
    }

    fun deleteKey(keyId: String): Boolean {
        if (!AutoStart.isWindows) return false
        val fullName = fullKeyName(keyId) ?: return false
        return try {
            withProvider { hProvider ->
                val keyRef = PointerByReference()
                val openStatus = nCrypt.NCryptOpenKey(hProvider, keyRef, WString(fullName), 0, 0)
                if (isMissingStatus(openStatus)) return@withProvider true
                if (openStatus != 0) return@withProvider false
                val hKey = keyRef.value
                val deleteStatus = nCrypt.NCryptDeleteKey(hKey, 0)
                // NCryptDeleteKey frees hKey itself on success.
                if (deleteStatus != 0) nCrypt.NCryptFreeObject(hKey)
                deleteStatus == 0 || isMissingStatus(deleteStatus)
            }
        } catch (e: Throwable) {
            AmberLogger.d("WindowsHelloNgc", "deleteKey failed: ${e.message}")
            false
        }
    }

    fun createAndEncrypt(
        keyId: String,
        plainKey: ByteArray,
        hwnd: Pointer?,
        reason: String,
    ): HelloKeyOpResult<ByteArray> {
        if (!AutoStart.isWindows) return HelloKeyOpResult.Unavailable
        val fullName = fullKeyName(keyId) ?: return HelloKeyOpResult.Unavailable
        return runKeyOp("createAndEncrypt") {
            withProvider { hProvider ->
                val hKey = createPersistedHelloKey(hProvider, fullName, hwnd, reason)
                try {
                    val cipher = encryptWithKeyHandle(hKey, plainKey)
                    nCrypt.NCryptFreeObject(hKey)
                    HelloKeyOpResult.Success(cipher)
                } catch (e: Throwable) {
                    if (nCrypt.NCryptDeleteKey(hKey, 0) != 0) nCrypt.NCryptFreeObject(hKey)
                    throw e
                }
            }
        }
    }

    fun encryptWithExistingKey(keyId: String, plainKey: ByteArray): HelloKeyOpResult<ByteArray> {
        if (!AutoStart.isWindows) return HelloKeyOpResult.Unavailable
        val fullName = fullKeyName(keyId) ?: return HelloKeyOpResult.Unavailable
        return runKeyOp("encryptWithExistingKey") {
            withProvider { hProvider ->
                val keyRef = PointerByReference()
                checkStatus(nCrypt.NCryptOpenKey(hProvider, keyRef, WString(fullName), 0, 0), "NCryptOpenKey")
                val hKey = keyRef.value
                try {
                    HelloKeyOpResult.Success(encryptWithKeyHandle(hKey, plainKey))
                } finally {
                    nCrypt.NCryptFreeObject(hKey)
                }
            }
        }
    }

    fun decrypt(
        keyId: String,
        wrappedKey: ByteArray,
        hwnd: Pointer?,
        reason: String,
    ): HelloKeyOpResult<ByteArray> {
        if (!AutoStart.isWindows) return HelloKeyOpResult.Unavailable
        val fullName = fullKeyName(keyId) ?: return HelloKeyOpResult.Unavailable
        return runKeyOp("decrypt") {
            withProvider { hProvider ->
                val keyRef = PointerByReference()
                checkStatus(nCrypt.NCryptOpenKey(hProvider, keyRef, WString(fullName), 0, 0), "NCryptOpenKey")
                val hKey = keyRef.value
                try {
                    setUiProperties(hKey, hwnd, reason)
                    setIntProperty(hKey, PROP_PIN_CACHE_IS_GESTURE_REQUIRED, 1)
                    HelloKeyOpResult.Success(decryptWithKeyHandle(hKey, wrappedKey))
                } finally {
                    nCrypt.NCryptFreeObject(hKey)
                }
            }
        }
    }

    private fun createPersistedHelloKey(
        hProvider: Pointer,
        fullName: String,
        hwnd: Pointer?,
        reason: String,
    ): Pointer {
        val keyRef = PointerByReference()
        checkStatus(
            nCrypt.NCryptCreatePersistedKey(
                hProvider,
                keyRef,
                WString(ALG_RSA),
                WString(fullName),
                0,
                NCRYPT_OVERWRITE_KEY_FLAG,
            ),
            "NCryptCreatePersistedKey",
        )
        val hKey = keyRef.value
        try {
            setIntProperty(hKey, PROP_LENGTH, RSA_KEY_BITS)
            setIntProperty(hKey, PROP_KEY_USAGE, NCRYPT_ALLOW_DECRYPT_FLAG)
            setNgcCacheType(hKey)
            setUiProperties(hKey, hwnd, reason)
            checkStatus(nCrypt.NCryptFinalizeKey(hKey, 0), "NCryptFinalizeKey")
            return hKey
        } catch (e: Throwable) {
            if (nCrypt.NCryptDeleteKey(hKey, 0) != 0) nCrypt.NCryptFreeObject(hKey)
            throw e
        }
    }

    private fun setNgcCacheType(hKey: Pointer) {
        val bytes = intBytes(NCRYPT_NGC_CACHE_TYPE_AUTH_MANDATORY)
        val primary = nCrypt.NCryptSetProperty(hKey, WString(PROP_NGC_CACHE_TYPE), bytes, bytes.size, 0)
        if (primary == 0) return
        val legacy = nCrypt.NCryptSetProperty(hKey, WString(PROP_NGC_CACHE_TYPE_LEGACY), bytes, bytes.size, 0)
        checkStatus(legacy, "NCryptSetProperty $PROP_NGC_CACHE_TYPE")
    }

    private fun setUiProperties(hKey: Pointer, hwnd: Pointer?, reason: String) {
        if (hwnd != null && hwnd != Pointer.NULL) {
            val hwndBytes = pointerBytes(hwnd)
            checkStatus(
                nCrypt.NCryptSetProperty(hKey, WString(PROP_WINDOW_HANDLE), hwndBytes, hwndBytes.size, 0),
                "NCryptSetProperty $PROP_WINDOW_HANDLE",
            )
        }
        val contextBytes = (reason + '\u0000').toByteArray(Charsets.UTF_16LE)
        checkStatus(
            nCrypt.NCryptSetProperty(hKey, WString(PROP_USE_CONTEXT), contextBytes, contextBytes.size, 0),
            "NCryptSetProperty $PROP_USE_CONTEXT",
        )
    }

    private fun setIntProperty(hKey: Pointer, name: String, value: Int) {
        val bytes = intBytes(value)
        checkStatus(
            nCrypt.NCryptSetProperty(hKey, WString(name), bytes, bytes.size, 0),
            "NCryptSetProperty $name",
        )
    }

    private fun intBytes(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun encryptWithKeyHandle(hKey: Pointer, plainKey: ByteArray): ByteArray {
        val sizeOut = IntByReference()
        checkStatus(
            nCrypt.NCryptEncrypt(hKey, plainKey, plainKey.size, null, null, 0, sizeOut, NCRYPT_PAD_PKCS1_FLAG),
            "NCryptEncrypt size",
        )
        val cipher = ByteArray(sizeOut.value)
        checkStatus(
            nCrypt.NCryptEncrypt(hKey, plainKey, plainKey.size, null, cipher, cipher.size, sizeOut, NCRYPT_PAD_PKCS1_FLAG),
            "NCryptEncrypt",
        )
        return if (sizeOut.value == cipher.size) cipher else cipher.copyOf(sizeOut.value)
    }

    private fun decryptWithKeyHandle(hKey: Pointer, wrappedKey: ByteArray): ByteArray {
        val sizeOut = IntByReference()
        val plain = ByteArray(wrappedKey.size.coerceAtLeast(RSA_KEY_BITS / 8))
        return try {
            checkStatus(
                nCrypt.NCryptDecrypt(hKey, wrappedKey, wrappedKey.size, null, plain, plain.size, sizeOut, NCRYPT_PAD_PKCS1_FLAG),
                "NCryptDecrypt",
            )
            plain.copyOf(sizeOut.value)
        } finally {
            plain.fill(0)
        }
    }

    private fun <T> withProvider(block: (Pointer) -> T): T {
        val providerRef = PointerByReference()
        checkStatus(
            nCrypt.NCryptOpenStorageProvider(providerRef, WString(PROVIDER_NAME), 0),
            "NCryptOpenStorageProvider",
        )
        val hProvider = providerRef.value
        return try {
            block(hProvider)
        } finally {
            nCrypt.NCryptFreeObject(hProvider)
        }
    }

    private fun fullKeyName(keyId: String): String? {
        val sid = currentUserSid() ?: return null
        val appScope = BuildVariant.appName.replace(" ", "")
        return "$sid//$appScope//$keyId"
    }

    private fun defaultDecryptionKeyName(): String? = try {
        val sid = currentUserSid() ?: return null
        val keyNameRef = PointerByReference()
        val status = cryptNgc.NgcGetDefaultDecryptionKeyName(WString(sid), 0, 0, keyNameRef)
        if (status != 0 || keyNameRef.value == null) return null
        val ptr = keyNameRef.value
        try {
            val text = readWideStringOverride?.invoke(ptr) ?: ptr.getWideString(0)
            text.takeIf { it.isNotBlank() }
        } finally {
            coTaskMemFreeOverride?.invoke(ptr) ?: Ole32.INSTANCE.CoTaskMemFree(ptr)
        }
    } catch (e: Throwable) {
        AmberLogger.d("WindowsHelloNgc", "NgcGetDefaultDecryptionKeyName failed: ${e.message}")
        null
    }

    private fun currentUserSid(): String? {
        currentUserSidOverride?.let { return it() }
        val tokenRef = WinNT.HANDLEByReference()
        if (!Advapi32.INSTANCE.OpenProcessToken(Kernel32.INSTANCE.GetCurrentProcess(), WinNT.TOKEN_QUERY, tokenRef)) {
            return null
        }
        val token = tokenRef.value
        return try {
            Advapi32Util.getTokenAccount(token).sidString
        } finally {
            Kernel32.INSTANCE.CloseHandle(token)
        }
    }

    private fun pointerBytes(pointer: Pointer): ByteArray {
        val buf = ByteBuffer.allocate(Native.POINTER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        if (Native.POINTER_SIZE == 8) {
            buf.putLong(Pointer.nativeValue(pointer))
        } else {
            buf.putInt(Pointer.nativeValue(pointer).toInt())
        }
        return buf.array()
    }

    private fun isMissingStatus(status: Int): Boolean = status == NTE_BAD_KEYSET || status == NTE_NO_KEY || status == NTE_NOT_FOUND

    private fun isCanceledStatus(status: Int): Boolean = status == NTE_USER_CANCELLED || status == SCARD_W_CANCELLED_BY_USER || status == ERROR_CANCELLED_HR

    private class CngException(val status: Int, what: String) : IllegalStateException("$what failed: 0x${Integer.toHexString(status)}")

    private fun checkStatus(status: Int, what: String) {
        if (status != 0) throw CngException(status, what)
    }

    private fun <T> runKeyOp(opName: String, block: () -> HelloKeyOpResult<T>): HelloKeyOpResult<T> = try {
        block()
    } catch (e: CngException) {
        AmberLogger.d("WindowsHelloNgc", "$opName failed: ${e.message}")
        when {
            isCanceledStatus(e.status) -> HelloKeyOpResult.Canceled
            isMissingStatus(e.status) -> HelloKeyOpResult.KeyMissing
            e.status == NTE_NOT_SUPPORTED -> HelloKeyOpResult.Unavailable
            else -> HelloKeyOpResult.Failed
        }
    } catch (e: Throwable) {
        AmberLogger.d("WindowsHelloNgc", "$opName failed: ${e.message}")
        HelloKeyOpResult.Failed
    }
}
