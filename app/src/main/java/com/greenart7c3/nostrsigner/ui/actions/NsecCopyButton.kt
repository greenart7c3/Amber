package com.greenart7c3.nostrsigner.ui.actions

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.common.backup.BackupPasswordError
import com.greenart7c3.nostrsigner.common.backup.validateEncryptionPassword
import com.greenart7c3.nostrsigner.commonsui.AmberIcons
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.copy_to_clipboard
import com.greenart7c3.nostrsigner.commonsui.encrypt_and_copy_to_clipboard
import com.greenart7c3.nostrsigner.commonsui.failed_to_encrypt_key
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.password_is_required
import com.greenart7c3.nostrsigner.commonsui.password_too_short
import com.greenart7c3.nostrsigner.commonsui.secret_key_copied_to_clipboard
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.ui.LocalAppScope
import com.greenart7c3.nostrsigner.ui.components.SensitiveActionAuthDialog
import com.greenart7c3.nostrsigner.ui.components.rememberSensitiveActionAuth
import com.greenart7c3.nostrsigner.ui.setSensitiveClip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun NSecCopyButton(
    account: Account,
    password: String,
    onValidatePassword: () -> Boolean,
    onLoading: (Boolean) -> Unit,
    onBackupFinish: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appScope = LocalAppScope.current
    val appContext = LocalContext.current.applicationContext
    val clipboardManager = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val auth = rememberSensitiveActionAuth()

    SensitiveActionAuthDialog(auth)

    val text = stringResource(if (password.isBlank()) Res.string.copy_to_clipboard else Res.string.encrypt_and_copy_to_clipboard)

    BackupIconButton(
        modifier = modifier,
        icon = { Icon(AmberIcons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp)) },
        text = text,
        onClick = {
            if (!onValidatePassword()) return@BackupIconButton
            auth.authenticate(title = text) {
                scope.launch(Dispatchers.IO) {
                    if (password.isNotBlank()) {
                        encryptCopyNSec(password, appContext, account, clipboardManager, appScope, onLoading, onBackupFinish)
                    } else {
                        account.didBackup = true
                        copyNSec(account, clipboardManager, onBackupFinish)
                    }
                }
            }
        },
    )
}

private fun copyNSec(
    account: Account,
    clipboardManager: Clipboard,
    onBackupFinish: () -> Unit,
) {
    account.keyExport.copyToClipboard(clipboardManager)
    onBackupFinish()
}

private fun encryptCopyNSec(
    password: String,
    context: Context,
    account: Account,
    clipboardManager: Clipboard,
    appScope: CoroutineScope,
    onLoading: (Boolean) -> Unit,
    onBackupFinish: () -> Unit,
) {
    val errorRes = when (validateEncryptionPassword(password)) {
        BackupPasswordError.REQUIRED -> Res.string.password_is_required
        BackupPasswordError.TOO_SHORT -> Res.string.password_too_short
        else -> null
    }
    if (errorRes != null) {
        appScope.launch(Dispatchers.Main) {
            Toast.makeText(context, getStringBlocking(errorRes), Toast.LENGTH_SHORT).show()
        }
    } else {
        appScope.launch(Dispatchers.IO) {
            onLoading(true)
            try {
                val key = account.keyExport.nip49Encrypt(password)
                account.didBackup = true
                onBackupFinish()
                appScope.launch(Dispatchers.Main) {
                    clipboardManager.setSensitiveClip(context, key)
                    Toast.makeText(context, getStringBlocking(Res.string.secret_key_copied_to_clipboard), Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                appScope.launch(Dispatchers.Main) {
                    Toast.makeText(context, getStringBlocking(Res.string.failed_to_encrypt_key), Toast.LENGTH_SHORT).show()
                }
            } finally {
                onLoading(false)
            }
        }
    }
}
