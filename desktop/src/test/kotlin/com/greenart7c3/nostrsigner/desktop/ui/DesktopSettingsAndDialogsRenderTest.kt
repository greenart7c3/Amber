package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.Column
import com.greenart7c3.nostrsigner.common.AutoSignFilterMode
import com.greenart7c3.nostrsigner.common.AutoSignNotificationConfig
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.common.backup.BackupPermission
import com.greenart7c3.nostrsigner.common.backup.DecryptedBackupAccount
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.add
import com.greenart7c3.nostrsigner.commonsui.applications_backup
import com.greenart7c3.nostrsigner.commonsui.auto_sign_add_kinds
import com.greenart7c3.nostrsigner.commonsui.backup_keys
import com.greenart7c3.nostrsigner.commonsui.backup_select_all
import com.greenart7c3.nostrsigner.commonsui.backup_select_none
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.continue_button
import com.greenart7c3.nostrsigner.commonsui.copy
import com.greenart7c3.nostrsigner.commonsui.d_change_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_clear
import com.greenart7c3.nostrsigner.commonsui.d_close
import com.greenart7c3.nostrsigner.commonsui.d_copy_nsec
import com.greenart7c3.nostrsigner.commonsui.d_encrypt_and_copy
import com.greenart7c3.nostrsigner.commonsui.d_log_out
import com.greenart7c3.nostrsigner.commonsui.d_show
import com.greenart7c3.nostrsigner.commonsui.d_tor_off
import com.greenart7c3.nostrsigner.commonsui.d_unlock
import com.greenart7c3.nostrsigner.commonsui.d_view_logs
import com.greenart7c3.nostrsigner.commonsui.d_wrong_passphrase
import com.greenart7c3.nostrsigner.commonsui.export
import com.greenart7c3.nostrsigner.commonsui.export_encrypted_backup
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.no
import com.greenart7c3.nostrsigner.commonsui.password_is_required
import com.greenart7c3.nostrsigner.commonsui.password_too_short
import com.greenart7c3.nostrsigner.commonsui.passwords_do_not_match
import com.greenart7c3.nostrsigner.commonsui.remove
import com.greenart7c3.nostrsigner.commonsui.restore_from_backup
import com.greenart7c3.nostrsigner.commonsui.save
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppDirs
import com.greenart7c3.nostrsigner.desktop.core.CrashReporter
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.DesktopMasterKey
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.PasswordStore
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.TorMode
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.utils.Hex
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain

class DesktopSettingsAndDialogsRenderTest {
    companion object {
        private lateinit var harness: DesktopComposeHarness

        @JvmStatic
        @BeforeClass
        fun setUpHarness() {
            harness = DesktopComposeHarness()
        }

        @JvmStatic
        @AfterClass
        fun tearDownHarness() {
            harness.close()
        }
    }

    @get:Rule
    val cleanup: RuleChain = desktopUiCleanupRule()

    private fun createAccounts(): Pair<DesktopAccount, DesktopAccount> = runBlocking {
        val words = AccountManager.generateSeedWords().joinToString(" ")
        val first = AccountManager.addAccount(KeyPair(), name = "Primary", seedWords = words)
        val second = AccountManager.addAccount(KeyPair(), name = "Secondary")
        Session.account.value = first
        first to second
    }

    @Test
    fun settingsScreenRendersExpandedAndCompactLayoutsAndOpensDialogs() {
        val (primary, _) = createAccounts()
        SettingsStore.update {
            it.copy(
                darkTheme = false,
                authWhitelist = listOf("relay.damus.io"),
                autoSignNotifications = AutoSignNotificationConfig(
                    enabled = true,
                    mode = AutoSignFilterMode.ONLY_SELECTED,
                    kinds = setOf(1, 7),
                    nonEventTypes = setOf(SignerType.NIP44_DECRYPT),
                ),
            )
        }
        harness.render(1100, 800) { SettingsScreen(account = primary) }
        assertTrue(harness.clickText(getStringBlocking(Res.string.backup_keys)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_close)))

        assertTrue(harness.clickText(getStringBlocking(Res.string.export_encrypted_backup)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))

        assertTrue(harness.clickText(getStringBlocking(Res.string.restore_from_backup)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))

        assertTrue(harness.clickText(getStringBlocking(Res.string.applications_backup)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_close)))

        assertTrue(harness.clickText(getStringBlocking(Res.string.d_view_logs)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_close)))

        assertTrue(harness.clickText(getStringBlocking(Res.string.d_log_out)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))

        SettingsStore.update { it.copy(darkTheme = true) }
        harness.render(740, 640) { SettingsScreen(account = primary) }
    }

    @Test
    fun torSecurityDesktopAppearanceAndWhitelistSectionsRenderAllBranches() {
        createAccounts()

        SettingsStore.update { it.copy(torMode = TorMode.DISABLED) }
        harness.render { Column { TorSection() } }
        SettingsStore.update { it.copy(torMode = TorMode.BUILTIN) }
        harness.render { Column { TorSection() } }
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_tor_off)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.no)))

        SettingsStore.update { it.copy(torMode = TorMode.EXTERNAL, proxyPort = 9050) }
        harness.render { Column { TorSection() } }
        assertTrue(harness.setTextAt(0, "0"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.save)))

        PassphraseLock.windowsHelloEnabled.value = true
        SettingsStore.update { it.copy(autoLockMinutes = 15) }
        harness.render { Column { SecuritySection() } }
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_change_passphrase)))
        assertTrue(harness.setTextAt(1, "short"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.save)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))

        val customSettings = SettingsStore.settings.value.copy(
            closeToTray = false,
            showNotifications = false,
            fetchProfiles = false,
            startOnBoot = false,
            localBunkerServer = false,
            localBunkerPort = 4869,
        )
        harness.render { Column { DesktopSection(customSettings) } }
        assertTrue(harness.setTextAt(0, "80"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.save)))

        SettingsStore.update { it.copy(authWhitelist = listOf("nos.lol")) }
        harness.render { Column { AuthWhitelistSection() } }
        assertTrue(harness.setTextAt(0, "wss://relay.damus.io/"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.add)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.remove)))

        listOf(null, false, true).forEach { theme ->
            harness.render {
                Column {
                    ThemeSection(theme)
                    LanguagePicker()
                }
            }
        }
        assertTrue(harness.clickText("English", substring = true))
    }

    @Test
    fun autoSignNotificationsSectionRendersModesAndAddKindsDialog() {
        val configs = listOf(
            AutoSignNotificationConfig(enabled = false),
            AutoSignNotificationConfig(enabled = true, mode = AutoSignFilterMode.ALL_EXCEPT_MUTED, kinds = emptySet()),
            AutoSignNotificationConfig(enabled = true, mode = AutoSignFilterMode.ONLY_SELECTED, kinds = emptySet()),
            AutoSignNotificationConfig(
                enabled = true,
                mode = AutoSignFilterMode.ALL_EXCEPT_MUTED,
                kinds = setOf(1, 7),
                nonEventTypes = setOf(SignerType.NIP04_ENCRYPT),
            ),
        )
        configs.forEach { cfg ->
            harness.render { Column { AutoSignNotificationsSection(cfg) } }
        }
        assertTrue(harness.clickText(getStringBlocking(Res.string.auto_sign_add_kinds)))
        assertTrue(harness.setTextAt(0, "zzzznomatch"))
        assertTrue(harness.setTextAt(0, ""))
        assertTrue(harness.setTextAt(1, "1"))
        assertTrue(harness.setTextAt(1, "39999"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.add)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))
    }

    @Test
    fun backupCrashLogsExportAndRelayDialogsRenderInteractiveStates() {
        val (primary, _) = createAccounts()

        harness.render { BackupDialog(account = primary, onDismiss = {}) }
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_show)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_copy_nsec)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_encrypt_and_copy)))
        assertTrue(harness.setTextAt(0, "backup-passphrase"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_encrypt_and_copy)))

        var dismissedCrash = false
        CrashReporter.pending.value = "IllegalStateException: sample"
        harness.render { CrashReportDialog(report = "IllegalStateException: sample", account = primary) }
        assertTrue(harness.clickText(getStringBlocking(Res.string.copy)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.cancel)))
        dismissedCrash = CrashReporter.pending.value == null
        assertTrue(dismissedCrash)

        harness.render { LogsDialog(account = primary, onDismiss = {}) }
        AmberDesktop.store(primary.npub).addLog("wss://nos.lol/", "SIGN", "Signed kind 1")
        harness.render { LogsDialog(account = primary, onDismiss = {}) }
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_clear)))

        harness.render { ExportBackupDialog(onDismiss = {}) }
        assertTrue(harness.setTextAt(0, "wrong-pass"))

        harness.render { RelayApplicationsBackupDialog(account = primary, autoFetchOnOpen = false, onDismiss = {}) }
        harness.render { LogoutConfirmDialog(onConfirm = {}, onDismiss = {}) }
    }

    private fun sampleSensitiveBackupApp(hex: String): BackupApplication = BackupApplication(
        key = "e".repeat(64),
        name = "Full Access App",
        relays = listOf("wss://nos.lol/"),
        url = "https://example.com",
        icon = "",
        description = "",
        pubKey = hex,
        isConnected = true,
        secret = "sec",
        useSecret = true,
        signPolicy = 2,
        deleteAfter = 0L,
        lastUsed = 1_700_000_000L,
        localKey = generateBunkerPrivKey(),
        permissions = listOf(
            BackupPermission("sign_event", 1, true, RememberType.ALWAYS.screenCode, Long.MAX_VALUE / 1000, 0L),
        ),
    )

    @Test
    fun restoreBackupComponentsAndUiStateCoverSelectionAndSensitivePermissions() {
        val (primary, _) = createAccounts()
        val keyPair = KeyPair()
        val hex = Hex.encode(keyPair.pubKey)
        val npub = keyPair.pubKey.toNpub()
        val sensitiveApp = sampleSensitiveBackupApp(hex)
        val decrypted = DecryptedBackupAccount(
            npub = npub,
            hexKey = hex,
            privKey = keyPair.privKey!!.copyOf(),
            name = "Restored User",
            signPolicy = 1,
            seedWords = "one two three",
            applications = BackupPayload(applications = listOf(sensitiveApp)),
        )

        val state = RestoreBackupUiState()
        state.applyDecrypted(listOf(decrypted), failedLines = listOf(2))
        assertTrue(state.hasSelectedAccount())
        assertTrue(state.hasSensitiveSelected())
        assertEquals(1, state.buildSelections().size)
        state.selectAllAccounts(false)
        assertFalse(state.hasSelectedAccount())
        assertFalse(state.hasSensitiveSelected())
        state.selectAllAccounts(true)
        state.clearDecryptedStep()
        assertNull(state.decryptedItems)

        harness.render {
            Column {
                BackupAppsCheckList(
                    apps = listOf(sensitiveApp),
                    existingAppKeys = setOf(sensitiveApp.key),
                    isChecked = { true },
                    onCheckedChange = { _, _ -> },
                    now = 1_700_000_000L,
                )
                SensitiveConfirmationCheckbox(checked = false, onCheckedChange = {})
                SensitiveConfirmationCheckbox(checked = true, onCheckedChange = {})
            }
        }
        harness.render { RestoreBackupPane(setFirstAsCurrent = false) }
        harness.render { RestoreBackupDialog(onDismiss = {}, onOpenRelayRestore = {}) }
        assertTrue(primary.npub.isNotBlank())
    }

    @Test
    fun passphraseProtectedExportUnlockAndChangeDialogsRenderAllBranches() = withTemporaryPassphraseLock {
        createAccounts()
        runBlocking { PassphraseLock.enable("initial-passphrase-1".toCharArray()) }

        exerciseExportOptionsDialog("initial-passphrase-1")
        exerciseChangePassphraseAndLogout("initial-passphrase-1", "updated-passphrase-2")
        exerciseUnlockScreen("updated-passphrase-2")
    }

    private fun exerciseExportOptionsDialog(passphrase: String) {
        harness.render { ExportBackupDialog(onDismiss = {}) }
        assertTrue(harness.setTextAt(0, "wrong-passphrase"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.continue_button)))
        pumpUntil { harness.allTexts().any { it == getStringBlocking(Res.string.continue_button) } }

        assertTrue(harness.setTextAt(0, passphrase))
        assertTrue(harness.clickText(getStringBlocking(Res.string.continue_button)))
        pumpUntil { harness.allTexts().any { it == getStringBlocking(Res.string.backup_select_all) } }

        assertTrue(harness.clickText(getStringBlocking(Res.string.backup_select_none)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.backup_select_all)))
        assertTrue(harness.clickText(getStringBlocking(Res.string.export)))
        assertTrue(harness.allTexts().any { it == getStringBlocking(Res.string.password_is_required) })

        assertTrue(harness.setTextAt(0, "short"))
        assertTrue(harness.setTextAt(1, "short"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.export)))
        assertTrue(harness.allTexts().any { it == getStringBlocking(Res.string.password_too_short) })

        assertTrue(harness.setTextAt(0, "longpassword1"))
        assertTrue(harness.setTextAt(1, "longpassword2"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.export)))
        assertTrue(harness.allTexts().any { it == getStringBlocking(Res.string.passwords_do_not_match) })
    }

    private fun exerciseChangePassphraseAndLogout(currentPass: String, nextPass: String) {
        harness.render { Column { SecuritySection() } }
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_change_passphrase)))
        assertTrue(harness.setTextAt(0, "wrong-current"))
        assertTrue(harness.setTextAt(1, nextPass))
        assertTrue(harness.setTextAt(2, nextPass))
        assertTrue(harness.clickText(getStringBlocking(Res.string.save)))
        pumpUntil { harness.allTexts().any { it == getStringBlocking(Res.string.save) } }

        assertTrue(harness.setTextAt(0, currentPass))
        assertTrue(harness.clickText(getStringBlocking(Res.string.save)))
        pumpUntil { harness.allTexts().none { it == getStringBlocking(Res.string.save) } }

        harness.render { LogoutConfirmDialog(onConfirm = {}, onDismiss = {}) }
        assertTrue(harness.setTextAt(0, "wrong-logout-pass"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_log_out)))
        pumpUntil { harness.allTexts().any { it == getStringBlocking(Res.string.d_log_out) } }
    }

    private fun exerciseUnlockScreen(passphrase: String) {
        PassphraseLock.lock()
        harness.render { UnlockScreen() }
        assertTrue(harness.setTextAt(0, "wrong-unlock-pass"))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_unlock)))
        pumpUntil { harness.allTexts().any { it == getStringBlocking(Res.string.d_wrong_passphrase) } }

        assertTrue(harness.setTextAt(0, passphrase))
        assertTrue(harness.clickText(getStringBlocking(Res.string.d_unlock)))
        pumpUntil { PassphraseLock.state.value == PassphraseLock.Status.UNLOCKED }
        assertEquals(PassphraseLock.Status.UNLOCKED, PassphraseLock.state.value)
    }

    private fun pumpUntil(predicate: () -> Boolean) {
        runBlocking {
            repeat(40) {
                harness.pump(2)
                if (predicate()) return@runBlocking
                delay(25)
            }
        }
    }

    private fun withTemporaryPassphraseLock(block: () -> Unit) {
        val dataDir = AppDirs.dataDir
        val savedFiles = listOf("amber.keystore", "keystore.pass", "master.key.enc").associateWith { name ->
            File(dataDir, name).takeIf { it.exists() }?.readBytes()
        }
        val factoryBefore = DesktopMasterKey.osCredentialStoreFactory
        val osSecretBefore = PassphraseLock.osSecretStore
        val kdfBefore = PassphraseLock.targetKdfParams
        val gcBefore = PassphraseLock.onKdfComplete
        val memoryStore = inMemoryStore()
        DesktopMasterKey.osCredentialStoreFactory = { inMemoryStore() }
        PassphraseLock.osSecretStore = memoryStore
        PassphraseLock.targetKdfParams = PassphraseLock.KdfParams(memoryKb = 1024, iterations = 1, parallelism = 1)
        PassphraseLock.onKdfComplete = {}
        File(dataDir, "master.key.enc").delete()
        try {
            block()
        } finally {
            savedFiles.forEach { (name, bytes) ->
                val file = File(dataDir, name)
                if (bytes != null) file.writeBytes(bytes) else file.delete()
            }
            DesktopMasterKey.osCredentialStoreFactory = factoryBefore
            PassphraseLock.osSecretStore = osSecretBefore
            PassphraseLock.targetKdfParams = kdfBefore
            PassphraseLock.onKdfComplete = gcBefore
            PassphraseLock.state.value = PassphraseLock.Status.UNLOCKED
        }
    }

    private fun inMemoryStore(): PasswordStore = object : PasswordStore {
        private var stored: String? = null
        override val description: String = "ui test store"
        override fun load(): String? = stored
        override fun store(secret: String): Boolean {
            stored = secret
            return true
        }
        override fun delete() {
            stored = null
        }
    }
}
