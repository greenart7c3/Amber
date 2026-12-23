package com.greenart7c3.nostrsigner.common.backup

import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip06KeyDerivation.Nip06
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupFileCodecTest {
    private val mnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    @Test
    fun passwordValidationAndBackupFilenameMatchExpectedRules() {
        assertEquals(BackupPasswordError.REQUIRED, validateBackupPassword("", ""))
        assertEquals(BackupPasswordError.REQUIRED, validateBackupPassword("   ", "   "))
        assertEquals(BackupPasswordError.TOO_SHORT, validateBackupPassword("1234567", "1234567"))
        assertEquals(BackupPasswordError.MISMATCH, validateBackupPassword("12345678", "87654321"))
        assertNull(validateBackupPassword("12345678", "12345678"))
        assertEquals("amber_backup_20261221_101500.jsonl", backupFilename("20261221_101500"))
    }

    @Test
    fun inspectClassifiesEmptyOversizedUnsupportedAndValidFiles() = runBlocking {
        assertEquals(BackupInspectionResult.Empty, inspectBackupFile("   \n\t\n"))
        assertTrue(inspectBackupFile("x", byteLength = MAX_BACKUP_FILE_BYTES + 1) is BackupInspectionResult.TooLarge)
        assertEquals(BackupInspectionResult.UnsupportedFormat, inspectBackupFile("not a backup file"))

        val v2Line = """{"version":"2.0","exportDate":1,"npub":"npub1x","name":"","nsec":"ncryptsec1abc","seedWords":"","signPolicy":1,"picture":null,"didBackup":true}"""
        assertEquals(BackupInspectionResult.UnsupportedVersion("2.0"), inspectBackupFile(v2Line))

        val ncryptsec = Nip49().encrypt(KeyPair().privKey!!.toHexKey(), "strongpass123", logn = TEST_LOG_N)
        val inspectedNcryptsec = inspectBackupFile("\uFEFF$ncryptsec\n") as BackupInspectionResult.Ready
        assertEquals(BackupFileFormat.NCRYPTSEC, inspectedNcryptsec.parsed.format)
        assertEquals(1, inspectedNcryptsec.parsed.lines.size)
    }

    private fun samplePayload(ownerHex: String, localKey: String) = BackupPayload(
        timestamp = 1_700_000_000L,
        applications = listOf(
            BackupApplication(
                key = "b".repeat(64),
                name = "Damus",
                relays = listOf("wss://relay.damus.io/"),
                url = "https://damus.io",
                icon = "",
                description = "",
                pubKey = ownerHex,
                isConnected = true,
                secret = "sec",
                useSecret = true,
                signPolicy = 1,
                deleteAfter = 0L,
                lastUsed = 1_700_000_000L,
                localKey = localKey,
                permissions = listOf(BackupPermission("SIGN_EVENT", 1, true, 4, Long.MAX_VALUE / 1000, 0L)),
            ),
        ),
    )

    @Test
    fun jsonlWithoutAppsOmitsApplicationsField() = runBlocking {
        val privKey = Nip06().privateKeyFromMnemonic(mnemonic)
        val withoutApps = encodeAccountBackupEntry(
            privKey = privKey,
            name = "Alice",
            picture = null,
            signPolicy = 1,
            didBackup = true,
            seedWords = mnemonic,
            password = "password123",
            applications = null,
            exportDate = 1_700_000_000L,
            logn = TEST_LOG_N,
        )
        assertFalse(AccountExportData.toJson(withoutApps).contains("\"applications\""))
    }

    @Test
    fun jsonlRoundTripWithEmbeddedAppsAndSeedWordsWorks() = runBlocking {
        val privKey = Nip06().privateKeyFromMnemonic(mnemonic)
        val keyPair = KeyPair(privKey = privKey)
        val payload = samplePayload(keyPair.pubKey.toHexKey(), KeyPair().privKey!!.toHexKey())
        val withApps = encodeAccountBackupEntry(
            privKey = privKey,
            name = "Alice",
            picture = "https://example.com/p.png",
            signPolicy = 0,
            didBackup = true,
            seedWords = mnemonic,
            password = "password123",
            applications = payload,
            exportDate = 1_700_000_000L,
            logn = TEST_LOG_N,
        )
        val jsonLine = AccountExportData.toJson(withApps)
        assertTrue(jsonLine.contains("\"applications\""))

        val inspected = inspectBackupFile("\uFEFF$jsonLine\n") as BackupInspectionResult.Ready
        assertEquals(BackupFileFormat.JSONL, inspected.parsed.format)
        assertEquals(BackupDecryptResult.WrongPassword, decryptBackupFile(inspected.parsed, "wrong-password"))

        val progress = mutableListOf<Pair<Int, Int>>()
        val decrypted = decryptBackupFile(inspected.parsed, "password123") { cur, tot -> progress.add(cur to tot) }
            as BackupDecryptResult.Success
        assertEquals(listOf(1 to 1), progress)
        val account = decrypted.accounts.single()
        assertEquals(keyPair.pubKey.toNpub(), account.npub)
        assertEquals("Alice", account.name)
        assertEquals("https://example.com/p.png", account.picture)
        assertEquals(0, account.signPolicy)
        assertEquals(mnemonic, account.seedWords)
        assertFalse(account.appDecryptFailed)
        assertEquals(payload, account.applications)
        assertTrue(account.privKeyCopy().contentEquals(privKey))
        decrypted.wipeAll()
        assertTrue(account.privKeyCopy().all { it == 0.toByte() })
    }

    @Test
    fun handlesStaleNpubDuplicateAccountsClampedPolicyPartialLinesAndBadAppCiphertext() = runBlocking {
        val kp1 = KeyPair()
        val kp2 = KeyPair()
        val entry1 = encodeAccountBackupEntry(
            privKey = kp1.privKey!!,
            name = "First",
            picture = null,
            signPolicy = 1,
            didBackup = true,
            seedWords = null,
            password = "password123",
            logn = TEST_LOG_N,
        ).copy(
            npub = kp2.pubKey.toNpub(),
            signPolicy = 99,
            applications = "corrupt-ciphertext",
        )
        val duplicateEntry = encodeAccountBackupEntry(
            privKey = kp1.privKey!!,
            name = "Duplicate",
            picture = null,
            signPolicy = 2,
            didBackup = false,
            seedWords = null,
            password = "password123",
            logn = TEST_LOG_N,
        )
        val wrongPasswordEntry = encodeAccountBackupEntry(
            privKey = kp2.privKey!!,
            name = "OtherPass",
            picture = null,
            signPolicy = 1,
            didBackup = true,
            seedWords = null,
            password = "otherpassword",
            logn = TEST_LOG_N,
        )

        val fileContent = listOf(
            AccountExportData.toJson(entry1),
            "not-valid-json",
            AccountExportData.toJson(duplicateEntry),
            AccountExportData.toJson(wrongPasswordEntry),
        ).joinToString("\n")

        val inspected = inspectBackupFile(fileContent) as BackupInspectionResult.Ready
        assertEquals(listOf(2), inspected.parsed.invalidLines)

        val result = decryptBackupFile(inspected.parsed, "password123") as BackupDecryptResult.Success
        assertEquals(listOf(2, 4), result.failedLines)
        assertEquals(1, result.accounts.size)
        val restored = result.accounts.single()
        assertEquals(kp1.pubKey.toNpub(), restored.npub)
        assertTrue(restored.npubMismatchedMetadata)
        assertEquals(SIGN_POLICY_MANUAL, restored.signPolicy)
        assertTrue(restored.appDecryptFailed)
        assertNull(restored.applications)
        result.wipeAll()
    }

    @Test
    fun ncryptsecFileDecryptsCleanly() = runBlocking {
        val kp = KeyPair()
        val ncryptsec = Nip49().encrypt(kp.privKey!!.toHexKey(), "secretpass", logn = TEST_LOG_N)
        val inspected = inspectBackupFile("$ncryptsec\n") as BackupInspectionResult.Ready
        val result = decryptBackupFile(inspected.parsed, "secretpass") as BackupDecryptResult.Success
        assertEquals(1, result.accounts.size)
        assertEquals(kp.pubKey.toNpub(), result.accounts.single().npub)
        assertNotNull(result.accounts.single().privKeyCopy())
        result.wipeAll()
    }

    @Test
    fun mixedVersionJsonlTracksUnsupportedVersionLineAsInvalidAndEncodeFailsClosed() = runBlocking {
        val kp = KeyPair()
        val encoded = encodeAccountBackupEntry(
            privKey = kp.privKey!!,
            name = "V1",
            picture = null,
            signPolicy = 99,
            didBackup = true,
            seedWords = null,
            password = "password123",
            logn = TEST_LOG_N,
        )
        assertEquals(SIGN_POLICY_MANUAL, encoded.signPolicy)

        val v2Line = """{"version":"2.0","exportDate":1,"npub":"npub1x","name":"","nsec":"ncryptsec1abc","seedWords":"","signPolicy":1,"picture":null,"didBackup":true}"""
        val inspected = inspectBackupFile("${AccountExportData.toJson(encoded)}\n$v2Line") as BackupInspectionResult.Ready
        assertEquals(listOf(2), inspected.parsed.invalidLines)

        val decrypted = decryptBackupFile(inspected.parsed, "password123") as BackupDecryptResult.Success
        assertEquals(listOf(2), decrypted.failedLines)
        assertEquals(1, decrypted.accounts.size)
        decrypted.wipeAll()
    }

    @Test
    fun cancellationDuringDecryptRethrowsCleanlyWithoutLeaking() = runBlocking {
        val kp1 = KeyPair()
        val kp2 = KeyPair()
        val line1 = AccountExportData.toJson(encodeAccountBackupEntry(kp1.privKey!!, "One", null, 1, true, null, "password123", logn = TEST_LOG_N))
        val line2 = AccountExportData.toJson(encodeAccountBackupEntry(kp2.privKey!!, "Two", null, 1, true, null, "password123", logn = TEST_LOG_N))
        val inspected = inspectBackupFile("$line1\n$line2") as BackupInspectionResult.Ready

        var cancelled = false
        try {
            decryptBackupFile(inspected.parsed, "password123") { current, _ ->
                if (current == 2) throw CancellationException("cancelled mid-decrypt")
            }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun encodeAccountBackupEntryDefaultsToProductionNip49LogN() = runBlocking {
        assertEquals(16, Nip49.DEFAULT_LOG_N)
        val kp = KeyPair()
        val encoded = encodeAccountBackupEntry(
            privKey = kp.privKey!!,
            name = "DefaultCost",
            picture = null,
            signPolicy = 1,
            didBackup = true,
            seedWords = null,
            password = "password123",
        )
        val info = Nip49.EncryptedInfo.decodePayload(encoded.nsec)
        assertNotNull(info)
        assertEquals(Nip49.DEFAULT_LOG_N.toByte(), info!!.logn)
    }

    @Test
    fun decryptReturnsFailedWhenFileHasInvalidLinesAndAllValidLinesFailToDecrypt() = runBlocking {
        val kp = KeyPair()
        val encoded = encodeAccountBackupEntry(
            privKey = kp.privKey!!,
            name = "Mixed",
            picture = null,
            signPolicy = 1,
            didBackup = true,
            seedWords = null,
            password = "password123",
            logn = TEST_LOG_N,
        )
        val inspected = inspectBackupFile("${AccountExportData.toJson(encoded)}\nnot-valid-jsonl") as BackupInspectionResult.Ready
        val result = decryptBackupFile(inspected.parsed, "wrong-password") as BackupDecryptResult.Failed
        assertEquals(listOf(1, 2), result.failedLines)
    }

    private companion object {
        const val TEST_LOG_N = 10
    }
}
