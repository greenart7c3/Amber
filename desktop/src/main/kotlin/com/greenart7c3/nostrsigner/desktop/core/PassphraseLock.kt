package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.AmberJson
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.HKDFParameters

object PassphraseLock {
    enum class Status {
        DISABLED,
        LOCKED,
        UNLOCKED,
    }

    sealed class EnableHelloResult {
        data object Enabled : EnableHelloResult()

        data object WrongPassphrase : EnableHelloResult()

        data object Canceled : EnableHelloResult()

        data object Unavailable : EnableHelloResult()

        data object Failed : EnableHelloResult()

        data object StoreFailed : EnableHelloResult()

        data class OsSecretUnavailable(val storeDescription: String) : EnableHelloResult()
    }

    sealed class UnlockHelloResult {
        data object Unlocked : UnlockHelloResult()

        data object Canceled : UnlockHelloResult()

        data object Unavailable : UnlockHelloResult()

        data object Failed : UnlockHelloResult()

        data object KeyMissing : UnlockHelloResult()

        data object BlobCorrupt : UnlockHelloResult()

        data object PassphraseUpgradeRequired : UnlockHelloResult()
    }

    class OsSecretUnavailableException(val storeDescription: String) : IllegalStateException("Amber's unlock secret could not be read from $storeDescription")

    val state = MutableStateFlow(if (isEnabled()) Status.LOCKED else Status.DISABLED)
    val windowsHelloEnabled = MutableStateFlow(WindowsHelloKeyWrap.isConfigured())

    const val MIN_PASSPHRASE_LENGTH = 12

    data class KdfParams(
        val memoryKb: Int = 262144,
        val iterations: Int = 3,
        val parallelism: Int = 4,
    ) {
        fun isWeakerThan(other: KdfParams): Boolean = memoryKb < other.memoryKb || iterations < other.iterations

        companion object {
            fun recommended(maxHeapBytes: Long = Runtime.getRuntime().maxMemory()): KdfParams {
                val heapMb = maxHeapBytes / (1024 * 1024)
                val memoryKb = when {
                    heapMb >= 1024 -> 262144
                    heapMb >= 512 -> 131072
                    else -> 65536
                }
                return KdfParams(memoryKb = memoryKb)
            }
        }
    }

    internal var targetKdfParams: KdfParams = KdfParams.recommended()

    @Serializable
    private data class WrappedKeyBlob(
        val version: Int = CURRENT_VERSION,
        val salt: String,
        val memoryKb: Int,
        val iterations: Int,
        val parallelism: Int,
        val iv: String,
        val cipherText: String,
        val osSecret: Boolean = false,
    ) {
        val params: KdfParams get() = KdfParams(memoryKb, iterations, parallelism)
    }

    private const val CURRENT_VERSION = 2
    private const val OS_SECRET_SIZE = 32

    private val mutex = Mutex()
    private var autoLockJob: Job? = null

    private val blobFile: File get() = File(AppDirs.dataDir, "master.key.enc")

    internal var osSecretStore: PasswordStore = OsCredentialStore(account = OS_SECRET_ACCOUNT)

    fun isEnabled(): Boolean = blobFile.exists()

    fun isLocked(): Boolean = state.value == Status.LOCKED

    suspend fun enableWindowsHello(passphrase: CharArray, reason: String): EnableHelloResult {
        val preflightFailure = verifyPassphraseBeforeHelloEnable(passphrase)
        passphrase.fill('\u0000')
        if (preflightFailure != null) return preflightFailure

        return when (val prepared = WindowsHelloKeyWrap.prepareWrap(reason)) {
            is WindowsHelloKeyWrap.PrepareWrapResult.Ready -> commitWindowsHelloWrap(prepared.pending)
            WindowsHelloKeyWrap.PrepareWrapResult.Canceled -> EnableHelloResult.Canceled
            WindowsHelloKeyWrap.PrepareWrapResult.Unavailable -> EnableHelloResult.Unavailable
            WindowsHelloKeyWrap.PrepareWrapResult.Failed -> EnableHelloResult.Failed
        }
    }

    private suspend fun verifyPassphraseBeforeHelloEnable(passphrase: CharArray): EnableHelloResult? = mutex.withLock {
        if (!isEnabled() || isLocked()) return@withLock EnableHelloResult.Failed
        val blob = readBlob() ?: return@withLock EnableHelloResult.Failed
        val unwrapped = try {
            unwrap(blob, passphrase)
        } catch (e: OsSecretUnavailableException) {
            return@withLock EnableHelloResult.OsSecretUnavailable(e.storeDescription)
        }
        val (key, osSecret) = unwrapped ?: return@withLock EnableHelloResult.WrongPassphrase
        try {
            upgrade(blob, key, passphrase, osSecret, refreshInstalledKey = false)
        } finally {
            osSecret?.fill(0)
            key.destroy()
        }
        null
    }

    private suspend fun commitWindowsHelloWrap(pending: WindowsHelloKeyWrap.PendingWrap): EnableHelloResult {
        val (result, keyIdToDelete) = mutex.withLock {
            val masterBlobHash = if (isEnabled() && !isLocked()) masterBlobSha256() else null
            if (masterBlobHash == null) {
                pending.destroy()
                EnableHelloResult.Failed to pending.keyId
            } else {
                val key = DesktopMasterKey.masterKeyForWrapping()
                val committed = WindowsHelloKeyWrap.commitWrap(pending, key, masterBlobHash)
                windowsHelloEnabled.value = WindowsHelloKeyWrap.isConfigured()
                val outcome = if (committed.stored) EnableHelloResult.Enabled else EnableHelloResult.StoreFailed
                outcome to committed.keyIdToDelete
            }
        }
        WindowsHelloKeyWrap.deletePassportKeyBestEffort(keyIdToDelete)
        return result
    }

    suspend fun disableWindowsHello(): Boolean {
        val (fileRemoved, keyIdToDelete) = mutex.withLock {
            val removed = WindowsHelloKeyWrap.removeBlobForDisable()
            windowsHelloEnabled.value = WindowsHelloKeyWrap.isConfigured()
            removed
        }
        WindowsHelloKeyWrap.deletePassportKeyBestEffort(keyIdToDelete)
        return fileRemoved
    }

    suspend fun unlockWithWindowsHello(reason: String): UnlockHelloResult {
        val ready = when (val prep = prepareWindowsHelloUnlock()) {
            is HelloUnlockPrep.Ready -> prep
            is HelloUnlockPrep.EarlyExit -> {
                WindowsHelloKeyWrap.deletePassportKeyBestEffort(prep.keyIdToDelete)
                return prep.result
            }
        }
        when (WindowsHello.checkKeyPresence(ready.helloBlob.keyId)) {
            HelloKeyPresence.MISSING -> {
                mutex.withLock { windowsHelloEnabled.value = false }
                return UnlockHelloResult.KeyMissing
            }
            HelloKeyPresence.UNKNOWN -> return UnlockHelloResult.Unavailable
            HelloKeyPresence.PRESENT -> Unit
        }
        val unwrapped = WindowsHelloKeyWrap.unwrap(ready.helloBlob, ready.masterBlobHash, reason)
        return completeWindowsHelloUnlock(unwrapped, ready.masterBlobHash)
    }

    private sealed interface HelloUnlockPrep {
        data class Ready(
            val helloBlob: WindowsHelloKeyWrap.HelloKeyBlob,
            val masterBlobHash: ByteArray,
        ) : HelloUnlockPrep

        data class EarlyExit(
            val result: UnlockHelloResult,
            val keyIdToDelete: String? = null,
        ) : HelloUnlockPrep
    }

    private suspend fun prepareWindowsHelloUnlock(): HelloUnlockPrep = mutex.withLock {
        if (!isEnabled()) {
            windowsHelloEnabled.value = false
            return@withLock HelloUnlockPrep.EarlyExit(UnlockHelloResult.Failed)
        }
        if (!isLocked()) return@withLock HelloUnlockPrep.EarlyExit(UnlockHelloResult.Unlocked)
        val masterBlob = readBlob() ?: return@withLock HelloUnlockPrep.EarlyExit(UnlockHelloResult.Failed)
        if (masterBlobNeedsPassphraseUpgrade(masterBlob)) {
            return@withLock HelloUnlockPrep.EarlyExit(UnlockHelloResult.PassphraseUpgradeRequired)
        }
        val masterBlobHash = masterBlobSha256() ?: return@withLock HelloUnlockPrep.EarlyExit(UnlockHelloResult.Failed)
        when (val read = WindowsHelloKeyWrap.readBlobForUnwrap()) {
            is WindowsHelloKeyWrap.ReadBlobResult.Ready -> HelloUnlockPrep.Ready(read.blob, masterBlobHash)
            WindowsHelloKeyWrap.ReadBlobResult.KeyMissing -> {
                windowsHelloEnabled.value = false
                HelloUnlockPrep.EarlyExit(UnlockHelloResult.KeyMissing)
            }
            is WindowsHelloKeyWrap.ReadBlobResult.BlobCorrupt -> {
                windowsHelloEnabled.value = false
                HelloUnlockPrep.EarlyExit(UnlockHelloResult.BlobCorrupt, read.keyIdToDelete)
            }
        }
    }

    private fun masterBlobNeedsPassphraseUpgrade(blob: WrappedKeyBlob): Boolean {
        if (blob.params.isWeakerThan(targetKdfParams)) return true
        if (!blob.osSecret) {
            val secret = loadOsSecret()
            if (secret != null) {
                secret.fill(0)
                return true
            }
        }
        return false
    }

    private suspend fun completeWindowsHelloUnlock(
        unwrapResult: WindowsHelloKeyWrap.UnwrapResult,
        expectedMasterBlobHash: ByteArray,
    ): UnlockHelloResult = mutex.withLock {
        when (unwrapResult) {
            is WindowsHelloKeyWrap.UnwrapResult.Success -> installHelloUnlockedKey(unwrapResult.key, expectedMasterBlobHash)
            WindowsHelloKeyWrap.UnwrapResult.Canceled -> UnlockHelloResult.Canceled
            WindowsHelloKeyWrap.UnwrapResult.Unavailable -> UnlockHelloResult.Unavailable
            WindowsHelloKeyWrap.UnwrapResult.Failed -> UnlockHelloResult.Failed
            WindowsHelloKeyWrap.UnwrapResult.KeyMissing -> {
                windowsHelloEnabled.value = false
                UnlockHelloResult.KeyMissing
            }
            WindowsHelloKeyWrap.UnwrapResult.BlobCorrupt -> {
                windowsHelloEnabled.value = false
                UnlockHelloResult.BlobCorrupt
            }
        }
    }

    private fun installHelloUnlockedKey(
        key: WipeableAesKey,
        expectedMasterBlobHash: ByteArray,
    ): UnlockHelloResult {
        if (!isLocked()) {
            key.destroy()
            return UnlockHelloResult.Unlocked
        }
        val currentHash = masterBlobSha256()
        val masterBlob = readBlob()
        if (currentHash == null || !currentHash.contentEquals(expectedMasterBlobHash) || masterBlob == null) {
            key.destroy()
            return UnlockHelloResult.Failed
        }
        DesktopMasterKey.installMasterKey(key, helloSourceDescription(masterBlob.osSecret))
        state.value = Status.UNLOCKED
        scheduleAutoLock()
        return UnlockHelloResult.Unlocked
    }

    suspend fun enable(passphrase: CharArray, params: KdfParams = targetKdfParams) {
        val leftoverHelloKeyId = mutex.withLock {
            check(!isEnabled()) { "A passphrase is already set" }
            val (_, keyId) = WindowsHelloKeyWrap.removeBlobForDisable()
            windowsHelloEnabled.value = false
            val key = DesktopMasterKey.masterKeyForWrapping()
            AmberDesktop.loadAllStores()
            val osSecret = obtainOsSecret()
            writeBlob(key, passphrase, params, osSecret)
            DesktopMasterKey.removeUnprotectedCopies()
            DesktopMasterKey.installMasterKey(key, sourceDescription(osSecret != null))
            AmberDesktop.rewriteAllStores()
            state.value = Status.UNLOCKED
            scheduleAutoLock()
            keyId
        }
        WindowsHelloKeyWrap.deletePassportKeyBestEffort(leftoverHelloKeyId)
    }

    suspend fun unlock(passphrase: CharArray): Boolean = mutex.withLock {
        if (!isEnabled()) return true
        val blob = readBlob() ?: return false
        val (key, osSecret) = unwrap(blob, passphrase) ?: return false
        DesktopMasterKey.installMasterKey(key, sourceDescription(blob.osSecret))
        try {
            upgrade(blob, key, passphrase, osSecret)
        } finally {
            osSecret?.fill(0)
        }
        state.value = Status.UNLOCKED
        scheduleAutoLock()
        return true
    }

    suspend fun verify(passphrase: CharArray): Boolean = mutex.withLock {
        val blob = readBlob() ?: return false
        val (key, osSecret) = unwrap(blob, passphrase) ?: return false
        key.destroy()
        osSecret?.fill(0)
        true
    }

    @Suppress("RunBlocking")
    fun lock() {
        if (!isEnabled()) return
        runBlocking { lockUnderMutex() }
    }

    private suspend fun lockUnderMutex() = mutex.withLock {
        if (!isEnabled()) return@withLock
        autoLockJob?.cancel()
        DesktopMasterKey.clearMasterKey()
        AmberDesktop.evictAllAccounts()
        AmberDesktop.engine.dropPending("signer locked") { true }
        RelayConnections.disconnectIntentionally()
        state.value = Status.LOCKED
    }

    suspend fun changePassphrase(old: CharArray, new: CharArray, params: KdfParams = targetKdfParams): Boolean {
        val (changed, removedHelloKeyId) = mutex.withLock {
            val blob = readBlob() ?: return@withLock false to null
            val (key, unwrapSecret) = unwrap(blob, old) ?: return@withLock false to null
            val osSecret = unwrapSecret ?: obtainOsSecret()
            try {
                writeBlob(key, new, params, osSecret)
            } finally {
                osSecret?.fill(0)
            }
            val (_, keyId) = WindowsHelloKeyWrap.removeBlobForDisable()
            windowsHelloEnabled.value = WindowsHelloKeyWrap.isConfigured()
            DesktopMasterKey.installMasterKey(key, sourceDescription(osSecret != null))
            state.value = Status.UNLOCKED
            scheduleAutoLock()
            true to keyId
        }
        WindowsHelloKeyWrap.deletePassportKeyBestEffort(removedHelloKeyId)
        return changed
    }

    fun touch() {
        if (state.value == Status.UNLOCKED) scheduleAutoLock()
    }

    private fun scheduleAutoLock() {
        autoLockJob?.cancel()
        val minutes = SettingsStore.settings.value.autoLockMinutes
        if (minutes <= 0) return
        autoLockJob = AmberDesktop.applicationIOScope.launch {
            delay(minutes.minutes)
            AmberLogger.d("PassphraseLock", "Auto-locking after $minutes minutes")
            lockUnderMutex()
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, params: KdfParams): ByteArray {
        val generator = Argon2BytesGenerator()
        generator.init(
            Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withSalt(salt)
                .withMemoryAsKB(params.memoryKb)
                .withIterations(params.iterations)
                .withParallelism(params.parallelism)
                .build(),
        )
        val out = ByteArray(32)
        val encoder = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val encoded = ByteBuffer.allocate((passphrase.size * encoder.maxBytesPerChar()).toInt().coerceAtLeast(1))
        val encodeResult = encoder.encode(CharBuffer.wrap(passphrase), encoded, true)
        if (encodeResult.isError) encodeResult.throwException()
        if (encoder.flush(encoded).isOverflow) error("Passphrase encoding overflowed its buffer")
        encoded.flip()
        val passphraseBytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
        try {
            generator.generateBytes(passphraseBytes, out)
        } finally {
            passphraseBytes.fill(0)
            encoded.array().fill(0)
        }
        return out
    }

    private fun upgrade(
        blob: WrappedKeyBlob,
        key: SecretKey,
        passphrase: CharArray,
        unwrapSecret: ByteArray?,
        refreshInstalledKey: Boolean = true,
    ) {
        try {
            val weakKdf = blob.params.isWeakerThan(targetKdfParams)
            if (blob.osSecret && !weakKdf) return
            val osSecret = unwrapSecret?.copyOf() ?: obtainOsSecret()
            if (osSecret == null && !weakKdf) return
            try {
                writeBlob(key, passphrase, if (weakKdf) targetKdfParams else blob.params, osSecret)
            } finally {
                osSecret?.fill(0)
            }
            rebindHelloAfterMasterBlobWrite(key)
            if (refreshInstalledKey) {
                DesktopMasterKey.installMasterKey(key, sourceDescription(osSecret != null))
            }
            AmberLogger.i("PassphraseLock", "Rehashed the wrapped master key (second factor: ${osSecret != null})")
        } catch (e: Exception) {
            AmberLogger.e("PassphraseLock", "Failed to rehash the wrapped master key", e)
        }
    }

    private fun rebindHelloAfterMasterBlobWrite(key: SecretKey) {
        if (!WindowsHelloKeyWrap.isConfigured()) return
        val newHash = masterBlobSha256()
        if (newHash == null || !WindowsHelloKeyWrap.rebindToMasterBlob(key, newHash)) {
            WindowsHelloKeyWrap.clear()
            windowsHelloEnabled.value = WindowsHelloKeyWrap.isConfigured()
        }
    }

    private fun obtainOsSecret(): ByteArray? {
        loadOsSecret()?.let { return it }
        val fresh = ByteArray(OS_SECRET_SIZE).also { SecureRandom().nextBytes(it) }
        val encoded = Base64.getEncoder().withoutPadding().encodeToString(fresh)
        if (!osSecretStore.store(encoded)) return null
        val readBack = loadOsSecret()
        return if (readBack != null && readBack.contentEquals(fresh)) readBack else null
    }

    private fun loadOsSecret(): ByteArray? = osSecretStore.load()
        ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
        ?.takeIf { it.size == OS_SECRET_SIZE }

    private fun sourceDescription(osSecret: Boolean): String = if (osSecret) {
        "$SOURCE_DESCRIPTION + a secret in ${osSecretStore.description}"
    } else {
        SOURCE_DESCRIPTION
    }

    private fun helloSourceDescription(osSecret: Boolean): String = "${sourceDescription(osSecret)} + Windows Hello"

    private fun masterBlobSha256(): ByteArray? = runCatching {
        if (!blobFile.exists()) return null
        MessageDigest.getInstance("SHA-256").digest(blobFile.readBytes())
    }.getOrNull()

    private fun readBlob(): WrappedKeyBlob? = if (!blobFile.exists()) {
        null
    } else {
        try {
            AmberJson.decode<WrappedKeyBlob>(blobFile.readText()).takeIf { blob ->
                blob.version == CURRENT_VERSION
            } ?: run {
                AmberLogger.e("PassphraseLock", "Unsupported wrapped-key blob version; refusing it")
                null
            }
        } catch (e: Exception) {
            AmberLogger.e("PassphraseLock", "Corrupt wrapped-key blob", e)
            null
        }
    }

    private fun headerAad(version: Int, params: KdfParams, osSecret: Boolean): ByteArray = "amber-master-key:v$version:${params.memoryKb}:${params.iterations}:${params.parallelism}:$osSecret".toByteArray(Charsets.UTF_8)

    private fun deriveKek(passphrase: CharArray, salt: ByteArray, params: KdfParams, osSecret: ByteArray?): ByteArray {
        val stretched = deriveKey(passphrase, salt, params)
        returnArgon2MemoryToOs()
        if (osSecret == null) return stretched
        return try {
            val hkdf = HKDFBytesGenerator(SHA256Digest())
            hkdf.init(HKDFParameters(stretched, osSecret, "amber-desktop-kek-v2".toByteArray(Charsets.UTF_8)))
            ByteArray(32).also { hkdf.generateBytes(it, 0, it.size) }
        } finally {
            stretched.fill(0)
        }
    }

    private fun returnArgon2MemoryToOs() = System.gc()

    private fun writeBlob(key: SecretKey, passphrase: CharArray, params: KdfParams, osSecret: ByteArray?) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val kek = wipeableKek(deriveKek(passphrase, salt, params, osSecret))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, kek)
        cipher.updateAAD(headerAad(CURRENT_VERSION, params, osSecret != null))
        val raw = key.encoded
        val cipherText = cipher.doFinal(raw)
        raw.fill(0)
        kek.destroy()

        val encoder = Base64.getEncoder().withoutPadding()
        val blob = WrappedKeyBlob(
            version = CURRENT_VERSION,
            salt = encoder.encodeToString(salt),
            memoryKb = params.memoryKb,
            iterations = params.iterations,
            parallelism = params.parallelism,
            iv = encoder.encodeToString(cipher.iv),
            cipherText = encoder.encodeToString(cipherText),
            osSecret = osSecret != null,
        )
        AppDirs.writeAtomically(blobFile, AmberJson.encode(blob).toByteArray(Charsets.UTF_8))
    }

    private fun unwrap(blob: WrappedKeyBlob, passphrase: CharArray): Pair<WipeableAesKey, ByteArray?>? {
        val osSecret = if (blob.osSecret) {
            loadOsSecret() ?: throw OsSecretUnavailableException(osSecretStore.description)
        } else {
            null
        }
        val decoder = Base64.getDecoder()
        val kek = wipeableKek(deriveKek(passphrase, decoder.decode(blob.salt), blob.params, osSecret))
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(128, decoder.decode(blob.iv)))
            cipher.updateAAD(headerAad(blob.version, blob.params, blob.osSecret))
            val plain = cipher.doFinal(decoder.decode(blob.cipherText))
            val key = WipeableAesKey(plain)
            plain.fill(0)
            key to osSecret
        } catch (_: Exception) {
            osSecret?.fill(0)
            null
        } finally {
            kek.destroy()
        }
    }

    private fun wipeableKek(derived: ByteArray): WipeableAesKey = try {
        WipeableAesKey(derived)
    } finally {
        derived.fill(0)
    }

    private const val SOURCE_DESCRIPTION = "your passphrase (Argon2id, never stored)"
    const val OS_SECRET_ACCOUNT = "master-key-secret"
}
