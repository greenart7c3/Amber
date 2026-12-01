package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.AmberJson
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable

internal object WindowsHelloKeyWrap {
    @Serializable
    internal data class HelloKeyBlob(
        val version: Int = BLOB_VERSION,
        val keyId: String,
        val wrappedKey: String,
        val iv: String,
        val cipherText: String,
    )

    internal sealed class PrepareWrapResult {
        data class Ready(val pending: PendingWrap) : PrepareWrapResult()

        data object Canceled : PrepareWrapResult()

        data object Unavailable : PrepareWrapResult()

        data object Failed : PrepareWrapResult()
    }

    internal class PendingWrap(
        val keyId: String,
        val kek: WipeableAesKey,
        val wrappedKek: ByteArray,
    ) {
        fun destroy() {
            kek.destroy()
            wrappedKek.fill(0)
        }
    }

    internal data class CommitResult(
        val stored: Boolean,
        val keyIdToDelete: String?,
    )

    internal sealed class ReadBlobResult {
        data class Ready(val blob: HelloKeyBlob) : ReadBlobResult()

        data object KeyMissing : ReadBlobResult()

        data class BlobCorrupt(val keyIdToDelete: String?) : ReadBlobResult()
    }

    internal sealed class UnwrapResult {
        data class Success(val key: WipeableAesKey) : UnwrapResult()

        data object Canceled : UnwrapResult()

        data object KeyMissing : UnwrapResult()

        data object BlobCorrupt : UnwrapResult()

        data object Unavailable : UnwrapResult()

        data object Failed : UnwrapResult()
    }

    internal const val BLOB_VERSION = 1
    private const val KEY_SIZE = 32
    private const val KEY_ID_BYTES = 16
    private const val GCM_TAG_BITS = 128

    private val blobFile: File get() = File(AppDirs.dataDir, "master.key.hello")

    internal var writeBlobBytes: (File, ByteArray) -> Unit = AppDirs::writeAtomically

    fun isConfigured(): Boolean = blobFile.exists()

    fun prepareWrap(reason: String): PrepareWrapResult {
        val keyId = randomHex(KEY_ID_BYTES)
        val kekBytes = ByteArray(KEY_SIZE).also { SecureRandom().nextBytes(it) }
        return try {
            when (val wrapped = WindowsHello.createAndWrapKey(keyId, kekBytes, reason)) {
                is HelloKeyOpResult.Success -> PrepareWrapResult.Ready(
                    PendingWrap(keyId = keyId, kek = WipeableAesKey(kekBytes), wrappedKek = wrapped.value),
                )
                HelloKeyOpResult.Canceled -> {
                    deletePassportKeyBestEffort(keyId)
                    PrepareWrapResult.Canceled
                }
                HelloKeyOpResult.Unavailable -> {
                    deletePassportKeyBestEffort(keyId)
                    PrepareWrapResult.Unavailable
                }
                HelloKeyOpResult.KeyMissing,
                HelloKeyOpResult.Failed,
                -> {
                    deletePassportKeyBestEffort(keyId)
                    PrepareWrapResult.Failed
                }
            }
        } finally {
            kekBytes.fill(0)
        }
    }

    fun commitWrap(
        pending: PendingWrap,
        masterKey: SecretKey,
        masterBlobHash: ByteArray,
    ): CommitResult {
        val previousKeyId = readBlobWithoutQuarantine()?.keyId
        return try {
            val bytes = encodeEncryptedBlob(pending.keyId, pending.wrappedKek, masterKey, pending.kek, masterBlobHash)
            writeBlobBytes(blobFile, bytes)
            CommitResult(
                stored = true,
                keyIdToDelete = previousKeyId?.takeIf { it != pending.keyId },
            )
        } catch (e: Exception) {
            AmberLogger.e("WindowsHelloKeyWrap", "Failed to write Windows Hello wrapped key", e)
            CommitResult(stored = false, keyIdToDelete = pending.keyId)
        } finally {
            pending.destroy()
        }
    }

    fun rebindToMasterBlob(masterKey: SecretKey, newMasterBlobHash: ByteArray): Boolean {
        val existing = readBlobWithoutQuarantine() ?: return true
        val kekBytes = ByteArray(KEY_SIZE).also { SecureRandom().nextBytes(it) }
        return try {
            val wrapped = WindowsHello.wrapWithExistingKey(existing.keyId, kekBytes)
            if (wrapped !is HelloKeyOpResult.Success) return false
            val kek = WipeableAesKey(kekBytes)
            try {
                val bytes = encodeEncryptedBlob(existing.keyId, wrapped.value, masterKey, kek, newMasterBlobHash)
                writeBlobBytes(blobFile, bytes)
                true
            } finally {
                kek.destroy()
            }
        } catch (e: Exception) {
            AmberLogger.e("WindowsHelloKeyWrap", "Failed to rebind Windows Hello key blob", e)
            false
        } finally {
            kekBytes.fill(0)
        }
    }

    fun readBlobForUnwrap(): ReadBlobResult {
        if (!blobFile.exists()) return ReadBlobResult.KeyMissing
        return try {
            val decoded = AmberJson.decode<HelloKeyBlob>(blobFile.readText())
            if (isValidBlob(decoded)) {
                ReadBlobResult.Ready(decoded)
            } else {
                AmberLogger.e("WindowsHelloKeyWrap", "Unsupported Windows Hello key blob")
                quarantineBlobFile()
                ReadBlobResult.BlobCorrupt(decoded.keyId.takeIf { it.isNotBlank() })
            }
        } catch (e: Exception) {
            AmberLogger.e("WindowsHelloKeyWrap", "Corrupt Windows Hello wrapped-key blob", e)
            quarantineBlobFile()
            ReadBlobResult.BlobCorrupt(keyIdToDelete = null)
        }
    }

    fun unwrap(
        blob: HelloKeyBlob,
        masterBlobHash: ByteArray,
        reason: String,
    ): UnwrapResult {
        val wrappedBytes = runCatching { Base64.getDecoder().decode(blob.wrappedKey) }.getOrNull()
        if (wrappedBytes == null) {
            quarantineBlobAndDeleteKey(blob.keyId)
            return UnwrapResult.BlobCorrupt
        }
        return when (val helloResult = WindowsHello.unwrapKey(blob.keyId, wrappedBytes, reason)) {
            is HelloKeyOpResult.Success -> decryptWithUnwrappedKek(blob, helloResult.value, masterBlobHash)
            HelloKeyOpResult.Canceled -> UnwrapResult.Canceled
            HelloKeyOpResult.KeyMissing -> UnwrapResult.KeyMissing
            HelloKeyOpResult.Unavailable -> UnwrapResult.Unavailable
            HelloKeyOpResult.Failed -> UnwrapResult.Failed
        }
    }

    fun removeBlobForDisable(): Pair<Boolean, String?> {
        val existingKeyId = readBlobWithoutQuarantine()?.keyId
        val fileRemoved = !blobFile.exists() || blobFile.delete()
        return fileRemoved to existingKeyId
    }

    fun deletePassportKeyBestEffort(keyId: String?) {
        if (keyId != null && !WindowsHello.deleteKey(keyId)) {
            AmberLogger.d("WindowsHelloKeyWrap", "Could not remove Windows Hello key $keyId from Passport KSP")
        }
    }

    fun clear(): Boolean {
        val (fileRemoved, existingKeyId) = removeBlobForDisable()
        deletePassportKeyBestEffort(existingKeyId)
        return fileRemoved
    }

    private fun decryptWithUnwrappedKek(
        blob: HelloKeyBlob,
        kekBytes: ByteArray,
        masterBlobHash: ByteArray,
    ): UnwrapResult {
        if (kekBytes.size != KEY_SIZE) {
            kekBytes.fill(0)
            quarantineBlobAndDeleteKey(blob.keyId)
            return UnwrapResult.BlobCorrupt
        }
        val kek = WipeableAesKey(kekBytes)
        kekBytes.fill(0)
        return try {
            val decoder = Base64.getDecoder()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(GCM_TAG_BITS, decoder.decode(blob.iv)))
            cipher.updateAAD(blobAad(blob.keyId, masterBlobHash))
            val plain = cipher.doFinal(decoder.decode(blob.cipherText))
            try {
                if (plain.size != KEY_SIZE) {
                    quarantineBlobAndDeleteKey(blob.keyId)
                    UnwrapResult.BlobCorrupt
                } else {
                    UnwrapResult.Success(WipeableAesKey(plain))
                }
            } finally {
                plain.fill(0)
            }
        } catch (e: Exception) {
            AmberLogger.e("WindowsHelloKeyWrap", "Failed to unwrap Windows Hello key blob", e)
            quarantineBlobAndDeleteKey(blob.keyId)
            UnwrapResult.BlobCorrupt
        } finally {
            kek.destroy()
        }
    }

    private fun encodeEncryptedBlob(
        keyId: String,
        wrappedKek: ByteArray,
        masterKey: SecretKey,
        kek: SecretKey,
        masterBlobHash: ByteArray,
    ): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, kek)
        cipher.updateAAD(blobAad(keyId, masterBlobHash))
        val raw = masterKey.encoded
        val cipherText = try {
            cipher.doFinal(raw)
        } finally {
            raw.fill(0)
        }
        val encoder = Base64.getEncoder().withoutPadding()
        val blob = HelloKeyBlob(
            version = BLOB_VERSION,
            keyId = keyId,
            wrappedKey = encoder.encodeToString(wrappedKek),
            iv = encoder.encodeToString(cipher.iv),
            cipherText = encoder.encodeToString(cipherText),
        )
        return AmberJson.encode(blob).toByteArray(Charsets.UTF_8)
    }

    private fun readBlobWithoutQuarantine(): HelloKeyBlob? {
        if (!blobFile.exists()) return null
        return runCatching { AmberJson.decode<HelloKeyBlob>(blobFile.readText()) }
            .getOrNull()
            ?.takeIf(::isValidBlob)
    }

    private fun isValidBlob(blob: HelloKeyBlob): Boolean {
        val fields = listOf(blob.keyId, blob.wrappedKey, blob.iv, blob.cipherText)
        if (blob.version != BLOB_VERSION || fields.any { it.isBlank() }) return false
        val decoder = Base64.getDecoder()
        return runCatching {
            decoder.decode(blob.wrappedKey).isNotEmpty() &&
                decoder.decode(blob.iv).isNotEmpty() &&
                decoder.decode(blob.cipherText).isNotEmpty()
        }.getOrDefault(false)
    }

    private fun quarantineBlobFile() {
        if (blobFile.exists()) {
            val moved = AppDirs.quarantine(blobFile)
            AmberLogger.e(
                "WindowsHelloKeyWrap",
                "Quarantined unreadable Windows Hello blob to ${moved?.name ?: "failed to move"}",
            )
        }
    }

    private fun quarantineBlobAndDeleteKey(keyId: String?) {
        quarantineBlobFile()
        deletePassportKeyBestEffort(keyId)
    }

    private fun blobAad(keyId: String, masterBlobHash: ByteArray): ByteArray {
        val hexHash = masterBlobHash.joinToString("") { "%02x".format(it) }
        return "amber-master-key-hello:v$BLOB_VERSION:$keyId:$hexHash".toByteArray(Charsets.UTF_8)
    }

    private fun randomHex(bytes: Int): String = ByteArray(bytes)
        .also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }
}
