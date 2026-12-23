package com.greenart7c3.nostrsigner.ui

import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupDecryptResult
import com.greenart7c3.nostrsigner.common.backup.BackupFileFormat
import com.greenart7c3.nostrsigner.common.backup.BackupInspectionResult
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.common.backup.DecryptedBackupAccount
import com.greenart7c3.nostrsigner.common.backup.ParsedBackupFile
import com.greenart7c3.nostrsigner.common.backup.ParsedBackupLine
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.backup_accounts_found
import com.greenart7c3.nostrsigner.commonsui.backup_error_empty
import com.greenart7c3.nostrsigner.commonsui.backup_error_wrong_password
import com.greenart7c3.nostrsigner.commonsui.restore_failed
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.service.AccountExportService
import com.greenart7c3.nostrsigner.service.AndroidFileInspectResult
import com.greenart7c3.nostrsigner.service.AndroidRestoreSelection
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip06KeyDerivation.Nip06
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip19Bech32.toNsec
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginViewModelsTest {
    private val keyPair = KeyPair()
    private val privHex = keyPair.privKey!!.toHexKey()
    private val pubHex = keyPair.pubKey.toHexKey()
    private val phrase = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    @Test
    fun `nsec, hex and ncryptsec keys give the same key pair`() {
        assertEquals(pubHex, parseLoginKey(keyPair.privKey!!.toNsec(), "").first?.pubKey?.toHexKey())
        assertEquals(pubHex, parseLoginKey(privHex, "").first?.pubKey?.toHexKey())
        val ncryptsec = Nip49().encrypt(privHex, "hunter2", logn = TEST_LOG_N)
        assertEquals(pubHex, parseLoginKey(ncryptsec, "hunter2").first?.pubKey?.toHexKey())
    }

    @Test
    fun `a wrong password or garbage is refused with a reason`() {
        val wrongPassword = parseLoginKey(Nip49().encrypt(privHex, "hunter2", logn = TEST_LOG_N), "nope")
        assertNull(wrongPassword.first)
        assertTrue(wrongPassword.second.isNotBlank())
        assertNull(parseLoginKey("not a key", "").first)
    }

    @Test
    fun `a recovery phrase derives the key of the chosen account index`() {
        val first = parseLoginKey(phrase, "", 0).first!!.privKey!!.toHexKey()
        val second = parseLoginKey(phrase, "", 1).first!!.privKey!!.toHexKey()
        assertEquals(Nip06().privateKeyFromMnemonic(phrase, 0).toHexKey(), first)
        assertNotEquals(first, second)
    }

    @Test
    fun `pasted keys lose invisible characters, case and surrounding spaces`() {
        assertEquals("nsec1abc", normalizeKeyInput("​  NSEC1abc\n "))
    }

    @Test
    fun `a new key has twelve distinct words and the key they derive`() {
        val newKey = generateNewKey()
        assertEquals(12, newKey.seedWords.size)
        assertEquals(Nip06().privateKeyFromMnemonic(newKey.seedWords.joinToString(" ")).toHexKey(), newKey.keyPair.privKey!!.toHexKey())
    }

    @Test
    fun `only orbot uses the typed port, and it must be a number`() {
        assertEquals(9050, proxyPortFor(TorMode.BUILTIN, "abc"))
        assertEquals(9050, proxyPortFor(TorMode.DISABLED, ""))
        assertEquals(9150, proxyPortFor(TorMode.ORBOT, "9150"))
        assertNull(proxyPortFor(TorMode.ORBOT, "nine"))
    }

    private fun importViewModel() = AccountImportViewModel(mockk(relaxed = true), CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun `inspection populates parsed file on ready and reports errors cleanly`() {
        val viewModel = importViewModel()
        val parsed = ParsedBackupFile(BackupFileFormat.NCRYPTSEC, listOf(ParsedBackupLine(1, ncryptsec = "ncryptsec1abc")))

        viewModel.applyInspection(AndroidFileInspectResult.Inspected("backup.jsonl", BackupInspectionResult.Ready(parsed)))
        assertEquals(parsed, viewModel.parsedFile.value)
        assertEquals(BackupUiText(Res.string.backup_accounts_found, listOf(1, "backup.jsonl")), viewModel.statusMessage.value)
        assertNull(viewModel.errorMessage.value)

        viewModel.reset()
        viewModel.applyInspection(AndroidFileInspectResult.Inspected("empty.jsonl", BackupInspectionResult.Empty))
        assertNull(viewModel.parsedFile.value)
        assertEquals(BackupUiText(Res.string.backup_error_empty), viewModel.errorMessage.value)
    }

    @Test
    fun `decrypt result exposes accounts for selective restore and wipes keys on reset`() {
        mockkObject(SavedAccounts)
        try {
            every { SavedAccounts.all(any()) } returns emptyList()
            val viewModel = importViewModel()
            val secretCopy = keyPair.privKey!!.copyOf()
            val decrypted = DecryptedBackupAccount(
                npub = keyPair.pubKey.toNpub(),
                hexKey = pubHex,
                privKey = secretCopy,
                name = "Alice",
                picture = "",
                signPolicy = 1,
                didBackup = true,
                seedWords = null,
                applications = null,
                appDecryptFailed = false,
            )

            viewModel.applyDecryptResult(BackupDecryptResult.Success(listOf(decrypted), failedLines = listOf(3)))

            val items = viewModel.decryptedItems.value
            assertNotNull(items)
            assertEquals(1, items!!.size)
            assertEquals(listOf(3), viewModel.partialFailedLines.value)

            viewModel.reset()
            assertNull(viewModel.decryptedItems.value)
            assertTrue(secretCopy.all { it == 0.toByte() })
        } finally {
            unmockkObject(SavedAccounts)
        }
    }

    @Test
    fun `wrong password surfaces an error without populating accounts`() {
        val viewModel = importViewModel()
        viewModel.applyDecryptResult(BackupDecryptResult.WrongPassword)
        assertNull(viewModel.decryptedItems.value)
        assertEquals(BackupUiText(Res.string.backup_error_wrong_password), viewModel.errorMessage.value)
    }

    @Test
    fun `restore surfaces failures without wiping keys and filters blank app keys`() {
        mockkObject(SavedAccounts, AccountStorage, AccountExportService)
        try {
            every { SavedAccounts.all(any()) } returns emptyList()
            coEvery { AccountStorage.all(any()) } returns emptyList()
            coEvery { AccountExportService.restoreSelectedAccounts(any(), any(), any(), any(), any()) } throws IllegalStateException("disk full")

            val viewModel = importViewModel()
            val secretCopy = keyPair.privKey!!.copyOf()
            val payload = BackupPayload(
                applications = listOf(
                    BackupApplication(" ", "Blank", emptyList(), "", "", "", pubHex, true, "", false, 1, false, 0L, 0L, "", true, emptyList()),
                    BackupApplication("valid-app", "Valid", emptyList(), "", "", "", pubHex, true, "", false, 1, false, 0L, 0L, "", true, emptyList()),
                ),
            )
            val decrypted = DecryptedBackupAccount(keyPair.pubKey.toNpub(), pubHex, secretCopy, name = "Alice", applications = payload)
            viewModel.applyDecryptResult(BackupDecryptResult.Success(listOf(decrypted)))
            assertEquals(listOf("valid-app"), viewModel.decryptedItems.value!!.single().activeApps.map { it.key })

            viewModel.restore(
                selections = listOf(AndroidRestoreSelection(decrypted, viewModel.decryptedItems.value!!.single().activeApps)),
                accountRepository = mockk(relaxed = true),
                relayClient = mockk(relaxed = true),
                onComplete = { _, _ -> },
            )

            assertEquals(BackupUiText(Res.string.restore_failed, listOf("disk full")), viewModel.errorMessage.value)
            assertTrue(secretCopy.contentEquals(keyPair.privKey))
            viewModel.reset()
        } finally {
            unmockkObject(SavedAccounts, AccountStorage, AccountExportService)
        }
    }

    private companion object {
        const val TEST_LOG_N = 10
    }
}
