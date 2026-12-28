package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.add
import com.greenart7c3.nostrsigner.commonsui.could_not_connect_to_relay
import com.greenart7c3.nostrsigner.commonsui.d_invalid_relay
import com.greenart7c3.nostrsigner.commonsui.d_local_relay
import com.greenart7c3.nostrsigner.commonsui.d_relay_hint
import com.greenart7c3.nostrsigner.commonsui.d_remove_relay
import com.greenart7c3.nostrsigner.commonsui.d_working
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.insecure_relay_warning
import com.greenart7c3.nostrsigner.commonsui.no
import com.greenart7c3.nostrsigner.commonsui.no_relays_added
import com.greenart7c3.nostrsigner.commonsui.relay
import com.greenart7c3.nostrsigner.commonsui.relay_filter_failed
import com.greenart7c3.nostrsigner.commonsui.yes
import com.greenart7c3.nostrsigner.desktop.core.LocalRelays
import com.greenart7c3.nostrsigner.desktop.core.RelayChecker
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal data class FailedRelayCheck(
    val relay: NormalizedRelayUrl,
    val messageKey: StringResource,
)

@Composable
fun RelayListEditor(
    relays: List<String>,
    onChange: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
    editable: Boolean = true,
) {
    var newRelay by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var failedCheck by remember { mutableStateOf<FailedRelayCheck?>(null) }
    val scope = rememberCoroutineScope()

    fun addRelay(relay: NormalizedRelayUrl) {
        onChange((relays + relay.url).distinct())
        newRelay = ""
    }

    failedCheck?.let { check ->
        AddRelayAnywayDialog(
            messageKey = check.messageKey,
            onConfirm = {
                failedCheck = null
                addRelay(check.relay)
            },
            onDismiss = { failedCheck = null },
        )
    }

    Column(modifier) {
        if (editable) {
            RelayInputRow(
                value = newRelay,
                onValueChange = { newRelay = it },
                checking = checking,
                onAdd = {
                    submitNewRelay(
                        input = newRelay,
                        existingRelays = relays,
                        scope = scope,
                        onDuplicate = { newRelay = "" },
                        onCheckingChange = { checking = it },
                        onChecked = { relay, failureMessage ->
                            if (failureMessage == null) {
                                addRelay(relay)
                            } else {
                                failedCheck = FailedRelayCheck(relay, failureMessage)
                            }
                        },
                    )
                },
            )
            Spacer(Modifier.height(8.dp))
        }

        if (relays.isEmpty()) {
            Text(
                stringResource(Res.string.no_relays_added),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        relays.forEach { relay ->
            RelayListRow(
                relay = relay,
                editable = editable,
                onRemove = { onChange(relays.filter { it != relay }) },
            )
        }
    }
}

@Composable
internal fun AddRelayAnywayDialog(
    messageKey: StringResource,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(),
        title = { Text(stringResource(Res.string.relay)) },
        text = { Text(stringResource(messageKey)) },
        confirmButton = {
            AmberTextButton(
                text = stringResource(Res.string.yes),
                onClick = onConfirm,
            )
        },
        dismissButton = {
            AmberTextButton(
                text = stringResource(Res.string.no),
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun RelayInputRow(
    value: String,
    onValueChange: (String) -> Unit,
    checking: Boolean,
    onAdd: () -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(stringResource(Res.string.d_relay_hint)) },
                singleLine = true,
                enabled = !checking,
                trailingIcon = { AmberPasteIconButton(onPaste = onValueChange, enabled = !checking) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (!checking) onAdd() }),
                colors = amberOutlinedTextFieldColors(),
                modifier = Modifier.weight(1f).bringIntoViewOnFocusAndResize(),
            )
            AmberOutlinedButton(
                text = if (checking) stringResource(Res.string.d_working) else stringResource(Res.string.add),
                enabled = !checking,
                onClick = onAdd,
            )
        }
        if (LocalRelays.isInsecure(value)) {
            Text(
                stringResource(Res.string.insecure_relay_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun RelayListRow(
    relay: String,
    editable: Boolean,
    onRemove: () -> Unit,
) {
    Column {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                relay,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = if (editable) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (LocalRelays.isLocal(relay)) {
                Text(
                    stringResource(Res.string.d_local_relay),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
            }
            if (editable) {
                IconButton(onClick = onRemove) {
                    Icon(Icons.Default.Delete, stringResource(Res.string.d_remove_relay))
                }
            }
        }
        HorizontalDivider()
    }
}

internal fun submitNewRelay(
    input: String,
    existingRelays: List<String>,
    scope: CoroutineScope,
    onDuplicate: () -> Unit,
    onCheckingChange: (Boolean) -> Unit,
    onChecked: (NormalizedRelayUrl, StringResource?) -> Unit,
) {
    val normalized = RelayChecker.normalizeUserInput(input)
    if (normalized == null) {
        Toaster.toast(getStringBlocking(Res.string.d_invalid_relay))
        return
    }
    if (existingRelays.contains(normalized.url)) {
        onDuplicate()
        return
    }
    onCheckingChange(true)
    scope.launch {
        try {
            val failureMessage = when (RelayChecker.check(normalized)) {
                RelayChecker.Outcome.OK -> null
                RelayChecker.Outcome.CANNOT_CONNECT -> Res.string.could_not_connect_to_relay
                RelayChecker.Outcome.FILTER_FAILED -> Res.string.relay_filter_failed
            }
            onChecked(normalized, failureMessage)
        } finally {
            onCheckingChange(false)
        }
    }
}
