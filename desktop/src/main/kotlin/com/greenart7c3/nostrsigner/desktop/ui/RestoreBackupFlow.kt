package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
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
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupDecryptResult
import com.greenart7c3.nostrsigner.common.backup.BackupInspectionResult
import com.greenart7c3.nostrsigner.common.backup.DecryptedBackupAccount
import com.greenart7c3.nostrsigner.common.backup.DesktopAppPartition
import com.greenart7c3.nostrsigner.common.backup.ParsedBackupFile
import com.greenart7c3.nostrsigner.common.backup.decryptBackupFile
import com.greenart7c3.nostrsigner.common.backup.hasSensitivePermissions
import com.greenart7c3.nostrsigner.common.backup.partitionDesktopCompatibleApps
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.backup_account_already_exists
import com.greenart7c3.nostrsigner.commonsui.backup_accounts_found
import com.greenart7c3.nostrsigner.commonsui.backup_app_already_exists
import com.greenart7c3.nostrsigner.commonsui.backup_apps_decrypt_failed
import com.greenart7c3.nostrsigner.commonsui.backup_check_relays_hint
import com.greenart7c3.nostrsigner.commonsui.backup_confirm_sensitive_checkbox
import com.greenart7c3.nostrsigner.commonsui.backup_decrypt_button
import com.greenart7c3.nostrsigner.commonsui.backup_decrypting
import com.greenart7c3.nostrsigner.commonsui.backup_error_empty
import com.greenart7c3.nostrsigner.commonsui.backup_error_invalid_format
import com.greenart7c3.nostrsigner.commonsui.backup_error_read_failed
import com.greenart7c3.nostrsigner.commonsui.backup_error_too_large
import com.greenart7c3.nostrsigner.commonsui.backup_error_unsupported_version
import com.greenart7c3.nostrsigner.commonsui.backup_error_wrong_password
import com.greenart7c3.nostrsigner.commonsui.backup_has_recovery_phrase
import com.greenart7c3.nostrsigner.commonsui.backup_partial_warning
import com.greenart7c3.nostrsigner.commonsui.backup_restore_summary
import com.greenart7c3.nostrsigner.commonsui.backup_restoring
import com.greenart7c3.nostrsigner.commonsui.backup_select_accounts_and_apps
import com.greenart7c3.nostrsigner.commonsui.backup_select_all
import com.greenart7c3.nostrsigner.commonsui.backup_select_none
import com.greenart7c3.nostrsigner.commonsui.backup_sensitive_permissions_warning
import com.greenart7c3.nostrsigner.commonsui.backup_skipped_incompatible_apps
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.choose_backup_file
import com.greenart7c3.nostrsigner.commonsui.d_back
import com.greenart7c3.nostrsigner.commonsui.d_close
import com.greenart7c3.nostrsigner.commonsui.d_policy_approve
import com.greenart7c3.nostrsigner.commonsui.d_policy_basic
import com.greenart7c3.nostrsigner.commonsui.d_policy_sign_all
import com.greenart7c3.nostrsigner.commonsui.encryption_password
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.password_is_required
import com.greenart7c3.nostrsigner.commonsui.permissions
import com.greenart7c3.nostrsigner.commonsui.relays_used
import com.greenart7c3.nostrsigner.commonsui.restore_from_backup
import com.greenart7c3.nostrsigner.commonsui.restore_from_relays
import com.greenart7c3.nostrsigner.commonsui.signin_restore_accept
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccountBackup
import com.greenart7c3.nostrsigner.desktop.core.DesktopFileInspectResult
import com.greenart7c3.nostrsigner.desktop.core.DesktopRestoreSelection
import com.greenart7c3.nostrsigner.desktop.core.DesktopRestoreSummary
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.toShortenHex
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

internal data class DesktopAccountRestoreItem(
    val decrypted: DecryptedBackupAccount,
    val alreadyExists: Boolean,
    val partition: DesktopAppPartition,
    val existingAppKeys: Set<String>,
)

@Stable
internal class RestoreBackupUiState {
    var selectedFile by mutableStateOf<File?>(null)
    var parsedFile by mutableStateOf<ParsedBackupFile?>(null)
    var password by mutableStateOf("")
    var statusMessage by mutableStateOf("")
    var errorMessage by mutableStateOf("")
    var working by mutableStateOf(false)
    var progressText by mutableStateOf("")
    var decryptedItems by mutableStateOf<List<DesktopAccountRestoreItem>?>(null)
    var partialFailedLines by mutableStateOf<List<Int>>(emptyList())
    var sensitiveConfirmed by mutableStateOf(false)
    var postRestoreRelayNpub by mutableStateOf<String?>(null)

    val checkedAccounts = mutableStateMapOf<String, Boolean>()
    val checkedApps = mutableStateMapOf<Pair<String, String>, Boolean>()

    fun applyDecrypted(accounts: List<DecryptedBackupAccount>, failedLines: List<Int>) {
        wipeSensitive()
        val now = TimeUtils.now()
        val items = accounts.map { decrypted ->
            val exists = AccountsStore.get(decrypted.npub) != null
            val existingKeys = if (exists) {
                AmberDesktop.store(decrypted.npub).apps.value.mapTo(mutableSetOf()) { it.app.key }
            } else {
                emptySet()
            }
            val rawApps = decrypted.applications?.applications.orEmpty()
            val partition = partitionDesktopCompatibleApps(rawApps, decrypted.hexKey, now)
            DesktopAccountRestoreItem(decrypted, exists, partition, existingKeys)
        }
        decryptedItems = items
        partialFailedLines = failedLines
        sensitiveConfirmed = false
        checkedAccounts.clear()
        checkedApps.clear()
        items.forEach { item ->
            checkedAccounts[item.decrypted.npub] = true
            item.partition.compatible.forEach { app ->
                checkedApps[item.decrypted.npub to app.key] = true
            }
        }
    }

    fun selectAllAccounts(selected: Boolean) {
        decryptedItems.orEmpty().forEach { item ->
            checkedAccounts[item.decrypted.npub] = selected
        }
    }

    fun hasSelectedAccount(): Boolean = decryptedItems.orEmpty().any { checkedAccounts[it.decrypted.npub] == true }

    fun hasSensitiveSelected(now: Long = TimeUtils.now()): Boolean = decryptedItems.orEmpty().any { item ->
        checkedAccounts[item.decrypted.npub] == true &&
            item.partition.compatible.any { app ->
                checkedApps[item.decrypted.npub to app.key] == true && hasSensitivePermissions(app, now)
            }
    }

    fun buildSelections(): List<DesktopRestoreSelection> = decryptedItems.orEmpty().mapNotNull { item ->
        if (checkedAccounts[item.decrypted.npub] != true) return@mapNotNull null
        val apps = item.partition.compatible.filter { checkedApps[item.decrypted.npub to it.key] == true }
        DesktopRestoreSelection(item.decrypted, apps)
    }

    fun clearDecryptedStep() {
        wipeSensitive()
        decryptedItems = null
        partialFailedLines = emptyList()
        sensitiveConfirmed = false
        checkedAccounts.clear()
        checkedApps.clear()
    }

    fun wipeSensitive() {
        decryptedItems.orEmpty().forEach { it.decrypted.wipe() }
        password = ""
    }
}

@Composable
internal fun RestoreBackupPane(
    setFirstAsCurrent: Boolean,
    modifier: Modifier = Modifier,
    onComplete: (DesktopRestoreSummary) -> Unit = {},
) {
    val state = remember { RestoreBackupUiState() }
    val scope = rememberCoroutineScope()
    val lockStatus by PassphraseLock.state.collectAsState()

    DisposableEffect(Unit) { onDispose { state.wipeSensitive() } }
    LaunchedEffect(lockStatus) {
        if (lockStatus != PassphraseLock.Status.UNLOCKED) state.wipeSensitive()
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RestoreBackupBody(
            state = state,
            scope = scope,
            setFirstAsCurrent = setFirstAsCurrent,
            onComplete = onComplete,
        )
    }
}

@Composable
internal fun RestoreBackupDialog(
    onDismiss: () -> Unit,
    onOpenRelayRestore: (String) -> Unit,
) {
    val state = remember { RestoreBackupUiState() }
    val scope = rememberCoroutineScope()
    val lockStatus by PassphraseLock.state.collectAsState()
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    DisposableEffect(Unit) { onDispose { state.wipeSensitive() } }
    LaunchedEffect(lockStatus) {
        if (lockStatus != PassphraseLock.Status.UNLOCKED) {
            state.wipeSensitive()
            currentOnDismiss()
        }
    }

    val relayNpub = state.postRestoreRelayNpub
    if (relayNpub != null) {
        PostRestoreRelayHintDialog(
            onCheckRelays = {
                state.postRestoreRelayNpub = null
                onDismiss()
                onOpenRelayRestore(relayNpub)
            },
            onDismiss = {
                state.postRestoreRelayNpub = null
                onDismiss()
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!state.working) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(),
        title = { Text(stringResource(Res.string.restore_from_backup)) },
        text = { RestoreBackupDialogBody(state = state, scope = scope, onDismiss = onDismiss) },
        confirmButton = {},
        dismissButton = {
            AmberTextButton(
                text = stringResource(Res.string.cancel),
                enabled = !state.working,
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun RestoreBackupDialogBody(
    state: RestoreBackupUiState,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
) {
    val scroll = rememberScrollState()
    val maxHeight = responsiveDialogBodyMaxHeight(LocalWindowContentSize.current.height)
    Column(
        Modifier.fillMaxWidth().heightIn(max = maxHeight).touchDragScroll(scroll).verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RestoreBackupBody(
            state = state,
            scope = scope,
            setFirstAsCurrent = Session.account.value == null,
            onComplete = { summary ->
                val fallbackNpub = summary.accountsWithoutEmbeddedApps.firstOrNull()
                if (fallbackNpub != null) {
                    state.postRestoreRelayNpub = fallbackNpub
                } else {
                    onDismiss()
                }
            },
        )
    }
}

@Composable
private fun PostRestoreRelayHintDialog(
    onCheckRelays: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(),
        title = { Text(stringResource(Res.string.restore_from_relays)) },
        text = { Text(stringResource(Res.string.backup_check_relays_hint)) },
        confirmButton = {
            AmberButton(text = stringResource(Res.string.restore_from_relays), onClick = onCheckRelays)
        },
        dismissButton = {
            AmberTextButton(text = stringResource(Res.string.d_close), onClick = onDismiss)
        },
    )
}

@Composable
private fun RestoreBackupBody(
    state: RestoreBackupUiState,
    scope: CoroutineScope,
    setFirstAsCurrent: Boolean,
    onComplete: (DesktopRestoreSummary) -> Unit,
) {
    val items = state.decryptedItems
    if (items == null) {
        RestorePickAndDecryptStep(state = state, scope = scope)
    } else {
        RestoreReviewAndSelectStep(
            state = state,
            items = items,
            scope = scope,
            setFirstAsCurrent = setFirstAsCurrent,
            onComplete = onComplete,
        )
    }
}

@Composable
private fun RestorePickAndDecryptStep(
    state: RestoreBackupUiState,
    scope: CoroutineScope,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AmberOutlinedButton(
            text = stringResource(Res.string.choose_backup_file),
            fillWidth = true,
            enabled = !state.working,
            onClick = { chooseAndInspectBackupFile(state, scope) },
        )
        if (state.statusMessage.isNotBlank()) {
            Text(state.statusMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.errorMessage.isNotBlank()) {
            Text(state.errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (state.parsedFile != null) {
            PassphraseField(
                label = Res.string.encryption_password,
                value = state.password,
                onValueChange = {
                    state.password = it
                    state.errorMessage = ""
                },
                enabled = !state.working,
            )
            AmberButton(
                text = if (state.working) state.progressText.ifBlank { stringResource(Res.string.backup_decrypt_button) } else stringResource(Res.string.backup_decrypt_button),
                fillWidth = true,
                enabled = !state.working && state.password.isNotBlank(),
                onClick = { decryptChosenBackup(state, scope) },
            )
        }
    }
}

private fun chooseAndInspectBackupFile(state: RestoreBackupUiState, scope: CoroutineScope) {
    if (state.working) return
    state.working = true
    scope.launch {
        try {
            val title = getString(Res.string.choose_backup_file)
            val file = FileChooser.pickBackupFileToOpen(title) ?: return@launch
            state.selectedFile = file
            state.parsedFile = null
            state.statusMessage = ""
            state.errorMessage = ""
            val inspected = withContext(Dispatchers.IO) { DesktopAccountBackup.inspectFile(file) }
            applyInspectionResult(state, inspected)
        } finally {
            state.working = false
        }
    }
}

private suspend fun applyInspectionResult(state: RestoreBackupUiState, inspected: DesktopFileInspectResult) {
    when (inspected) {
        is DesktopFileInspectResult.ReadFailed -> {
            state.errorMessage = getString(Res.string.backup_error_read_failed, inspected.message)
        }
        is DesktopFileInspectResult.Inspected -> when (val result = inspected.result) {
            is BackupInspectionResult.Ready -> {
                state.parsedFile = result.parsed
                state.statusMessage = getString(Res.string.backup_accounts_found, result.parsed.lines.size, inspected.file.name)
            }
            BackupInspectionResult.Empty -> state.errorMessage = getString(Res.string.backup_error_empty)
            is BackupInspectionResult.TooLarge -> state.errorMessage = getString(Res.string.backup_error_too_large)
            is BackupInspectionResult.UnsupportedVersion ->
                state.errorMessage = getString(Res.string.backup_error_unsupported_version, result.version)
            BackupInspectionResult.UnsupportedFormat -> state.errorMessage = getString(Res.string.backup_error_invalid_format)
        }
    }
}

private fun decryptChosenBackup(state: RestoreBackupUiState, scope: CoroutineScope) {
    val parsed = state.parsedFile ?: return
    if (state.password.isBlank()) {
        state.errorMessage = getStringBlocking(Res.string.password_is_required)
        return
    }
    state.working = true
    state.errorMessage = ""
    scope.launch {
        try {
            val result = withContext(Dispatchers.Default) {
                decryptBackupFile(parsed, state.password) { current, total ->
                    state.progressText = getStringBlocking(Res.string.backup_decrypting, current, total)
                }
            }
            when (result) {
                is BackupDecryptResult.Success -> state.applyDecrypted(result.accounts, result.failedLines)
                BackupDecryptResult.WrongPassword -> state.errorMessage = getString(Res.string.backup_error_wrong_password)
                is BackupDecryptResult.Failed ->
                    state.errorMessage = getString(Res.string.backup_partial_warning, result.failedLines.joinToString(", "))
            }
        } finally {
            state.working = false
            state.progressText = ""
        }
    }
}

@Composable
private fun RestoreReviewAndSelectStep(
    state: RestoreBackupUiState,
    items: List<DesktopAccountRestoreItem>,
    scope: CoroutineScope,
    setFirstAsCurrent: Boolean,
    onComplete: (DesktopRestoreSummary) -> Unit,
) {
    val now = remember(items) { TimeUtils.now() }
    val sensitiveSelected = state.hasSensitiveSelected(now)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(Res.string.backup_select_accounts_and_apps), style = MaterialTheme.typography.titleSmall)
        if (state.partialFailedLines.isNotEmpty()) {
            Text(
                stringResource(Res.string.backup_partial_warning, state.partialFailedLines.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AmberTextButton(text = stringResource(Res.string.backup_select_all), onClick = { state.selectAllAccounts(true) })
            AmberTextButton(text = stringResource(Res.string.backup_select_none), onClick = { state.selectAllAccounts(false) })
        }

        items.forEach { item ->
            AccountRestoreCard(
                item = item,
                checked = state.checkedAccounts[item.decrypted.npub] == true,
                onCheckedChange = { state.checkedAccounts[item.decrypted.npub] = it },
                isAppChecked = { appKey -> state.checkedApps[item.decrypted.npub to appKey] == true },
                onAppCheckedChange = { appKey, checked -> state.checkedApps[item.decrypted.npub to appKey] = checked },
                now = now,
            )
        }

        if (sensitiveSelected) {
            SensitiveConfirmationCheckbox(
                checked = state.sensitiveConfirmed,
                onCheckedChange = { state.sensitiveConfirmed = it },
            )
        }

        if (state.errorMessage.isNotBlank()) {
            Text(state.errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AmberOutlinedButton(
                text = stringResource(Res.string.d_back),
                enabled = !state.working,
                onClick = { state.clearDecryptedStep() },
            )
            AmberButton(
                text = if (state.working) stringResource(Res.string.backup_restoring) else stringResource(Res.string.signin_restore_accept),
                enabled = !state.working && state.hasSelectedAccount() && (!sensitiveSelected || state.sensitiveConfirmed),
                modifier = Modifier.weight(1f),
                onClick = { executeDesktopRestore(state, scope, setFirstAsCurrent, onComplete) },
            )
        }
    }
}

private fun executeDesktopRestore(
    state: RestoreBackupUiState,
    scope: CoroutineScope,
    setFirstAsCurrent: Boolean,
    onCompleted: (DesktopRestoreSummary) -> Unit,
) {
    val selections = state.buildSelections()
    if (selections.isEmpty()) return
    state.working = true
    state.errorMessage = ""
    scope.launch {
        try {
            val summary = withContext(Dispatchers.IO) {
                DesktopAccountBackup.restoreSelected(selections, setFirstAsCurrent = setFirstAsCurrent)
            }
            val firstNpub = summary.firstRestoredNpub
            if (setFirstAsCurrent && firstNpub != null) {
                AmberDesktop.account(firstNpub)?.let { Session.onAccountAdded(it) }
            }
            state.clearDecryptedStep()
            Toaster.toast(
                getString(
                    Res.string.backup_restore_summary,
                    summary.accountsRestored,
                    summary.applicationsRestored,
                    summary.permissionsRestored,
                ),
            )
            onCompleted(summary)
        } catch (e: Exception) {
            state.errorMessage = e.message ?: "Restore failed"
        } finally {
            state.working = false
        }
    }
}

@Composable
private fun AccountRestoreCard(
    item: DesktopAccountRestoreItem,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    isAppChecked: (String) -> Boolean,
    onAppCheckedChange: (String, Boolean) -> Unit,
    now: Long,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange),
            ) {
                Checkbox(checked = checked, onCheckedChange = null, colors = amberCheckboxColors())
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.decrypted.name.ifBlank { item.decrypted.npub.toShortenHex() },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        item.decrypted.npub.toShortenHex(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AccountRestoreBadges(item)
                }
            }
            if (item.decrypted.appDecryptFailed) {
                Text(
                    stringResource(Res.string.backup_apps_decrypt_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (item.partition.skippedTotal > 0) {
                Text(
                    stringResource(Res.string.backup_skipped_incompatible_apps, item.partition.skippedTotal),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (checked && item.partition.compatible.isNotEmpty()) {
                HorizontalDivider()
                BackupAppsCheckList(
                    apps = item.partition.compatible,
                    existingAppKeys = item.existingAppKeys,
                    isChecked = isAppChecked,
                    onCheckedChange = onAppCheckedChange,
                    now = now,
                )
            }
        }
    }
}

@Composable
private fun AccountRestoreBadges(item: DesktopAccountRestoreItem) {
    val policyText = when (item.decrypted.signPolicy) {
        0 -> stringResource(Res.string.d_policy_basic)
        2 -> stringResource(Res.string.d_policy_sign_all)
        else -> stringResource(Res.string.d_policy_approve)
    }
    val parts = buildList {
        add(policyText)
        if (item.decrypted.seedWords != null) add(stringResource(Res.string.backup_has_recovery_phrase))
        if (item.alreadyExists) add(stringResource(Res.string.backup_account_already_exists))
    }
    Text(
        parts.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun BackupAppsCheckList(
    apps: List<BackupApplication>,
    existingAppKeys: Set<String>,
    isChecked: (String) -> Boolean,
    onCheckedChange: (String, Boolean) -> Unit,
    now: Long,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        apps.forEach { app ->
            val checked = isChecked(app.key)
            val sensitive = hasSensitivePermissions(app, now)
            val exists = app.key in existingAppKeys
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onCheckedChange(app.key, it) })
                    .padding(start = 12.dp),
            ) {
                Checkbox(checked = checked, onCheckedChange = null, colors = amberCheckboxColors())
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(app.name.ifBlank { app.key.toShortenHex() }, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${app.key.toShortenHex()} · ${stringResource(Res.string.permissions)}: ${app.permissions.size}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (app.relays.isNotEmpty()) {
                        Text(
                            "${stringResource(Res.string.relays_used)}: ${app.relays.joinToString()}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (exists) {
                        Text(
                            stringResource(Res.string.backup_app_already_exists),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (sensitive) {
                        Text(
                            stringResource(Res.string.backup_sensitive_permissions_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SensitiveConfirmationCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, colors = amberCheckboxColors())
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(Res.string.backup_confirm_sensitive_checkbox),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
