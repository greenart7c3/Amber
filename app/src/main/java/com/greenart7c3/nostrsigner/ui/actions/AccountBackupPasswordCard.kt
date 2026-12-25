package com.greenart7c3.nostrsigner.ui.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.common.backup.BackupPasswordError
import com.greenart7c3.nostrsigner.common.backup.validateBackupPassword
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.account_backup_tips3_md
import com.greenart7c3.nostrsigner.commonsui.confirm_password
import com.greenart7c3.nostrsigner.commonsui.encryption_password
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.password_too_short
import com.greenart7c3.nostrsigner.commonsui.passwords_do_not_match
import com.greenart7c3.nostrsigner.ui.components.MarkdownText
import com.greenart7c3.nostrsigner.ui.components.PasswordTextField
import com.greenart7c3.nostrsigner.ui.theme.amoledBorder
import com.greenart7c3.nostrsigner.ui.theme.outlineIfAny
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Stable
internal class AccountBackupPasswordState {
    var password by mutableStateOf(TextFieldValue(""))
        private set
    var confirmation by mutableStateOf(TextFieldValue(""))
        private set
    var showPassword by mutableStateOf(false)
        private set
    var showConfirmation by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf("")
        private set

    fun onPasswordChange(value: TextFieldValue) {
        password = value
        if (value.text.isBlank()) confirmation = TextFieldValue("")
        if (errorMessage.isNotEmpty()) errorMessage = ""
    }

    fun onConfirmationChange(value: TextFieldValue) {
        confirmation = value
        if (errorMessage.isNotEmpty()) errorMessage = ""
    }

    fun togglePasswordVisibility() {
        showPassword = !showPassword
    }

    fun toggleConfirmationVisibility() {
        showConfirmation = !showConfirmation
    }

    fun validate(): Boolean {
        val error = singleAccountBackupPasswordError(password.text, confirmation.text)
        errorMessage = error?.let { getStringBlocking(it) }.orEmpty()
        return error == null
    }

    fun clear() {
        password = TextFieldValue("")
        confirmation = TextFieldValue("")
        errorMessage = ""
    }
}

internal fun singleAccountBackupPasswordError(
    password: String,
    confirmation: String,
): StringResource? {
    if (password.isBlank()) return null
    return when (validateBackupPassword(password, confirmation)) {
        BackupPasswordError.TOO_SHORT -> Res.string.password_too_short
        BackupPasswordError.MISMATCH -> Res.string.passwords_do_not_match
        else -> null
    }
}

@Composable
internal fun PasswordCard(
    state: AccountBackupPasswordState,
    onDone: () -> Unit,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth().outlineIfAny(amoledBorder(), CardDefaults.elevatedShape)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.encryption_password),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            val tipsContent = stringResource(Res.string.account_backup_tips3_md)
            MarkdownText(
                markdown = tipsContent,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(12.dp))
            BackupPasswordFields(state = state, onDone = onDone)
        }
    }
}

@Composable
private fun BackupPasswordFields(
    state: AccountBackupPasswordState,
    onDone: () -> Unit,
) {
    val hasPassword = state.password.text.isNotBlank()
    val hasError = state.errorMessage.isNotBlank()
    val errorSupporting: (@Composable () -> Unit)? = if (hasError) {
        { Text(text = state.errorMessage, color = MaterialTheme.colorScheme.error) }
    } else {
        null
    }

    Column {
        PasswordTextField(
            value = state.password,
            onValueChange = state::onPasswordChange,
            visible = state.showPassword,
            onToggleVisibility = state::togglePasswordVisibility,
            modifier = Modifier.fillMaxWidth(),
            imeAction = if (hasPassword) ImeAction.Next else ImeAction.Done,
            onSubmit = onDone,
            placeholder = { Text(text = stringResource(Res.string.encryption_password)) },
            isError = hasError,
            supportingText = if (!hasPassword) errorSupporting else null,
        )
        if (hasPassword) {
            Spacer(modifier = Modifier.height(8.dp))
            PasswordTextField(
                value = state.confirmation,
                onValueChange = state::onConfirmationChange,
                visible = state.showConfirmation,
                onToggleVisibility = state::toggleConfirmationVisibility,
                modifier = Modifier.fillMaxWidth(),
                imeAction = ImeAction.Done,
                onSubmit = onDone,
                placeholder = { Text(text = stringResource(Res.string.confirm_password)) },
                isError = hasError,
                supportingText = errorSupporting,
            )
        }
    }
}
