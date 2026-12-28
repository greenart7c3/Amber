package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.greenart7c3.nostrsigner.common.backup.BackupPasswordError
import com.greenart7c3.nostrsigner.common.backup.backupFilename
import com.greenart7c3.nostrsigner.common.backup.validateBackupPassword
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.backup_export_saved
import com.greenart7c3.nostrsigner.commonsui.backup_export_verify_passphrase
import com.greenart7c3.nostrsigner.commonsui.backup_include_applications
import com.greenart7c3.nostrsigner.commonsui.backup_include_applications_desktop_note
import com.greenart7c3.nostrsigner.commonsui.backup_select_accounts_to_export
import com.greenart7c3.nostrsigner.commonsui.backup_select_all
import com.greenart7c3.nostrsigner.commonsui.backup_select_none
import com.greenart7c3.nostrsigner.commonsui.backup_windows_hello_prompt_export
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.confirm_password
import com.greenart7c3.nostrsigner.commonsui.continue_button
import com.greenart7c3.nostrsigner.commonsui.d_os_secret_unavailable
import com.greenart7c3.nostrsigner.commonsui.d_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_confirm
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_failed
import com.greenart7c3.nostrsigner.commonsui.d_working
import com.greenart7c3.nostrsigner.commonsui.d_wrong_passphrase
import com.greenart7c3.nostrsigner.commonsui.encryption_password
import com.greenart7c3.nostrsigner.commonsui.export
import com.greenart7c3.nostrsigner.commonsui.export_encrypted_backup
import com.greenart7c3.nostrsigner.commonsui.export_failed
import com.greenart7c3.nostrsigner.commonsui.exporting_accounts_progress
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.password_is_required
import com.greenart7c3.nostrsigner.commonsui.password_too_short
import com.greenart7c3.nostrsigner.commonsui.passwords_do_not_match
import com.greenart7c3.nostrsigner.desktop.core.AccountRecord
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccountBackup
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.WindowsHello
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloResult
import com.greenart7c3.nostrsigner.desktop.core.toShortenHex
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private val BACKUP_FILE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

@Composable
internal fun ExportBackupDialog(
    onDismiss: () -> Unit,
) {
    val accounts by AccountsStore.accounts.collectAsState()
    val lockStatus by PassphraseLock.state.collectAsState()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var verified by remember { mutableStateOf(false) }

    LaunchedEffect(lockStatus) {
        if (lockStatus != PassphraseLock.Status.UNLOCKED) currentOnDismiss()
    }

    if (!verified) {
        ExportVerifyIdentityDialog(
            onVerify = { verified = true },
            onDismiss = onDismiss,
        )
    } else {
        ExportOptionsDialog(
            accounts = accounts,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun ExportVerifyIdentityDialog(
    onVerify: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val helloEnabled by PassphraseLock.windowsHelloEnabled.collectAsState()
    var helloAvailable by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    DisposableEffect(Unit) { onDispose { passphrase = "" } }
    LaunchedEffect(helloEnabled) {
        helloAvailable = if (helloEnabled && WindowsHello.isSupportedPlatform()) {
            withContext(Dispatchers.IO) { WindowsHello.isAvailable() }
        } else {
            false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(),
        title = { Text(stringResource(Res.string.export_encrypted_backup)) },
        text = {
            val scroll = rememberScrollState()
            val maxHeight = responsiveDialogBodyMaxHeight(LocalWindowContentSize.current.height)
            Column(
                Modifier.heightIn(max = maxHeight).touchDragScroll(scroll).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(Res.string.backup_export_verify_passphrase))
                PassphraseField(
                    label = Res.string.d_passphrase,
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    enabled = !busy,
                    autoFocus = true,
                )
                if (helloEnabled && helloAvailable) {
                    AmberOutlinedButton(
                        text = stringResource(Res.string.d_windows_hello_confirm),
                        fillWidth = true,
                        enabled = !busy,
                        onClick = { verifyWindowsHelloForExport(scope, { busy = it }, onVerify) },
                    )
                }
            }
        },
        confirmButton = {
            AmberButton(
                text = if (busy) stringResource(Res.string.d_working) else stringResource(Res.string.continue_button),
                enabled = !busy && passphrase.isNotBlank(),
                onClick = { verifyPassphraseForExport(passphrase, scope, { busy = it }, onVerify) },
            )
        },
        dismissButton = {
            AmberTextButton(text = stringResource(Res.string.cancel), enabled = !busy, onClick = onDismiss)
        },
    )
}

private fun verifyPassphraseForExport(
    passphrase: String,
    scope: CoroutineScope,
    onBusy: (Boolean) -> Unit,
    onVerified: () -> Unit,
) {
    onBusy(true)
    scope.launch {
        try {
            val ok = try {
                val matched = PassphraseLock.verify(passphrase.toCharArray())
                if (!matched) Toaster.toast(getString(Res.string.d_wrong_passphrase))
                matched
            } catch (e: PassphraseLock.OsSecretUnavailableException) {
                Toaster.toast(getString(Res.string.d_os_secret_unavailable, e.storeDescription))
                false
            }
            if (ok) onVerified()
        } finally {
            onBusy(false)
        }
    }
}

private fun verifyWindowsHelloForExport(
    scope: CoroutineScope,
    onBusy: (Boolean) -> Unit,
    onVerified: () -> Unit,
) {
    onBusy(true)
    scope.launch {
        try {
            val reason = getString(Res.string.backup_windows_hello_prompt_export)
            when (withContext(Dispatchers.IO) { WindowsHello.verify(reason) }) {
                WindowsHelloResult.VERIFIED -> onVerified()
                WindowsHelloResult.CANCELED -> Unit
                WindowsHelloResult.UNAVAILABLE,
                WindowsHelloResult.FAILED,
                -> Toaster.toast(getString(Res.string.d_windows_hello_failed))
            }
        } finally {
            onBusy(false)
        }
    }
}

@Stable
private class ExportOptionsState(accounts: List<AccountRecord>) {
    val checked = mutableStateMapOf<String, Boolean>().apply { accounts.forEach { put(it.npub, true) } }
    var includeApps by mutableStateOf(true)
    var password by mutableStateOf("")
    var confirmation by mutableStateOf("")
    var errorMessage by mutableStateOf("")
    var working by mutableStateOf(false)
    var progressText by mutableStateOf("")

    fun syncAccounts(npubs: List<String>) {
        val current = npubs.toSet()
        checked.keys.toList().filter { it !in current }.forEach { checked.remove(it) }
        npubs.forEach { npub -> if (npub !in checked) checked[npub] = true }
    }

    fun selectedNpubs(accounts: List<AccountRecord>): List<String> = accounts.map { it.npub }.filter { checked[it] == true }

    fun clearSecrets() {
        password = ""
        confirmation = ""
    }
}

@Composable
private fun ExportOptionsDialog(
    accounts: List<AccountRecord>,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = remember { ExportOptionsState(accounts) }
    val npubs = remember(accounts) { accounts.map { it.npub } }
    LaunchedEffect(npubs) { state.syncAccounts(npubs) }
    DisposableEffect(Unit) { onDispose { state.clearSecrets() } }

    val selectedNpubs = state.selectedNpubs(accounts)
    AlertDialog(
        onDismissRequest = { if (!state.working) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(),
        title = { Text(stringResource(Res.string.export_encrypted_backup)) },
        text = { ExportOptionsBody(accounts = accounts, state = state) },
        confirmButton = {
            AmberButton(
                text = if (state.working) state.progressText.ifBlank { stringResource(Res.string.d_working) } else stringResource(Res.string.export),
                enabled = !state.working && selectedNpubs.isNotEmpty(),
                onClick = {
                    val pwError = passwordErrorText(state.password, state.confirmation)
                    if (pwError != null) {
                        state.errorMessage = pwError
                    } else {
                        performBackupExport(
                            scope = scope,
                            npubs = selectedNpubs,
                            password = state.password,
                            includeApps = state.includeApps,
                            onWorking = { state.working = it },
                            onProgress = { state.progressText = it },
                            onError = { state.errorMessage = it },
                            onSaved = onDismiss,
                        )
                    }
                },
            )
        },
        dismissButton = {
            AmberTextButton(text = stringResource(Res.string.cancel), enabled = !state.working, onClick = onDismiss)
        },
    )
}

@Composable
private fun ExportOptionsBody(
    accounts: List<AccountRecord>,
    state: ExportOptionsState,
) {
    val enabled = !state.working
    val scroll = rememberScrollState()
    val maxHeight = responsiveDialogBodyMaxHeight(LocalWindowContentSize.current.height)
    Column(
        Modifier.fillMaxWidth().heightIn(max = maxHeight).touchDragScroll(scroll).verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ExportAccountSelector(
            accounts = accounts,
            isSelected = { state.checked[it] == true },
            onSelectionChange = { npub, value -> state.checked[npub] = value },
            onSelectAll = { value -> accounts.forEach { state.checked[it.npub] = value } },
            enabled = enabled,
        )
        ExportIncludeAppsRow(
            includeApps = state.includeApps,
            onIncludeAppsChange = { state.includeApps = it },
            enabled = enabled,
        )
        Spacer(Modifier.height(4.dp))
        PassphraseField(
            label = Res.string.encryption_password,
            value = state.password,
            onValueChange = {
                state.password = it
                state.errorMessage = ""
            },
            enabled = enabled,
        )
        PassphraseField(
            label = Res.string.confirm_password,
            value = state.confirmation,
            onValueChange = {
                state.confirmation = it
                state.errorMessage = ""
            },
            enabled = enabled,
        )
        if (state.errorMessage.isNotBlank()) {
            Text(state.errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun ExportAccountSelector(
    accounts: List<AccountRecord>,
    isSelected: (String) -> Boolean,
    onSelectionChange: (String, Boolean) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    enabled: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.backup_select_accounts_to_export), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AmberTextButton(
                text = stringResource(Res.string.backup_select_all),
                enabled = enabled,
                onClick = { onSelectAll(true) },
            )
            AmberTextButton(
                text = stringResource(Res.string.backup_select_none),
                enabled = enabled,
                onClick = { onSelectAll(false) },
            )
        }
        accounts.forEach { record ->
            val isChecked = isSelected(record.npub)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(value = isChecked, enabled = enabled, role = Role.Checkbox, onValueChange = { onSelectionChange(record.npub, it) }),
            ) {
                Checkbox(checked = isChecked, onCheckedChange = null, enabled = enabled, colors = amberCheckboxColors())
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(record.name.ifBlank { record.npub.toShortenHex() }, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        record.npub.toShortenHex(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ExportIncludeAppsRow(
    includeApps: Boolean,
    onIncludeAppsChange: (Boolean) -> Unit,
    enabled: Boolean,
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = includeApps, enabled = enabled, role = Role.Checkbox, onValueChange = onIncludeAppsChange),
        ) {
            Checkbox(checked = includeApps, onCheckedChange = null, enabled = enabled, colors = amberCheckboxColors())
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.backup_include_applications), style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            stringResource(Res.string.backup_include_applications_desktop_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun passwordErrorText(password: String, confirmation: String): String? = when (validateBackupPassword(password, confirmation)) {
    BackupPasswordError.REQUIRED -> getStringBlocking(Res.string.password_is_required)
    BackupPasswordError.TOO_SHORT -> getStringBlocking(Res.string.password_too_short)
    BackupPasswordError.MISMATCH -> getStringBlocking(Res.string.passwords_do_not_match)
    null -> null
}

private fun performBackupExport(
    scope: CoroutineScope,
    npubs: List<String>,
    password: String,
    includeApps: Boolean,
    onWorking: (Boolean) -> Unit,
    onProgress: (String) -> Unit,
    onError: (String) -> Unit,
    onSaved: () -> Unit,
) {
    onWorking(true)
    onError("")
    scope.launch {
        try {
            val suggested = backupFilename(LocalDateTime.now().format(BACKUP_FILE_TIME_FORMAT))
            val target = FileChooser.pickBackupFileToSave(getString(Res.string.export_encrypted_backup), suggested)
                ?: return@launch
            val content = DesktopAccountBackup.exportAccountsToJsonl(
                npubs = npubs,
                password = password,
                includeApplications = includeApps,
                onProgress = { current, total ->
                    onProgress(getStringBlocking(Res.string.exporting_accounts_progress, current, total))
                },
            ).getOrElse { e ->
                onError(getString(Res.string.export_failed, e.message ?: "Unknown error"))
                return@launch
            }
            val written = withContext(Dispatchers.IO) { DesktopAccountBackup.writeBackupFile(target, content) }
            written.fold(
                onSuccess = {
                    DesktopAccountBackup.markAccountsBackedUp(npubs)
                    Toaster.toast(getString(Res.string.backup_export_saved, npubs.size))
                    onSaved()
                },
                onFailure = { e ->
                    onError(getString(Res.string.export_failed, e.message ?: "Unknown error"))
                },
            )
        } finally {
            onWorking(false)
            onProgress("")
        }
    }
}
