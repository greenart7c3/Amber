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

/**
 * Mandatory passphrase lock: the master AES key exists on disk wrapped
 * (AES-256-GCM) under a key-encryption key derived from the user's
 * passphrase with Argon2id. The passphrase itself is never stored anywhere.
 *
 * When the OS credential store works (macOS Keychain, Windows Credential
 * Manager, Secret Service), the key-encryption key also mixes in a random
 * 256-bit secret kept there, so unwrapping needs both the passphrase and
 * that entry: a copy of the data directory alone (a backup, a synced
 * folder, a stolen disk) cannot be brute-forced offline, however weak the
 * passphrase. Without a usable credential store the passphrase is the only
 * factor; installs gain the second factor at the next unlock once the store
 * becomes available.
 *
 * On Windows 10/11, the user can additionally enable Windows Hello quick
 * unlock (`master.key.hello`, AAD-bound to `keyId` and `master.key.enc`),
 * whose wrapping key is sealed by the Microsoft Passport Key Storage Provider
 * (TPM-backed when a TPM is present) and released only upon a live PIN or
 * biometric gesture.
 *
 * Fresh installs set the passphrase before the app is usable ([Status.DISABLED]
 * is only ever that transient pre-setup state); there is no way back to
 * unprotected storage.
 *
 * While unlocked, the unwrapped master key (and the decrypted account keys)
 * live in this process's memory; locking evicts them and disconnects the
 * relay client.
 */
object PassphraseLock {
    enum class Status {
        /** Passphrase not configured yet (first run); setup is required. */
        DISABLED,

        /** Passphrase configured, master key not in memory. Nothing can be signed. */
        LOCKED,

        /** Passphrase configured and entered; master key available until lock(). */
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

    /**
     * The wrapped key needs the OS credential store's secret, but it could not
     * be read (keyring locked or unavailable, entry deleted). Distinct from a
     * wrong passphrase so the user is told what to fix.
     */
    class OsSecretUnavailableException(val storeDescription: String) : IllegalStateException("Amber's unlock secret could not be read from $storeDescription")

    val state = MutableStateFlow(if (isEnabled()) Status.LOCKED else Status.DISABLED)
    val windowsHelloEnabled = MutableStateFlow(WindowsHelloKeyWrap.isConfigured())

    /** Shortest passphrase accepted when setting or changing it. */
    const val MIN_PASSPHRASE_LENGTH = 12

    /**
     * Argon2id cost parameters, persisted per blob so they can evolve safely:
     * a blob written with weaker parameters than [targetKdfParams] is rewrapped
     * at the next unlock. The default memory cost, 256 MB, takes about 1 s on
     * a current desktop CPU.
     */
    data class KdfParams(
        val memoryKb: Int = 262144,
        val iterations: Int = 3,
        val parallelism: Int = 4,
    ) {
        fun isWeakerThan(other: KdfParams): Boolean = memoryKb < other.memoryKb || iterations < other.iterations

        companion object {
            /**
             * The defaults, with the memory cost scaled down when the JVM heap
             * could not comfortably hold it; never below the original 64 MB.
             */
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

    /**
     * On-disk wrapped master key (the only format the desktop app writes).
     * The header (version, KDF parameters, [osSecret]) is GCM associated
     * data, so it cannot be downgraded, and every ciphertext the master key
     * protects must be context-bound.
     */
    @Suppress("NoComments")
    @Serializable
    private data class WrappedKeyBlob(
        val version: Int = CURRENT_VERSION,
        val salt: String,
        val memoryKb: Int,
        val iterations: Int,
        val parallelism: Int,
        val iv: String,
        val cipherText: String,
        /** The key-encryption key also mixes in the secret from [osSecretStore]. */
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

    /** Verifies the passphrase and stores a Windows Hello-protected copy of the master key. */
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

    /** Removes the Windows Hello wrapped key; the passphrase remains required to unlock. */
    suspend fun disableWindowsHello(): Boolean {
        val (fileRemoved, keyIdToDelete) = mutex.withLock {
            val removed = WindowsHelloKeyWrap.removeBlobForDisable()
            windowsHelloEnabled.value = WindowsHelloKeyWrap.isConfigured()
            removed
        }
        WindowsHelloKeyWrap.deletePassportKeyBestEffort(keyIdToDelete)
        return fileRemoved
    }

    /** Verifies with Windows Hello and unlocks the master key without asking for the passphrase. */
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

    /**
     * Turns the lock on: wraps the current master key (creating one if this
     * is a fresh install) under the passphrase and deletes every unprotected
     * copy. The app stays unlocked afterward.
     *
     * Every account database is loaded before the blob exists: from then on
     * writes are strict, and the stores are re-encrypted from memory once
     * [isEnabled] is true.
     */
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

    /**
     * Verifies the passphrase and installs the master key. Throws
     * [OsSecretUnavailableException] when the credential store's secret is
     * needed but cannot be read.
     */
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

    /** Checks the passphrase without installing the master key. */
    suspend fun verify(passphrase: CharArray): Boolean = mutex.withLock {
        val blob = readBlob() ?: return false
        val (key, osSecret) = unwrap(blob, passphrase) ?: return false
        key.destroy()
        osSecret?.fill(0)
        true
    }

    /**
     * Evicts all key material from memory and disconnects from the relays.
     * Incoming NIP-46 requests cannot be decrypted (let alone signed) until
     * the next unlock.
     *
     * Blocks on purpose, so the lock has happened when this returns: it waits
     * for an unlock or passphrase change in flight (at most its Argon2 run)
     * instead of interleaving with it.
     */
    @Suppress("RunBlocking")
    fun lock() {
        if (!isEnabled()) return
        runBlocking { lockUnderMutex() }
    }

    /**
     * Holds the same mutex as [unlock] and [changePassphrase], so a lock can
     * neither be undone by an unlock that was mid-way (state set back to
     * UNLOCKED, key reinstalled) nor wipe the key from under one.
     */
    @Suppress("NoComments")
    private suspend fun lockUnderMutex() = mutex.withLock {
        if (!isEnabled()) return@withLock
        autoLockJob?.cancel()
        DesktopMasterKey.clearMasterKey()
        AmberDesktop.evictAllAccounts()
        AmberDesktop.engine.dropPending("signer locked") { true }
        RelayConnections.disconnectIntentionally()
        state.value = Status.LOCKED
    }

    /**
     * Rewraps the master key under a new passphrase; false when [old] is wrong.
     * It rewraps with the very secret that just unwrapped the blob: reading the
     * store again could fail now and silently drop the second factor, or
     * replace the secret the current blob still needs. Also disables Windows
     * Hello so an old Hello grant cannot outlive a passphrase rotation.
     */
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

    /** Restarts the auto-lock countdown; call on user/signing activity. */
    fun touch() {
        if (state.value == Status.UNLOCKED) scheduleAutoLock()
    }

    /**
     * The timer suspends on the mutex, so an unlock that reschedules (and so
     * cancels) it meanwhile also cancels the stale lock.
     */
    @Suppress("NoComments")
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

    @Suppress("NoComments")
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
        // Encode straight into a heap byte buffer: an intermediate String
        // would be an immutable copy whose characters could never be wiped.
        val encoder = Charsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val encoded = ByteBuffer.allocate((passphrase.size * encoder.maxBytesPerChar()).toInt().coerceAtLeast(1))
        val encodeResult = encoder.encode(CharBuffer.wrap(passphrase), encoded, true)
        if (encodeResult.isError) encodeResult.throwException()
        if (encoder.flush(encoded).isOverflow) error("Passphrase encoding overflowed its buffer")
        encoded.flip()
        // BouncyCastle needs the password as a standalone exact-size array;
        // extract it from the buffer's backing array. Both byte arrays are
        // wiped below, so no unwipeable copy of the passphrase remains.
        val passphraseBytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
        try {
            generator.generateBytes(passphraseBytes, out)
        } finally {
            passphraseBytes.fill(0)
            encoded.array().fill(0)
        }
        return out
    }

    /**
     * After an unlock: adds the credential-store secret once the store works,
     * and rehashes a blob whose Argon2id cost is below [targetKdfParams].
     * Never blocks the unlock — on failure the old blob stays valid and the
     * next unlock retries.
     */
    @Suppress("NoComments")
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
            // A blob that has the second factor keeps the exact secret that
            // unwrapped it; only a blob without one asks the store for a new one.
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

    /**
     * Returns the credential-store secret, creating it on first use, or null
     * when the store is unavailable. Only for adding the second factor to a
     * blob that has none: it may replace the stored secret, which a blob
     * that already uses one still needs. A new secret is only trusted once it
     * reads back, so a store that accepts writes it cannot return never
     * locks the user out.
     */
    @Suppress("NoComments")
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

    @Suppress("NoComments")
    private fun readBlob(): WrappedKeyBlob? = if (!blobFile.exists()) {
        null
    } else {
        try {
            AmberJson.decode<WrappedKeyBlob>(blobFile.readText()).takeIf { blob ->
                // The desktop app has no released predecessor: only the current
                // blob format is honored, and anything else is treated as a
                // tampered file rather than migrated.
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

    /** Authenticates the blob header, so neither the version nor the factors can be downgraded. */
    @Suppress("NoComments")
    private fun headerAad(version: Int, params: KdfParams, osSecret: Boolean): ByteArray = "amber-master-key:v$version:${params.memoryKb}:${params.iterations}:${params.parallelism}:$osSecret".toByteArray(Charsets.UTF_8)

    /** Argon2id(passphrase), combined with the credential-store secret via HKDF-SHA256 when present. */
    @Suppress("NoComments")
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

    /**
     * Argon2id fills [KdfParams.memoryKb] of heap (256 MB by default). G1 grows
     * the heap for it and, in an app that then sits idle, never collects
     * again, so the process would keep that memory until it quits. A full GC
     * right after the derivation shrinks the heap back.
     */
    @Suppress("NoComments")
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

    /**
     * The master key, plus the credential-store secret that unwrapped it (null
     * for a blob without the second factor), so a rewrap reuses that exact
     * secret; the caller wipes it.
     */
    @Suppress("NoComments")
    private fun unwrap(blob: WrappedKeyBlob, passphrase: CharArray): Pair<WipeableAesKey, ByteArray?>? {
        // Checked before the (slow) Argon2 run, and reported separately from a
        // wrong passphrase.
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
            val key = WipeableAesKey(plain) // copies the input
            plain.fill(0)
            key to osSecret
        } catch (_: Exception) {
            osSecret?.fill(0)
            null // wrong passphrase or tampered header (GCM tag mismatch)
        } finally {
            kek.destroy()
        }
    }

    /** Moves derived key bytes into a [WipeableAesKey] (SecretKeySpec would keep an unwipeable copy). */
    @Suppress("NoComments")
    private fun wipeableKek(derived: ByteArray): WipeableAesKey = try {
        WipeableAesKey(derived)
    } finally {
        derived.fill(0)
    }

    private const val SOURCE_DESCRIPTION = "your passphrase (Argon2id, never stored)"
    const val OS_SECRET_ACCOUNT = "master-key-secret"
}
