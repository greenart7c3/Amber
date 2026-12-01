package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.d_change_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_change_passphrase_disables_hello
import com.greenart7c3.nostrsigner.commonsui.d_change_the_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_current_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_failed_update_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_lock_15min
import com.greenart7c3.nostrsigner.commonsui.d_lock_1hour
import com.greenart7c3.nostrsigner.commonsui.d_lock_5min
import com.greenart7c3.nostrsigner.commonsui.d_lock_after
import com.greenart7c3.nostrsigner.commonsui.d_lock_never
import com.greenart7c3.nostrsigner.commonsui.d_lock_now
import com.greenart7c3.nostrsigner.commonsui.d_new_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_os_secret_unavailable
import com.greenart7c3.nostrsigner.commonsui.d_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_passphrase_changed
import com.greenart7c3.nostrsigner.commonsui.d_passphrase_never_stored
import com.greenart7c3.nostrsigner.commonsui.d_passphrases_no_match
import com.greenart7c3.nostrsigner.commonsui.d_repeat_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_use_12_chars
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_confirm
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_disable_failed
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_disabled
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_enable_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_enabled
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_failed
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_not_configured
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_prompt_enable
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_store_failed
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_sub
import com.greenart7c3.nostrsigner.commonsui.d_working
import com.greenart7c3.nostrsigner.commonsui.d_wrong_current_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_wrong_passphrase
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.save
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.WindowsHello
import com.greenart7c3.nostrsigner.desktop.core.WindowsHelloAvailability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PassphraseField(
    label: StringResource,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    autoFocus: Boolean = false,
) {
    val focusRequester = remember { FocusRequester() }
    if (autoFocus) {
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        enabled = enabled,
        modifier = modifier.fillMaxWidth().let { if (autoFocus) it.focusRequester(focusRequester) else it },
    )
}

@Composable
internal fun ColumnScope.SecuritySection() {
    val settings by SettingsStore.settings.collectAsState()
    var showChangeDialog by remember { mutableStateOf(false) }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AmberOutlinedButton(
            text = stringResource(Res.string.d_lock_now),
            onClick = { PassphraseLock.lock() },
        )
        AmberOutlinedButton(
            text = stringResource(Res.string.d_change_passphrase),
            onClick = { showChangeDialog = true },
        )
    }
    Spacer(Modifier.height(8.dp))
    Text(stringResource(Res.string.d_lock_after), style = MaterialTheme.typography.bodySmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            0 to stringResource(Res.string.d_lock_never),
            5 to stringResource(Res.string.d_lock_5min),
            15 to stringResource(Res.string.d_lock_15min),
            60 to stringResource(Res.string.d_lock_1hour),
        ).forEach { (minutes, label) ->
            FilterChip(
                selected = settings.autoLockMinutes == minutes,
                onClick = {
                    SettingsStore.update { it.copy(autoLockMinutes = minutes) }
                    PassphraseLock.touch()
                },
                label = { Text(label) },
            )
        }
    }

    if (WindowsHello.isSupportedPlatform()) {
        Spacer(Modifier.height(8.dp))
        WindowsHelloSetting()
    }

    if (showChangeDialog) {
        ChangePassphraseDialog { showChangeDialog = false }
    }
}

@Composable
private fun WindowsHelloSetting(modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val helloEnabled by PassphraseLock.windowsHelloEnabled.collectAsState()
    var availability by remember { mutableStateOf(WindowsHelloAvailability.UNAVAILABLE) }
    var working by remember { mutableStateOf(false) }
    var showEnableDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        availability = withContext(Dispatchers.IO) { WindowsHello.checkAvailability() }
    }

    if (availability == WindowsHelloAvailability.AVAILABLE || helloEnabled) {
        SettingSwitch(
            title = stringResource(Res.string.d_windows_hello),
            description = stringResource(Res.string.d_windows_hello_sub),
            checked = helloEnabled,
            enabled = !working,
            modifier = modifier,
            onCheckedChange = { enable ->
                if (working) return@SettingSwitch
                if (enable) {
                    showEnableDialog = true
                } else {
                    working = true
                    scope.launch {
                        try {
                            disableWindowsHelloWithToast()
                        } finally {
                            working = false
                        }
                    }
                }
            },
        )
    } else if (availability == WindowsHelloAvailability.NOT_CONFIGURED) {
        Text(
            stringResource(Res.string.d_windows_hello_not_configured),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
    }

    if (showEnableDialog) {
        EnableWindowsHelloDialog { showEnableDialog = false }
    }
}

@Composable
private fun EnableWindowsHelloDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var passphrase by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }

    fun submit() {
        if (passphrase.isEmpty() || working) return
        working = true
        scope.launch {
            try {
                if (enableWindowsHelloWithPassphrase(passphrase)) onDismiss()
            } finally {
                passphrase = ""
                working = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(Res.string.d_windows_hello)) },
        text = {
            Column {
                Text(stringResource(Res.string.d_windows_hello_enable_passphrase), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                PassphraseField(
                    label = Res.string.d_passphrase,
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    enabled = !working,
                    autoFocus = true,
                    modifier = Modifier.onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyUp && (event.key == Key.Enter || event.key == Key.NumPadEnter)) {
                            submit()
                            true
                        } else {
                            false
                        }
                    },
                )
            }
        },
        confirmButton = {
            AmberTextButton(
                text = if (working) stringResource(Res.string.d_working) else stringResource(Res.string.d_windows_hello_confirm),
                enabled = passphrase.isNotEmpty() && !working,
                onClick = ::submit,
            )
        },
        dismissButton = {
            AmberTextButton(
                text = stringResource(Res.string.cancel),
                enabled = !working,
                onClick = onDismiss,
            )
        },
    )
}

private suspend fun disableWindowsHelloWithToast() {
    val cleared = try {
        withContext(Dispatchers.IO) { PassphraseLock.disableWindowsHello() }
    } catch (_: Exception) {
        false
    }
    val msg = if (cleared) Res.string.d_windows_hello_disabled else Res.string.d_windows_hello_disable_failed
    Toaster.toast(getString(msg))
}

private suspend fun enableWindowsHelloWithPassphrase(passphrase: String): Boolean {
    val reason = getString(Res.string.d_windows_hello_prompt_enable)
    val result = try {
        withContext(Dispatchers.IO) { PassphraseLock.enableWindowsHello(passphrase.toCharArray(), reason) }
    } catch (_: Exception) {
        PassphraseLock.EnableHelloResult.Failed
    }
    return when (result) {
        PassphraseLock.EnableHelloResult.Enabled -> {
            Toaster.toast(getString(Res.string.d_windows_hello_enabled))
            true
        }
        PassphraseLock.EnableHelloResult.WrongPassphrase -> {
            Toaster.toast(getString(Res.string.d_wrong_passphrase))
            false
        }
        PassphraseLock.EnableHelloResult.Canceled -> false
        PassphraseLock.EnableHelloResult.StoreFailed -> {
            Toaster.toast(getString(Res.string.d_windows_hello_store_failed))
            false
        }
        is PassphraseLock.EnableHelloResult.OsSecretUnavailable -> {
            Toaster.toast(getString(Res.string.d_os_secret_unavailable, result.storeDescription))
            false
        }
        PassphraseLock.EnableHelloResult.Unavailable,
        PassphraseLock.EnableHelloResult.Failed,
        -> {
            Toaster.toast(getString(Res.string.d_windows_hello_failed))
            false
        }
    }
}

@Composable
private fun ChangePassphraseDialog(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val helloEnabled by PassphraseLock.windowsHelloEnabled.collectAsState()
    var current by remember { mutableStateOf("") }
    var newPassphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(Res.string.d_change_the_passphrase)) },
        text = {
            Column {
                Text(stringResource(Res.string.d_passphrase_never_stored), style = MaterialTheme.typography.bodySmall)
                if (helloEnabled) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(Res.string.d_change_passphrase_disables_hello),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(8.dp))
                PassphraseField(label = Res.string.d_current_passphrase, value = current, onValueChange = { current = it }, autoFocus = true)
                Spacer(Modifier.height(8.dp))
                PassphraseField(label = Res.string.d_new_passphrase, value = newPassphrase, onValueChange = { newPassphrase = it })
                Spacer(Modifier.height(8.dp))
                PassphraseField(label = Res.string.d_repeat_passphrase, value = confirm, onValueChange = { confirm = it })
            }
        },
        confirmButton = {
            AmberTextButton(
                text = if (working) stringResource(Res.string.d_working) else stringResource(Res.string.save),
                enabled = !working,
                onClick = {
                    val error = validateNewPassphrase(newPassphrase, confirm)
                    if (error != null) {
                        Toaster.toast(getStringBlocking(error))
                        return@AmberTextButton
                    }
                    working = true
                    scope.launch {
                        try {
                            if (applyPassphraseChange(current, newPassphrase)) onDismiss()
                        } finally {
                            working = false
                        }
                    }
                },
            )
        },
        dismissButton = {
            AmberTextButton(
                text = stringResource(Res.string.cancel),
                enabled = !working,
                onClick = onDismiss,
            )
        },
    )
}

private fun validateNewPassphrase(newPassphrase: String, confirm: String): StringResource? = when {
    newPassphrase.length < PassphraseLock.MIN_PASSPHRASE_LENGTH -> Res.string.d_use_12_chars
    newPassphrase != confirm -> Res.string.d_passphrases_no_match
    else -> null
}

private suspend fun applyPassphraseChange(current: String, newPassphrase: String): Boolean = try {
    if (PassphraseLock.changePassphrase(current.toCharArray(), newPassphrase.toCharArray())) {
        Toaster.toast(getStringBlocking(Res.string.d_passphrase_changed))
        true
    } else {
        Toaster.toast(getStringBlocking(Res.string.d_wrong_current_passphrase))
        false
    }
} catch (e: PassphraseLock.OsSecretUnavailableException) {
    Toaster.toast(getStringBlocking(Res.string.d_os_secret_unavailable, e.storeDescription))
    false
} catch (e: Exception) {
    Toaster.toast(e.message ?: getStringBlocking(Res.string.d_failed_update_passphrase))
    false
}
