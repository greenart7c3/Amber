package com.greenart7c3.nostrsigner.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.hasSensitivePermissions
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.backup_account_already_exists
import com.greenart7c3.nostrsigner.commonsui.backup_apps_decrypt_failed
import com.greenart7c3.nostrsigner.commonsui.backup_confirm_sensitive_checkbox
import com.greenart7c3.nostrsigner.commonsui.backup_decrypt_button
import com.greenart7c3.nostrsigner.commonsui.backup_has_recovery_phrase
import com.greenart7c3.nostrsigner.commonsui.backup_partial_warning
import com.greenart7c3.nostrsigner.commonsui.backup_restore_summary
import com.greenart7c3.nostrsigner.commonsui.backup_select_accounts_and_apps
import com.greenart7c3.nostrsigner.commonsui.backup_select_all
import com.greenart7c3.nostrsigner.commonsui.backup_select_none
import com.greenart7c3.nostrsigner.commonsui.backup_sensitive_permissions_warning
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.choose_backup_file
import com.greenart7c3.nostrsigner.commonsui.encryption_password
import com.greenart7c3.nostrsigner.commonsui.enter_strong_password
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.permissions
import com.greenart7c3.nostrsigner.commonsui.recover_from_backup
import com.greenart7c3.nostrsigner.commonsui.relays_used
import com.greenart7c3.nostrsigner.commonsui.signin_restore_accept
import com.greenart7c3.nostrsigner.service.AndroidRestoreSelection
import com.greenart7c3.nostrsigner.service.AndroidRestoreSummary
import com.greenart7c3.nostrsigner.service.toShortenHex
import com.greenart7c3.nostrsigner.ui.components.AmberButton
import com.greenart7c3.nostrsigner.ui.components.PasswordTextField
import com.greenart7c3.nostrsigner.ui.theme.amoledBorder
import com.greenart7c3.nostrsigner.ui.theme.outlineIfAny
import com.vitorpamplona.quartz.utils.TimeUtils
import org.jetbrains.compose.resources.stringResource

private data class RecoverPickState(
    val isLoading: Boolean,
    val progress: BackupUiText?,
    val statusMessage: BackupUiText?,
    val errorMessage: BackupUiText?,
    val hasFile: Boolean,
)

@Composable
private fun BackupUiText.resolve(): String = if (args.isEmpty()) {
    stringResource(resource)
} else {
    stringResource(resource, *args.toTypedArray())
}

@Stable
internal class RecoverSelectionState(
    val items: List<AndroidAccountRestoreItem>,
    val now: Long,
) {
    val checkedAccounts = mutableStateMapOf<String, Boolean>().apply { items.forEach { put(it.decrypted.npub, true) } }
    val checkedApps = mutableStateMapOf<Pair<String, String>, Boolean>().apply {
        items.forEach { item -> item.activeApps.forEach { app -> put(item.decrypted.npub to app.key, true) } }
    }
    var sensitiveConfirmed by mutableStateOf(false)

    fun selectedAccounts(): List<AndroidAccountRestoreItem> = items.filter { checkedAccounts[it.decrypted.npub] == true }

    fun hasSensitiveSelected(): Boolean = selectedAccounts().any { item ->
        item.activeApps.any { app -> checkedApps[item.decrypted.npub to app.key] == true && hasSensitivePermissions(app, now) }
    }

    fun selectAll(value: Boolean) {
        items.forEach { checkedAccounts[it.decrypted.npub] = value }
    }

    fun buildSelections(): List<AndroidRestoreSelection> = selectedAccounts().map { item ->
        AndroidRestoreSelection(item.decrypted, item.activeApps.filter { checkedApps[item.decrypted.npub to it.key] == true })
    }
}

@Composable
fun RecoverBackupDialog(
    onDismiss: () -> Unit,
    onComplete: (hadAccounts: Boolean, summary: AndroidRestoreSummary) -> Unit,
    viewModel: AccountImportViewModel = viewModel(
        factory = AccountImportViewModel.factory(LocalContext.current.applicationContext, LocalAppScope.current),
    ),
) {
    val context = LocalContext.current
    val accountRepository = LocalAccountRepository.current
    val relayClient = LocalRelayClient.current
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val errorMessage by viewModel.errorMessage.collectAsStateWithLifecycle()
    val parsedFile by viewModel.parsedFile.collectAsStateWithLifecycle()
    val decryptedItems by viewModel.decryptedItems.collectAsStateWithLifecycle()
    val partialFailedLines by viewModel.partialFailedLines.collectAsStateWithLifecycle()
    var password by remember { mutableStateOf(TextFieldValue()) }

    val dismissDialog = {
        password = TextFieldValue()
        viewModel.reset()
        onDismiss()
    }

    val selectFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { viewModel.inspectUri(it) }
    }

    val items = decryptedItems
    if (items == null) {
        RecoverPickAndDecryptDialog(
            state = RecoverPickState(isLoading, progress, statusMessage, errorMessage, parsedFile != null),
            password = password,
            onPasswordChange = {
                password = it
                viewModel.clearError()
            },
            onPickFile = { selectFileLauncher.launch("*/*") },
            onDecrypt = { viewModel.decrypt(password.text) },
            onDismiss = dismissDialog,
        )
    } else {
        RecoverSelectAndConfirmDialog(
            items = items,
            partialFailedLines = partialFailedLines,
            errorMessage = errorMessage,
            isLoading = isLoading,
            onRestore = { selections ->
                viewModel.restore(selections, accountRepository, relayClient) { hadAccounts, summary ->
                    val msg = getStringBlocking(
                        Res.string.backup_restore_summary,
                        summary.accountsRestored,
                        summary.applicationsRestored,
                        summary.permissionsRestored,
                    )
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    onComplete(hadAccounts, summary)
                }
            },
            onDismiss = dismissDialog,
        )
    }
}

@Composable
private fun RecoverPickAndDecryptDialog(
    state: RecoverPickState,
    password: TextFieldValue,
    onPasswordChange: (TextFieldValue) -> Unit,
    onPickFile: () -> Unit,
    onDecrypt: () -> Unit,
    onDismiss: () -> Unit,
) {
    var showPassword by remember { mutableStateOf(false) }

    AlertDialog(
        modifier = Modifier.outlineIfAny(amoledBorder(), AlertDialogDefaults.shape),
        onDismissRequest = { if (!state.isLoading) onDismiss() },
        title = { Text(stringResource(Res.string.recover_from_backup)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AmberButton(
                    text = stringResource(Res.string.choose_backup_file),
                    enabled = !state.isLoading,
                    onClick = onPickFile,
                )
                state.statusMessage?.let { status ->
                    Text(status.resolve(), style = MaterialTheme.typography.bodySmall)
                }
                state.errorMessage?.let { error ->
                    Text(error.resolve(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (state.hasFile) {
                    PasswordTextField(
                        value = password,
                        onValueChange = onPasswordChange,
                        visible = showPassword,
                        onToggleVisibility = { showPassword = !showPassword },
                        modifier = Modifier.fillMaxWidth(),
                        imeAction = ImeAction.Done,
                        onSubmit = { if (password.text.isNotBlank() && !state.isLoading) onDecrypt() },
                        label = { Text(stringResource(Res.string.encryption_password)) },
                        placeholder = { Text(stringResource(Res.string.enter_strong_password)) },
                    )
                }
                if (state.isLoading) {
                    state.progress?.let { progress ->
                        Text(progress.resolve(), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (state.hasFile) {
                TextButton(
                    enabled = !state.isLoading && password.text.isNotBlank(),
                    onClick = onDecrypt,
                ) {
                    Text(stringResource(Res.string.backup_decrypt_button))
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !state.isLoading, onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

@Composable
private fun RecoverSelectAndConfirmDialog(
    items: List<AndroidAccountRestoreItem>,
    partialFailedLines: List<Int>,
    errorMessage: BackupUiText?,
    isLoading: Boolean,
    onRestore: (List<AndroidRestoreSelection>) -> Unit,
    onDismiss: () -> Unit,
) {
    val selection = remember(items) { RecoverSelectionState(items, TimeUtils.now()) }
    val sensitiveSelected = selection.hasSensitiveSelected()

    AlertDialog(
        modifier = Modifier.outlineIfAny(amoledBorder(), AlertDialogDefaults.shape),
        onDismissRequest = { if (!isLoading) onDismiss() },
        title = { Text(stringResource(Res.string.recover_from_backup)) },
        text = {
            RecoverSelectBody(
                selection = selection,
                partialFailedLines = partialFailedLines,
                errorMessage = errorMessage,
                sensitiveSelected = sensitiveSelected,
            )
        },
        confirmButton = {
            TextButton(
                enabled = !isLoading && selection.selectedAccounts().isNotEmpty() && (!sensitiveSelected || selection.sensitiveConfirmed),
                onClick = { onRestore(selection.buildSelections()) },
            ) {
                Text(stringResource(Res.string.signin_restore_accept))
            }
        },
        dismissButton = {
            TextButton(enabled = !isLoading, onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

@Composable
private fun RecoverSelectBody(
    selection: RecoverSelectionState,
    partialFailedLines: List<Int>,
    errorMessage: BackupUiText?,
    sensitiveSelected: Boolean,
) {
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(Res.string.backup_select_accounts_and_apps), style = MaterialTheme.typography.titleSmall)
        if (partialFailedLines.isNotEmpty()) {
            Text(
                stringResource(Res.string.backup_partial_warning, partialFailedLines.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        errorMessage?.let { error ->
            Text(
                error.resolve(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { selection.selectAll(true) }) { Text(stringResource(Res.string.backup_select_all)) }
            TextButton(onClick = { selection.selectAll(false) }) { Text(stringResource(Res.string.backup_select_none)) }
        }
        selection.items.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider()
            AndroidRestoreAccountRow(
                item = item,
                checked = selection.checkedAccounts[item.decrypted.npub] == true,
                onCheckedChange = { selection.checkedAccounts[item.decrypted.npub] = it },
                isAppChecked = { appKey -> selection.checkedApps[item.decrypted.npub to appKey] == true },
                onAppCheckedChange = { appKey, value -> selection.checkedApps[item.decrypted.npub to appKey] = value },
                now = selection.now,
            )
        }
        if (sensitiveSelected) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = selection.sensitiveConfirmed,
                        role = Role.Checkbox,
                        onValueChange = { selection.sensitiveConfirmed = it },
                    ),
            ) {
                Checkbox(checked = selection.sensitiveConfirmed, onCheckedChange = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(Res.string.backup_confirm_sensitive_checkbox),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun AndroidRestoreAccountRow(
    item: AndroidAccountRestoreItem,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    isAppChecked: (String) -> Boolean,
    onAppCheckedChange: (String, Boolean) -> Unit,
    now: Long,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange),
        ) {
            Checkbox(checked = checked, onCheckedChange = null)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(item.decrypted.name.ifBlank { item.decrypted.npub.toShortenHex() }, style = MaterialTheme.typography.titleSmall)
                Text(item.decrypted.npub.toShortenHex(), style = MaterialTheme.typography.bodySmall)
                val notes = buildList {
                    if (item.decrypted.seedWords != null) add(stringResource(Res.string.backup_has_recovery_phrase))
                    if (item.alreadyExists) add(stringResource(Res.string.backup_account_already_exists))
                }
                if (notes.isNotEmpty()) {
                    Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (item.decrypted.appDecryptFailed) {
            Text(
                stringResource(Res.string.backup_apps_decrypt_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (checked) {
            item.activeApps.forEach { app ->
                AndroidRestoreAppRow(
                    app = app,
                    checked = isAppChecked(app.key),
                    onCheckedChange = { onAppCheckedChange(app.key, it) },
                    now = now,
                )
            }
        }
    }
}

@Composable
private fun AndroidRestoreAppRow(
    app: BackupApplication,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    now: Long,
) {
    val key = if (app.relays.isEmpty()) app.key else app.key.toShortenHex()
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(start = 24.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(app.name.ifBlank { key }, style = MaterialTheme.typography.bodyMedium)
            Text("${stringResource(Res.string.permissions)}: ${app.permissions.size}", style = MaterialTheme.typography.bodySmall)
            if (app.relays.isNotEmpty()) {
                Text("${stringResource(Res.string.relays_used)}: ${app.relays.joinToString()}", style = MaterialTheme.typography.bodySmall)
            }
            if (hasSensitivePermissions(app, now)) {
                Text(
                    stringResource(Res.string.backup_sensitive_permissions_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
