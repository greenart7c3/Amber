package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.event_kind
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.commonsui.relay_not_in_auth_whitelist
import com.greenart7c3.nostrsigner.commonsui.show_details
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.greenart7c3.nostrsigner.service.isBlockedByAuthWhitelist
import com.greenart7c3.nostrsigner.ui.LocalSettingsStore
import com.greenart7c3.nostrsigner.ui.theme.isAmberDarkTheme
import com.vitorpamplona.quartz.nip01Core.core.Event
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchRequestCard(
    type: SignerType,
    label: String,
    preview: String,
    event: Event?,
    encryptedData: EncryptedDataKind?,
    signingAs: Account?,
    approved: Boolean,
    onApproveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val settingsStore = LocalSettingsStore.current
    var showDetails by remember { mutableStateOf(false) }
    val typeName = type.toString()
    val hasDetails = (type == SignerType.SIGN_EVENT && event != null) ||
        ((typeName.contains("ENCRYPT") || typeName.contains("DECRYPT")) && encryptedData != null)
    val blockedByAuthWhitelist = isBlockedByAuthWhitelist(event, settingsStore.settings.authWhitelist)
    val displayText = preview.ifBlank { label }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = displayText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (blockedByAuthWhitelist) {
                Text(
                    text = stringResource(Res.string.relay_not_in_auth_whitelist),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (signingAs != null || hasDetails) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    signingAs?.let { BatchAccountChip(it) }
                    if (hasDetails) {
                        ShowDetailsPill(onClick = { showDetails = true })
                    }
                }
            }
        }

        CompactItemApprovalToggle(
            blockedByAuthWhitelist = blockedByAuthWhitelist,
            approved = approved,
            onApproveChange = onApproveChange,
        )
    }

    if (showDetails) {
        BatchRequestDetails(type = type, event = event, encryptedData = encryptedData, onDismiss = { showDetails = false })
    }
}

@Composable
private fun ShowDetailsPill(onClick: () -> Unit) {
    val dark = isAmberDarkTheme()
    Text(
        text = stringResource(Res.string.show_details),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        color = if (dark) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (dark) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 3.dp),
    )
}

internal fun usesAltAsEventKindLabel(
    kind: Int,
    tags: Array<Array<String>>,
): Boolean {
    val kindName = Permission("sign_event", kind).localizedBlocking()
    if (kindName != getStringBlocking(Res.string.event_kind, kind.toString())) return false
    return !tags.firstOrNull { it.size > 1 && it[0] == "alt" }?.getOrNull(1).isNullOrBlank()
}

fun eventKindLabel(
    kind: Int,
    tags: Array<Array<String>>,
): String {
    val kindName = Permission("sign_event", kind).localizedBlocking()
    if (kindName != getStringBlocking(Res.string.event_kind, kind.toString())) return kindName
    return tags.firstOrNull { it.size > 1 && it[0] == "alt" }?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: kindName
}

@Composable
private fun BatchRequestDetails(
    type: SignerType,
    event: Event?,
    encryptedData: EncryptedDataKind?,
    onDismiss: () -> Unit,
) {
    if (type == SignerType.SIGN_EVENT) {
        EventDetailModal(
            event = event!!,
            onDismiss = onDismiss,
        )
    } else {
        EncryptDecryptDetailModal(
            type = type,
            encryptedData = encryptedData,
            onDismiss = onDismiss,
        )
    }
}
