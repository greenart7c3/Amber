package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.account
import com.greenart7c3.nostrsigner.commonsui.accounts
import com.greenart7c3.nostrsigner.commonsui.auth_whitelist
import com.greenart7c3.nostrsigner.commonsui.auth_whitelist_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications_subtitle
import com.greenart7c3.nostrsigner.commonsui.backup_and_migration
import com.greenart7c3.nostrsigner.commonsui.connect_via_tor_short
import com.greenart7c3.nostrsigner.commonsui.d_desktop
import com.greenart7c3.nostrsigner.commonsui.d_diagnostics
import com.greenart7c3.nostrsigner.commonsui.d_security_keys_desc
import com.greenart7c3.nostrsigner.commonsui.d_sign_policy
import com.greenart7c3.nostrsigner.commonsui.d_sign_policy_sub
import com.greenart7c3.nostrsigner.commonsui.d_theme
import com.greenart7c3.nostrsigner.commonsui.d_tray_icon
import com.greenart7c3.nostrsigner.commonsui.d_view_logs
import com.greenart7c3.nostrsigner.commonsui.language
import com.greenart7c3.nostrsigner.commonsui.security
import com.greenart7c3.nostrsigner.commonsui.tor_subtitle
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.DesktopMasterKey
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Stable
private class SettingsDialogState {
    var showBackup by mutableStateOf(false)
    var showExport by mutableStateOf(false)
    var showRestore by mutableStateOf(false)
    var relayBackupTarget by mutableStateOf<Pair<DesktopAccount, Boolean>?>(null)
    var showLogs by mutableStateOf(false)
    var logoutNpub by mutableStateOf<String?>(null)
}

@Composable
fun SettingsScreen(account: DesktopAccount, modifier: Modifier = Modifier) {
    val settings by SettingsStore.settings.collectAsState()
    val accounts by AccountsStore.accounts.collectAsState()
    val dialogs = remember { SettingsDialogState() }
    val scrollState = rememberScrollState()
    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT

    ScrollbarBox(scrollState, modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
            SettingsSection(stringResource(Res.string.account)) { AccountSection(account) { dialogs.showBackup = true } }
            SettingsSection(stringResource(Res.string.d_sign_policy), stringResource(Res.string.d_sign_policy_sub)) { SignPolicySection(account) }
            SettingsSection(stringResource(Res.string.d_theme)) { ThemeSection(settings.darkTheme) }
            SettingsSection(stringResource(Res.string.d_tray_icon)) { TrayIconSection(settings.trayIcon) }
            SettingsSection(stringResource(Res.string.language)) { LanguagePicker() }
            SettingsSection(stringResource(Res.string.d_desktop)) { DesktopSection(settings) }
            SettingsSection(stringResource(Res.string.auto_sign_notifications), stringResource(Res.string.auto_sign_notifications_subtitle)) {
                AutoSignNotificationsSection(settings.autoSignNotifications)
            }
            SettingsSection(stringResource(Res.string.connect_via_tor_short), stringResource(Res.string.tor_subtitle)) { TorSection() }
            SettingsSection(stringResource(Res.string.auth_whitelist), stringResource(Res.string.auth_whitelist_description)) { AuthWhitelistSection() }
            SettingsSection(stringResource(Res.string.accounts)) { AccountsSection(accounts, account.npub) { dialogs.logoutNpub = it } }
            SettingsSection(stringResource(Res.string.backup_and_migration)) {
                BackupAndMigrationSection(
                    onExportBackup = { dialogs.showExport = true },
                    onRestoreBackup = { dialogs.showRestore = true },
                    onApplicationsBackup = { dialogs.relayBackupTarget = account to false },
                )
            }
            SettingsSection(
                stringResource(Res.string.security),
                stringResource(Res.string.d_security_keys_desc, DesktopMasterKey.passwordSourceDescription ?: "…"),
            ) { SecuritySection() }
            SettingsSection(stringResource(Res.string.d_diagnostics)) {
                AmberOutlinedButton(text = stringResource(Res.string.d_view_logs), onClick = { dialogs.showLogs = true })
            }
            Spacer(Modifier.height(if (compact) 48.dp else 24.dp))
        }
    }

    SettingsDialogs(account = account, dialogs = dialogs)
}

@Composable
private fun SettingsDialogs(
    account: DesktopAccount,
    dialogs: SettingsDialogState,
) {
    val scope = rememberCoroutineScope()
    if (dialogs.showBackup) BackupDialog(account = account, onDismiss = { dialogs.showBackup = false })
    if (dialogs.showExport) ExportBackupDialog(onDismiss = { dialogs.showExport = false })
    if (dialogs.showRestore) {
        RestoreBackupDialog(
            onDismiss = { dialogs.showRestore = false },
            onOpenRelayRestore = { npub ->
                scope.launch { dialogs.relayBackupTarget = (AmberDesktop.account(npub) ?: account) to true }
            },
        )
    }
    dialogs.relayBackupTarget?.let { (targetAccount, autoFetch) ->
        RelayApplicationsBackupDialog(
            account = targetAccount,
            autoFetchOnOpen = autoFetch,
            onDismiss = { dialogs.relayBackupTarget = null },
        )
    }
    if (dialogs.showLogs) LogsDialog(account = account, onDismiss = { dialogs.showLogs = false })
    dialogs.logoutNpub?.let { npub ->
        LogoutConfirmDialog(
            onConfirm = {
                dialogs.logoutNpub = null
                scope.launch { Session.logout(npub) }
            },
            onDismiss = { dialogs.logoutNpub = null },
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    description: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalLayoutWidth.current == LayoutWidth.EXPANDED) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 20.dp)) {
                Column(Modifier.width(240.dp).padding(end = 32.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (description != null) {
                        Spacer(Modifier.height(4.dp))
                        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
            }
            HorizontalDivider()
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
            }
            content()
        }
    }
}
