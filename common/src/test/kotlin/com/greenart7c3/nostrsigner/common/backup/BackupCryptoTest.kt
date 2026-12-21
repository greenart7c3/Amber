package com.greenart7c3.nostrsigner.common.backup

import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip06KeyDerivation.Nip06
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCryptoTest {
    private val mnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private val otherMnemonic = "legal winner thank year wave sausage worth useful legal winner thank yellow"

    @Test
    fun backupKeyDerivationIsDeterministicAndDistinctFromIdentity() {
        val identity = KeyPair().privKey!!
        val first = backupKeyPair(identity)
        val second = backupKeyPair(identity)
        assertTrue(first.privKey.contentEquals(second.privKey))
        assertFalse(first.privKey.contentEquals(identity))
    }

    @Test
    fun payloadEncryptsAndDecryptsRoundTripAndRejectsWrongKeyOrTamper() = runBlocking {
        val identity = KeyPair()
        val other = KeyPair()
        val payload = BackupPayload(
            version = 1,
            timestamp = 1_700_000_000L,
            applications = listOf(
                BackupApplication(
                    key = "a".repeat(64),
                    name = "Test App",
                    relays = listOf("wss://relay.example.com/"),
                    url = "https://example.com",
                    icon = "",
                    description = "",
                    pubKey = identity.pubKey.toHexKey(),
                    isConnected = true,
                    secret = "secret",
                    useSecret = true,
                    signPolicy = 1,
                    deleteAfter = 0L,
                    lastUsed = 1_700_000_000L,
                    localKey = KeyPair().privKey!!.toHexKey(),
                    permissions = listOf(
                        BackupPermission("sign_event", 1, true, 4, Long.MAX_VALUE / 1000, 0L),
                    ),
                ),
            ),
        )

        val encrypted = encryptBackupPayload(payload, identity.privKey!!)
        val decrypted = decryptBackupPayload(encrypted, identity.privKey!!)
        assertEquals(payload, decrypted)

        assertNull(decryptBackupPayload(encrypted, other.privKey!!))
        assertNull(decryptBackupContent("not-nip44", identity.privKey!!))

        val badJson = NostrSignerInternal(backupKeyPair(identity.privKey!!)).let { signer ->
            signer.nip44Encrypt("{not-json", signer.pubKey)
        }
        assertNotNull(decryptBackupContent(badJson, identity.privKey!!))
        assertNull(decryptBackupPayload(badJson, identity.privKey!!))
    }

    @Test
    fun seedWordsValidationAcceptsMatchingMnemonicAndRejectsMismatchOrGarbage() = runBlocking {
        val privKey = Nip06().privateKeyFromMnemonic(mnemonic)
        val privHex = privKey.toHexKey()
        val signer = NostrSignerInternal(KeyPair(privKey = privKey))

        assertTrue(isValidRecoveryPhrase(mnemonic))
        assertFalse(isValidRecoveryPhrase("not a mnemonic"))
        assertTrue(recoveryPhraseMatchesKey(mnemonic, privHex))
        assertFalse(recoveryPhraseMatchesKey(otherMnemonic, privHex))

        val encryptedValid = signer.nip44Encrypt(mnemonic, signer.pubKey)
        assertEquals(mnemonic, decryptAndValidateSeedWords(encryptedValid, signer, privHex))

        val encryptedOther = signer.nip44Encrypt(otherMnemonic, signer.pubKey)
        assertNull(decryptAndValidateSeedWords(encryptedOther, signer, privHex))

        val encryptedGarbage = signer.nip44Encrypt("hello world", signer.pubKey)
        assertNull(decryptAndValidateSeedWords(encryptedGarbage, signer, privHex))

        assertNull(decryptAndValidateSeedWords("not-ciphertext", signer, privHex))
        assertNull(decryptAndValidateSeedWords("", signer, privHex))
        assertNull(decryptAndValidateSeedWords(null, signer, privHex))
    }
}
