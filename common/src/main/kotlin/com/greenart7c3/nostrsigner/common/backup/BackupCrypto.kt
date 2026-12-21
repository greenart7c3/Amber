package com.greenart7c3.nostrsigner.common.backup

import com.vitorpamplona.crypto.kdf.Hkdf
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip06KeyDerivation.Nip06
import com.vitorpamplona.quartz.utils.Secp256k1Instance
import kotlinx.coroutines.CancellationException

private val BACKUP_KEY_SALT = "amber-app-backup-salt-v1".encodeToByteArray()
private val BACKUP_KEY_INFO = "amber-app-backup-key".encodeToByteArray()
private val backupHkdf = Hkdf()

fun backupKeyPair(identityPrivKey: ByteArray): KeyPair {
    val prk = backupHkdf.extract(identityPrivKey, BACKUP_KEY_SALT)
    try {
        var counter = 1
        while (true) {
            val okm = backupHkdf.expand(prk, BACKUP_KEY_INFO + byteArrayOf(counter.toByte()), 32)
            if (Secp256k1Instance.isPrivateKeyValid(okm)) return KeyPair(privKey = okm)
            okm.fill(0)
            counter++
            check(counter < 256) { "ApplicationBackup: could not derive a valid backup key" }
        }
    } finally {
        prk.fill(0)
    }
}

suspend fun encryptBackupPayload(payload: BackupPayload, identityPrivKey: ByteArray): String {
    val keyPair = backupKeyPair(identityPrivKey)
    return try {
        val signer = NostrSignerInternal(keyPair)
        signer.nip44Encrypt(BackupPayload.toJson(payload), keyPair.pubKey.toHexKey())
    } finally {
        keyPair.privKey?.fill(0)
    }
}

suspend fun decryptBackupContent(content: String, identityPrivKey: ByteArray): String? {
    val keyPair = backupKeyPair(identityPrivKey)
    return try {
        val signer = NostrSignerInternal(keyPair)
        signer.nip44Decrypt(content, keyPair.pubKey.toHexKey())
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        if (e is SecurityException || e is IllegalStateException) throw e
        null
    } finally {
        keyPair.privKey?.fill(0)
    }
}

suspend fun decryptBackupPayload(content: String, identityPrivKey: ByteArray): BackupPayload? {
    val json = decryptBackupContent(content, identityPrivKey) ?: return null
    return try {
        BackupPayload.fromJson(json)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        null
    }
}

fun isValidRecoveryPhrase(seedWords: String): Boolean = Nip06().isValidMnemonic(seedWords)

fun recoveryPhraseMatchesKey(seedWords: String, expectedPrivKeyHex: String): Boolean {
    val derived = Nip06().privateKeyFromMnemonic(seedWords)
    return try {
        derived.toHexKey().equals(expectedPrivKeyHex, ignoreCase = true)
    } finally {
        derived.fill(0)
    }
}

suspend fun decryptAndValidateSeedWords(
    encryptedSeedWords: String?,
    signer: NostrSignerInternal,
    expectedPrivKeyHex: String,
): String? {
    if (encryptedSeedWords.isNullOrBlank()) return null
    val decrypted = try {
        signer.nip44Decrypt(encryptedSeedWords, signer.pubKey)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        return null
    }
    if (!isValidRecoveryPhrase(decrypted)) return null
    if (!recoveryPhraseMatchesKey(decrypted, expectedPrivKeyHex)) return null
    return decrypted
}
