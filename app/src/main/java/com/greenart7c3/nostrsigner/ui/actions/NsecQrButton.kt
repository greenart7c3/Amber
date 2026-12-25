package com.greenart7c3.nostrsigner.ui.actions

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.backup.BackupPasswordError
import com.greenart7c3.nostrsigner.common.backup.validateEncryptionPassword
import com.greenart7c3.nostrsigner.commonsui.AmberIcons
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.encrypt_and_show_qr_code
import com.greenart7c3.nostrsigner.commonsui.failed_to_encrypt_key
import com.greenart7c3.nostrsigner.commonsui.failed_to_export_key
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.password_is_required
import com.greenart7c3.nostrsigner.commonsui.password_too_short
import com.greenart7c3.nostrsigner.commonsui.show_qr_code
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.ui.LocalAppScope
import com.greenart7c3.nostrsigner.ui.components.SensitiveActionAuthDialog
import com.greenart7c3.nostrsigner.ui.components.rememberSensitiveActionAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private suspend fun exportNsec(
    account: Account,
    context: Context,
): String? = try {
    account.keyExport.getNsec()
} catch (e: Exception) {
    if (e is CancellationException) throw e
    AmberLog.e(Amber.TAG, "Failed to export secret key", e)
    withContext(Dispatchers.Main) {
        Toast.makeText(context, getStringBlocking(Res.string.failed_to_export_key), Toast.LENGTH_SHORT).show()
    }
    null
}

private suspend fun encryptForQr(
    account: Account,
    password: String,
    context: Context,
): String? {
    val errorRes = when (validateEncryptionPassword(password)) {
        BackupPasswordError.REQUIRED -> Res.string.password_is_required
        BackupPasswordError.TOO_SHORT -> Res.string.password_too_short
        else -> null
    }
    if (errorRes != null) {
        withContext(Dispatchers.Main) {
            Toast.makeText(context, getStringBlocking(errorRes), Toast.LENGTH_SHORT).show()
        }
        return null
    }
    return try {
        account.keyExport.nip49Encrypt(password)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        AmberLog.e(Amber.TAG, "Failed to encrypt secret key for QR", e)
        withContext(Dispatchers.Main) {
            Toast.makeText(context, getStringBlocking(Res.string.failed_to_encrypt_key), Toast.LENGTH_SHORT).show()
        }
        null
    }
}

@Composable
internal fun NSecQrButton(
    account: Account,
    password: String,
    onValidatePassword: () -> Boolean,
    onLoading: (Boolean) -> Unit,
    onBackupFinish: () -> Unit,
    onShowQrCode: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val appScope = LocalAppScope.current
    val context = LocalContext.current
    val showDialog = remember { mutableStateOf(false) }
    val auth = rememberSensitiveActionAuth()

    SensitiveActionAuthDialog(auth)

    if (showDialog.value) {
        NsecQrDialog(
            account = account,
            onBackupFinish = onBackupFinish,
            onClose = { showDialog.value = false },
        )
    }

    val showQr: () -> Unit = {
        if (password.isNotBlank()) {
            appScope.launch {
                onLoading(true)
                try {
                    encryptForQr(account, password, context)?.let { ncryptsec ->
                        account.didBackup = true
                        onBackupFinish()
                        onShowQrCode(ncryptsec)
                    }
                } finally {
                    onLoading(false)
                }
            }
        } else {
            showDialog.value = true
        }
    }

    val text = stringResource(if (password.isBlank()) Res.string.show_qr_code else Res.string.encrypt_and_show_qr_code)

    BackupIconButton(
        modifier = modifier,
        icon = { Icon(AmberIcons.Outlined.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp)) },
        text = text,
        onClick = {
            if (!onValidatePassword()) return@BackupIconButton
            auth.authenticate(title = text, onApproved = showQr)
        },
    )
}

@Composable
private fun NsecQrDialog(
    account: Account,
    onBackupFinish: () -> Unit,
    onClose: () -> Unit,
) {
    val appScope = LocalAppScope.current
    val context = LocalContext.current
    var nsec by remember { mutableStateOf("") }
    val currentOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(Unit) {
        launch(Dispatchers.IO) {
            val exported = exportNsec(account, context)
            if (exported == null) currentOnClose() else nsec = exported
        }
    }
    if (nsec.isNotBlank()) {
        QrCodeDialog(content = nsec) {
            appScope.launch {
                account.didBackup = true
                onBackupFinish()
                onClose()
            }
        }
    }
}
