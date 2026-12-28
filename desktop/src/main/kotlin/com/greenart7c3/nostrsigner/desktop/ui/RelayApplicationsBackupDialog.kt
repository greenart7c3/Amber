package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.greenart7c3.nostrsigner.common.backup.DesktopAppPartition
import com.greenart7c3.nostrsigner.common.backup.hasSensitivePermissions
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.applications_backup
import com.greenart7c3.nostrsigner.commonsui.applications_backup_explainer
import com.greenart7c3.nostrsigner.commonsui.backup_checking_relays
import com.greenart7c3.nostrsigner.commonsui.backup_failed
import com.greenart7c3.nostrsigner.commonsui.backup_now
import com.greenart7c3.nostrsigner.commonsui.backup_restoring
import com.greenart7c3.nostrsigner.commonsui.backup_skipped_incompatible_apps
import com.greenart7c3.nostrsigner.commonsui.backup_success
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.d_close
import com.greenart7c3.nostrsigner.commonsui.d_working
import com.greenart7c3.nostrsigner.commonsui.restore_confirm_text
import com.greenart7c3.nostrsigner.commonsui.restore_confirm_title
import com.greenart7c3.nostrsigner.commonsui.restore_failed
import com.greenart7c3.nostrsigner.commonsui.restore_from_relays
import com.greenart7c3.nostrsigner.commonsui.restore_no_backup_found
import com.greenart7c3.nostrsigner.commonsui.restore_success
import com.greenart7c3.nostrsigner.commonsui.signin_restore_accept
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.DesktopApplicationBackup
import com.greenart7c3.nostrsigner.desktop.core.DesktopRelayBackupFetchResult
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun RelayApplicationsBackupDialog(
    account: DesktopAccount,
    autoFetchOnOpen: Boolean = false,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val lockStatus by PassphraseLock.state.collectAsState()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var fetchedPartition by remember { mutableStateOf<DesktopAppPartition?>(null) }

    LaunchedEffect(lockStatus) {
        if (lockStatus != PassphraseLock.Status.UNLOCKED) currentOnDismiss()
    }

    LaunchedEffect(autoFetchOnOpen, account.npub) {
        if (autoFetchOnOpen) {
            fetchRelayBackup(account, scope, { isBusy, label ->
                busy = isBusy
                busyLabel = label
            }) { fetchedPartition = it }
        }
    }

    val partition = fetchedPartition
    if (partition != null) {
        RelayRestoreConfirmDialog(
            account = account,
            partition = partition,
            onDismiss = {
                fetchedPartition = null
                if (autoFetchOnOpen) onDismiss()
            },
            onRestore = {
                fetchedPartition = null
                onDismiss()
            },
        )
    } else {
        RelayBackupActionsDialog(
            busy = busy,
            busyLabel = busyLabel,
            onBackupNow = { publishRelayBackup(account, scope) { busy = it } },
            onRestoreFromRelays = {
                fetchRelayBackup(account, scope, { isBusy, label ->
                    busy = isBusy
                    busyLabel = label
                }) { fetchedPartition = it }
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun RelayBackupActionsDialog(
    busy: Boolean,
    busyLabel: String,
    onBackupNow: () -> Unit,
    onRestoreFromRelays: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(),
        title = { Text(stringResource(Res.string.applications_backup)) },
        text = {
            val scroll = rememberScrollState()
            val maxHeight = responsiveDialogBodyMaxHeight(LocalWindowContentSize.current.height)
            Column(
                Modifier.heightIn(max = maxHeight).touchDragScroll(scroll).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(Res.string.applications_backup_explainer), style = MaterialTheme.typography.bodySmall)
                if (busy && busyLabel.isNotBlank()) {
                    Text(busyLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AmberButton(
                    text = if (busy) stringResource(Res.string.d_working) else stringResource(Res.string.backup_now),
                    fillWidth = true,
                    enabled = !busy,
                    onClick = onBackupNow,
                )
                AmberOutlinedButton(
                    text = if (busy) stringResource(Res.string.d_working) else stringResource(Res.string.restore_from_relays),
                    fillWidth = true,
                    enabled = !busy,
                    onClick = onRestoreFromRelays,
                )
            }
        },
        confirmButton = {
            AmberTextButton(text = stringResource(Res.string.d_close), enabled = !busy, onClick = onDismiss)
        },
    )
}

private fun publishRelayBackup(
    account: DesktopAccount,
    scope: CoroutineScope,
    onBusy: (Boolean) -> Unit,
) {
    onBusy(true)
    scope.launch {
        try {
            val ok = withContext(Dispatchers.IO) { DesktopApplicationBackup.publishBackup(account) }
            Toaster.toast(if (ok) getString(Res.string.backup_success) else getString(Res.string.backup_failed))
        } finally {
            onBusy(false)
        }
    }
}

private fun fetchRelayBackup(
    account: DesktopAccount,
    scope: CoroutineScope,
    onBusy: (Boolean, String) -> Unit,
    onFound: (DesktopAppPartition) -> Unit,
) {
    scope.launch {
        onBusy(true, getString(Res.string.backup_checking_relays))
        try {
            when (val fetched = withContext(Dispatchers.IO) { DesktopApplicationBackup.fetchLatestPayload(account) }) {
                is DesktopRelayBackupFetchResult.Found -> onFound(fetched.partition)
                DesktopRelayBackupFetchResult.NoBackupFound -> Toaster.toast(getString(Res.string.restore_no_backup_found))
                is DesktopRelayBackupFetchResult.Failed -> Toaster.toast(getString(Res.string.restore_failed, fetched.message))
            }
        } finally {
            onBusy(false, "")
        }
    }
}

@Composable
private fun RelayRestoreConfirmDialog(
    account: DesktopAccount,
    partition: DesktopAppPartition,
    onDismiss: () -> Unit,
    onRestore: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val now = remember(partition) { TimeUtils.now() }
    val existingKeys = remember(account.npub, partition) {
        AmberDesktop.store(account.npub).apps.value.mapTo(mutableSetOf()) { it.app.key }
    }
    val checked = remember(partition) {
        mutableStateMapOf<String, Boolean>().apply { partition.compatible.forEach { put(it.key, true) } }
    }
    var sensitiveConfirmed by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }

    val selectedApps = partition.compatible.filter { checked[it.key] == true }
    val sensitiveSelected = selectedApps.any { hasSensitivePermissions(it, now) }

    AlertDialog(
        onDismissRequest = { if (!restoring) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(),
        title = { Text(stringResource(Res.string.restore_confirm_title)) },
        text = {
            RelayRestoreConfirmBody(
                partition = partition,
                existingKeys = existingKeys,
                isChecked = { checked[it] == true },
                onCheckedChange = { key, value -> checked[key] = value },
                now = now,
                sensitiveSelected = sensitiveSelected,
                sensitiveConfirmed = sensitiveConfirmed,
                onSensitiveConfirmedChange = { sensitiveConfirmed = it },
            )
        },
        confirmButton = {
            AmberButton(
                text = if (restoring) stringResource(Res.string.backup_restoring) else stringResource(Res.string.signin_restore_accept),
                enabled = !restoring && selectedApps.isNotEmpty() && (!sensitiveSelected || sensitiveConfirmed),
                onClick = {
                    restoring = true
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                DesktopApplicationBackup.restoreApps(account, selectedApps)
                            }
                            Toaster.toast(getString(Res.string.restore_success, result.apps, result.permissions))
                            onRestore()
                        } finally {
                            restoring = false
                        }
                    }
                },
            )
        },
        dismissButton = {
            AmberTextButton(text = stringResource(Res.string.cancel), enabled = !restoring, onClick = onDismiss)
        },
    )
}

@Composable
private fun RelayRestoreConfirmBody(
    partition: DesktopAppPartition,
    existingKeys: Set<String>,
    isChecked: (String) -> Boolean,
    onCheckedChange: (String, Boolean) -> Unit,
    now: Long,
    sensitiveSelected: Boolean,
    sensitiveConfirmed: Boolean,
    onSensitiveConfirmedChange: (Boolean) -> Unit,
) {
    val scroll = rememberScrollState()
    val maxHeight = responsiveDialogBodyMaxHeight(LocalWindowContentSize.current.height, maxCap = 420.dp)
    Column(
        Modifier.fillMaxWidth().heightIn(max = maxHeight).touchDragScroll(scroll).verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(Res.string.restore_confirm_text), style = MaterialTheme.typography.bodySmall)
        if (partition.skippedTotal > 0) {
            Text(
                stringResource(Res.string.backup_skipped_incompatible_apps, partition.skippedTotal),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        BackupAppsCheckList(
            apps = partition.compatible,
            existingAppKeys = existingKeys,
            isChecked = isChecked,
            onCheckedChange = onCheckedChange,
            now = now,
        )
        if (sensitiveSelected) {
            SensitiveConfirmationCheckbox(
                checked = sensitiveConfirmed,
                onCheckedChange = onSensitiveConfirmedChange,
            )
        }
    }
}
