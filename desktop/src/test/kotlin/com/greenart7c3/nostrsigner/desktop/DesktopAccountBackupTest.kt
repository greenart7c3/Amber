package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupDecryptResult
import com.greenart7c3.nostrsigner.common.backup.BackupInspectionResult
import com.greenart7c3.nostrsigner.common.backup.BackupPermission
import com.greenart7c3.nostrsigner.common.backup.DecryptedBackupAccount
import com.greenart7c3.nostrsigner.common.backup.SIGN_POLICY_FULL_TRUST
import com.greenart7c3.nostrsigner.common.backup.decryptBackupFile
import com.greenart7c3.nostrsigner.common.backup.partitionDesktopCompatibleApps
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AccountStore
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppPermissionRecord
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccountBackup
import com.greenart7c3.nostrsigner.desktop.core.DesktopFileInspectResult
import com.greenart7c3.nostrsigner.desktop.core.DesktopKeyStore
import com.greenart7c3.nostrsigner.desktop.core.DesktopRestoreSelection
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.TRANSPORT_NIP46
import com.greenart7c3.nostrsigner.desktop.core.TRANSPORT_SOCKET
import com.greenart7c3.nostrsigner.desktop.ui.FileChooser
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip06KeyDerivation.Nip06
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import kotlinx.coroutines.runBlocking
import org.freedesktop.dbus.types.Variant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

class DesktopAccountBackupTest {
    private val mnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

    companion object {
        @JvmStatic
        @BeforeClass
        fun isolateDataDir() {
            val tmp = File.createTempFile("amber-backup-test", "").apply {
                delete()
                mkdirs()
                deleteOnExit()
            }
            System.setProperty("user.home", tmp.absolutePath)
        }
    }

    private fun sampleNip46App(ownerHex: String, localKey: String) = AppWithPermissions(
        app = AppRecord(
            key = "a".repeat(64),
            name = "Damus",
            relays = listOf("wss://relay.damus.io/"),
            pubKey = ownerHex,
            isConnected = true,
            secret = "s1",
            useSecret = true,
            signPolicy = 1,
            localKey = localKey,
            transport = TRANSPORT_NIP46,
        ),
        permissions = mutableListOf(AppPermissionRecord("SIGN_EVENT", 1, true, 4, Long.MAX_VALUE / 1000, 0L)),
    )

    private fun sampleSocketApp(ownerHex: String) = AppWithPermissions(
        app = AppRecord(
            key = "s".repeat(64),
            name = "Local CLI",
            relays = emptyList(),
            pubKey = ownerHex,
            isConnected = true,
            transport = TRANSPORT_SOCKET,
            socketSecretHash = "hash",
        ),
    )

    private fun purgeAccount(npub: String) {
        AmberDesktop.store(npub).deleteAllFiles()
        AccountsStore.delete(npub)
        AmberDesktop.evictAccount(npub)
    }

    @Test
    fun exportAndSelectiveRestoreRoundTripExcludesLocalSocketAppsAndEnforces0600() = runBlocking {
        val acc1 = AccountManager.addAccount(KeyPair(privKey = Nip06().privateKeyFromMnemonic(mnemonic)), name = "Alice", seedWords = mnemonic, signPolicy = 1, didBackup = false)
        val acc2 = AccountManager.addAccount(KeyPair(), name = "Bob", signPolicy = 0, didBackup = false)
        val localKey = generateBunkerPrivKey()
        val nip46App = sampleNip46App(acc1.hexKey, localKey)
        val socketApp = sampleSocketApp(acc1.hexKey)
        AmberDesktop.store(acc1.npub).upsert(nip46App)
        AmberDesktop.store(acc1.npub).upsert(socketApp)

        val exported = DesktopAccountBackup.exportAccountsToJsonl(listOf(acc1.npub, acc2.npub), "backup-password-123", true).getOrThrow()
        val exportDir = File.createTempFile("amber-export-dir", "").apply {
            delete()
            mkdirs()
            deleteOnExit()
        }
        val backupFile = File(exportDir, "amber_backup_test.jsonl")
        assertTrue(DesktopAccountBackup.writeBackupFile(backupFile, exported).isSuccess)
        DesktopAccountBackup.markAccountsBackedUp(listOf(acc1.npub, acc2.npub))
        assertTrue(AccountsStore.get(acc1.npub)!!.didBackup)
        assertEquals(listOf(backupFile.name), exportDir.list()?.toList())
        if (!System.getProperty("os.name").lowercase().contains("win")) {
            assertEquals(setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), Files.getPosixFilePermissions(backupFile.toPath()))
        }

        purgeAccount(acc1.npub)
        purgeAccount(acc2.npub)

        val ready = (DesktopAccountBackup.inspectFile(backupFile) as DesktopFileInspectResult.Inspected).result as BackupInspectionResult.Ready
        val decrypted = decryptBackupFile(ready.parsed, "backup-password-123") as BackupDecryptResult.Success
        val restoredAlice = decrypted.accounts.first { it.npub == acc1.npub }
        val partition = partitionDesktopCompatibleApps(restoredAlice.applications?.applications.orEmpty(), restoredAlice.hexKey, TimeUtils.now())
        assertEquals(listOf(nip46App.app.key), partition.compatible.map { it.key })

        val summary = DesktopAccountBackup.restoreSelected(listOf(DesktopRestoreSelection(restoredAlice, partition.compatible)), setFirstAsCurrent = true, refreshProfiles = false, updateFilters = false)
        decrypted.wipeAll()

        assertEquals(1, summary.accountsRestored)
        assertEquals(1, summary.applicationsRestored)
        assertEquals(1, summary.permissionsRestored)
        assertNull(AccountsStore.get(acc2.npub))
        assertEquals(mnemonic, AccountManager.seedWords(acc1.npub))
        val restoredApp = AccountStore(acc1.npub).lookup.getByKey(nip46App.app.key)
        assertEquals(localKey, restoredApp!!.app.localKey)
        assertNull(AccountStore(acc1.npub).lookup.getByKey(socketApp.app.key))
    }

    private fun mixedAndroidBackupApps(ownerHex: String) = listOf(
        BackupApplication("c".repeat(64), "Compatible NIP-46", listOf("wss://relay.example.com/"), "", "", "", "other", true, "", false, SIGN_POLICY_FULL_TRUST, false, 0L, 1L, generateBunkerPrivKey(), true, listOf(BackupPermission("SIGN_EVENT", 1, true, 4, Long.MAX_VALUE / 1000, 0L))),
        BackupApplication("com.android.nip55", "Android Only", emptyList(), "", "", "", ownerHex, true, "", false, 1, false, 0L, 1L, "", true, emptyList()),
        BackupApplication("d".repeat(64), "Legacy NIP-46", listOf("wss://relay.example.com/"), "", "", "", ownerHex, true, "", false, 1, false, 0L, 1L, "", true, emptyList()),
    )

    @Test
    fun restoreMergesExistingAccountMetadataAndSkipsIncompatibleAndroidApps() = runBlocking {
        val kp = KeyPair()
        val acc = AccountManager.addAccount(KeyPair(privKey = kp.privKey!!.copyOf()), name = "Original", seedWords = mnemonic, signPolicy = 1, didBackup = true)
        AccountsStore.update(acc.npub) { it.copy(userRelays = listOf("wss://user.relay.example/")) }

        val decrypted = DecryptedBackupAccount(
            npub = acc.npub,
            hexKey = acc.hexKey,
            privKey = kp.privKey!!.copyOf(),
            picture = "https://example.com/pic.png",
            signPolicy = 2,
        )
        val summary = DesktopAccountBackup.restoreSelected(
            selections = listOf(DesktopRestoreSelection(decrypted, mixedAndroidBackupApps(acc.hexKey))),
            setFirstAsCurrent = false,
            refreshProfiles = false,
            updateFilters = false,
        )

        assertEquals(1, summary.accountsRestored)
        assertEquals(1, summary.applicationsRestored)
        assertEquals(listOf(acc.npub), summary.accountsWithoutEmbeddedApps)
        assertTrue(decrypted.privKeyCopy().all { it == 0.toByte() })

        val merged = AccountsStore.get(acc.npub)!!
        assertEquals("Original", merged.name)
        assertEquals("https://example.com/pic.png", merged.picture)
        assertEquals(listOf("wss://user.relay.example/"), merged.userRelays)
        assertEquals(mnemonic, AccountManager.seedWords(acc.npub))
        assertEquals(2, AmberDesktop.loadedAccount(acc.npub)!!.signPolicy)
        assertNotNull(AmberDesktop.store(acc.npub).lookup.getByKey("c".repeat(64)))
        assertNull(AmberDesktop.store(acc.npub).lookup.getByKey("com.android.nip55"))
        assertNull(AmberDesktop.store(acc.npub).lookup.getByKey("d".repeat(64)))
    }

    @Test
    fun refusesExportAndRestoreWhilePassphraseLockIsLocked() = runBlocking {
        val kp = KeyPair()
        val acc = AccountManager.addAccount(KeyPair(privKey = kp.privKey!!.copyOf()), name = "LockedTest")
        val previousState = PassphraseLock.state.value
        try {
            PassphraseLock.state.value = PassphraseLock.Status.LOCKED

            val exportResult = DesktopAccountBackup.exportAccountsToJsonl(listOf(acc.npub), "backup-password-123", true)
            assertTrue(exportResult.exceptionOrNull() is DesktopKeyStore.LockedException)

            val decrypted = DecryptedBackupAccount(acc.npub, acc.hexKey, kp.privKey!!.copyOf(), name = "LockedTest")
            val lockedThrown = runCatching {
                DesktopAccountBackup.restoreSelected(listOf(DesktopRestoreSelection(decrypted, emptyList())), false, refreshProfiles = false, updateFilters = false)
            }.exceptionOrNull() is DesktopKeyStore.LockedException
            assertTrue(lockedThrown)
            assertTrue(decrypted.privKeyCopy().contentEquals(kp.privKey))
            PassphraseLock.state.value = previousState
            val retried = DesktopAccountBackup.restoreSelected(listOf(DesktopRestoreSelection(decrypted, emptyList())), false, refreshProfiles = false, updateFilters = false)
            assertEquals(1, retried.accountsRestored)
            assertTrue(decrypted.privKeyCopy().all { it == 0.toByte() })
        } finally {
            PassphraseLock.state.value = previousState
        }
    }

    @Test
    fun inspectFileAndFileChooserHelpersHandleEdgeCases() {
        val missing = File("/nonexistent/amber_missing_backup.jsonl")
        assertTrue(DesktopAccountBackup.inspectFile(missing) is DesktopFileInspectResult.ReadFailed)
        assertEquals("/org/freedesktop/portal/desktop/request/1_42/amber_tok", FileChooser.expectedPortalRequestPath(":1.42", "amber_tok"))
        assertEquals(File("/tmp/my backup.jsonl"), FileChooser.decodeFileUri("file:///tmp/my%20backup.jsonl"))
        assertNull(FileChooser.decodeFileUri("https://example.com/file.jsonl"))
        val uris = Variant(listOf("file:///tmp/test.jsonl"), "as")
        assertEquals(File("/tmp/test.jsonl"), FileChooser.extractFileFromPortalResponse(0, mapOf("uris" to uris)))
        assertNull(FileChooser.extractFileFromPortalResponse(1, mapOf("uris" to uris)))
        assertTrue(FileChooser.isBackupFilename("amber_backup.jsonl"))
        assertTrue(FileChooser.isBackupFilename("account.NCRYPTSEC"))
        assertFalse(FileChooser.isBackupFilename("notes.txt"))
    }
}
