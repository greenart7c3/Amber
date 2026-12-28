package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.nip44v3SignerTypes
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.account
import com.greenart7c3.nostrsigner.commonsui.connect_permissions_count
import com.greenart7c3.nostrsigner.commonsui.connect_permissions_forever_note
import com.greenart7c3.nostrsigner.commonsui.d_approve
import com.greenart7c3.nostrsigner.commonsui.d_no_requests_sub
import com.greenart7c3.nostrsigner.commonsui.d_no_requests_title
import com.greenart7c3.nostrsigner.commonsui.d_relays_label
import com.greenart7c3.nostrsigner.commonsui.d_request_approved
import com.greenart7c3.nostrsigner.commonsui.d_request_rejected
import com.greenart7c3.nostrsigner.commonsui.d_shortcut_hint
import com.greenart7c3.nostrsigner.commonsui.d_shortcut_hint_connect
import com.greenart7c3.nostrsigner.commonsui.d_shortcut_hint_scope
import com.greenart7c3.nostrsigner.commonsui.d_socket_name_unverified
import com.greenart7c3.nostrsigner.commonsui.d_via_local_socket
import com.greenart7c3.nostrsigner.commonsui.d_working
import com.greenart7c3.nostrsigner.commonsui.encryption_scope
import com.greenart7c3.nostrsigner.commonsui.for_all_kinds
import com.greenart7c3.nostrsigner.commonsui.for_all_methods
import com.greenart7c3.nostrsigner.commonsui.for_all_relays
import com.greenart7c3.nostrsigner.commonsui.for_this_kind_only
import com.greenart7c3.nostrsigner.commonsui.for_this_method_only
import com.greenart7c3.nostrsigner.commonsui.for_this_relay_only
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.insecure_relay_warning
import com.greenart7c3.nostrsigner.commonsui.localizedBasicGrantLabel
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.commonsui.nip44_v3_context
import com.greenart7c3.nostrsigner.commonsui.nip44_v3_kind
import com.greenart7c3.nostrsigner.commonsui.nip44_v3_no_scope
import com.greenart7c3.nostrsigner.commonsui.nip44_v3_scope
import com.greenart7c3.nostrsigner.commonsui.permissions
import com.greenart7c3.nostrsigner.commonsui.reject
import com.greenart7c3.nostrsigner.commonsui.relay_auth_scope
import com.greenart7c3.nostrsigner.commonsui.replace_app_message
import com.greenart7c3.nostrsigner.commonsui.see_details
import com.greenart7c3.nostrsigner.commonsui.select_deselect_all
import com.greenart7c3.nostrsigner.commonsui.switch_account
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.EncryptionScope
import com.greenart7c3.nostrsigner.desktop.core.LocalRelays
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.connectionToReplace
import com.greenart7c3.nostrsigner.desktop.core.describe
import com.greenart7c3.nostrsigner.desktop.core.toShortenHex
import org.jetbrains.compose.resources.stringResource

@Composable
fun IncomingRequestsScreen(modifier: Modifier = Modifier) {
    val pending by AmberDesktop.engine.pending.collectAsState()

    if (pending.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(Res.string.d_no_requests_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(Res.string.d_no_requests_sub),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        return
    }

    LaunchedEffect(pending) {
        UiState.pruneRequestState(pending)
    }

    val single = singleRequest(pending)
    if (single != null) {
        val scrollState = rememberScrollState()
        ScrollbarBox(scrollState, Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().verticalScroll(scrollState).padding(vertical = 12.dp)) {
                key(single.queueKey) {
                    RequestCard(single)
                }
            }
        }
    } else {
        DesktopBatchWorkspace(batchApps(pending), modifier)
    }
}

private fun PendingBunkerRequest.displayName() = appName.ifBlank { localKey.toShortenHex() }

@Composable
private fun ScopeChips(
    req: PendingBunkerRequest,
    scope: EncryptionScope,
    onSelect: (EncryptionScope) -> Unit,
) {
    val options = if (req.isRelayAuth) {
        listOf(EncryptionScope.SPECIFIC to Res.string.for_this_relay_only, EncryptionScope.ALL to Res.string.for_all_relays)
    } else if (req.type in nip44v3SignerTypes) {
        listOf(EncryptionScope.SPECIFIC to Res.string.for_this_kind_only, EncryptionScope.ALL to Res.string.for_all_kinds)
    } else {
        listOf(EncryptionScope.SPECIFIC to Res.string.for_this_method_only, EncryptionScope.ALL to Res.string.for_all_methods)
    }
    Column {
        Text(
            stringResource(if (req.isRelayAuth) Res.string.relay_auth_scope else Res.string.encryption_scope),
            style = MaterialTheme.typography.labelMedium,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, key) ->
                FilterChip(
                    selected = scope == value,
                    onClick = { onSelect(value) },
                    label = { Text(stringResource(key)) },
                )
            }
        }
    }
}

@Composable
private fun RequestCard(req: PendingBunkerRequest) {
    val rememberChoices by RequestChoices.rememberChoices.collectAsState()
    val rememberType = rememberChoices[req.queueKey] ?: RememberType.NEVER
    var working by remember { mutableStateOf(false) }
    val connectChoices by RequestChoices.connectChoices.collectAsState()
    val connectChoice = connectChoices[req.queueKey] ?: RequestChoices.connectChoiceFor(req)

    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(if (compact) 12.dp else 16.dp)) {
            RequestCardHeader(
                req = req,
                signingAccountNpub = if (req.type == SignerType.CONNECT) connectChoice.accountNpub else req.account.npub,
                onSelectAccount = { RequestChoices.setConnectChoice(req.queueKey, connectChoice.copy(accountNpub = it)) },
            )
            RequestPreviewSection(req)
            if (req.type == SignerType.CONNECT) {
                ConnectRequestSection(
                    req = req,
                    connectChoice = connectChoice,
                    onChoiceChange = { RequestChoices.setConnectChoice(req.queueKey, it) },
                )
            }
            Spacer(Modifier.height(12.dp))
            RequestGrantOptions(req = req, rememberType = rememberType)
            RequestActionBar(
                req = req,
                working = working,
                onApprove = {
                    working = true
                    RequestChoices.approve(req)
                    Toaster.toast(getStringBlocking(Res.string.d_request_approved))
                },
                onReject = {
                    working = true
                    RequestChoices.reject(req)
                    Toaster.toast(getStringBlocking(Res.string.d_request_rejected))
                },
            )
        }
    }
}

@Composable
private fun RequestCardHeader(
    req: PendingBunkerRequest,
    signingAccountNpub: String,
    onSelectAccount: (String) -> Unit,
) {
    Column {
        Text(
            req.displayName(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        if (req.appUrl.isNotBlank()) {
            Text(req.appUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (req.isLocalSocket) {
            Text(stringResource(Res.string.d_via_local_socket), style = MaterialTheme.typography.bodySmall)
            if (req.type == SignerType.CONNECT) {
                Text(
                    stringResource(Res.string.d_socket_name_unverified),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(req.type.describe(req.kind, req.encryptedContent), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(4.dp))
        SigningAccountRow(
            npub = signingAccountNpub,
            canSwitch = req.canSwitchAccount,
            onSelect = onSelectAccount,
        )
    }
}

@Composable
private fun RequestPreviewSection(req: PendingBunkerRequest) {
    val details = remember(req) { RequestDetails.of(req) }
    if (details == null && req.preview.isBlank()) return
    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT

    Column {
        if (details != null) {
            val summary = details.summary()
            if (summary.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AmberTextButton(
                text = if (compact) stringResource(Res.string.see_details) else "${stringResource(Res.string.see_details)} (D)",
                onClick = { UiState.detailsRequestId.value = req.queueKey },
            )
            val detailsId by UiState.detailsRequestId.collectAsState()
            if (detailsId == req.queueKey) {
                RequestDetailsDialog(req, details, onDismiss = { UiState.detailsRequestId.value = null })
            }
        } else {
            val previewScroll = rememberScrollState()
            Spacer(Modifier.height(8.dp))
            Card(Modifier.fillMaxWidth()) {
                Text(
                    req.preview,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .heightIn(max = 200.dp)
                        .touchDragScroll(previewScroll)
                        .verticalScroll(previewScroll)
                        .padding(8.dp),
                )
            }
        }
    }
}

@Composable
private fun ConnectRequestSection(
    req: PendingBunkerRequest,
    connectChoice: ConnectChoice,
    onChoiceChange: (ConnectChoice) -> Unit,
) {
    val replaced = remember(req, connectChoice.accountNpub) {
        connectionToReplace(req, connectChoice.accountNpub)
    }
    Column {
        if (replaced != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(
                    Res.string.replace_app_message,
                    replaced.app.name.ifBlank { replaced.app.key.toShortenHex() },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (!req.isLocalSocket && req.relays.isNotEmpty()) {
            ConnectRelaysNotice(req.relays.map { it.url })
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(Res.string.permissions), style = MaterialTheme.typography.titleSmall)
        SignPolicySelector(connectChoice.signPolicy, onSelect = {
            onChoiceChange(connectChoice.copy(signPolicy = it))
        })
        if (connectChoice.signPolicy == 1 && connectChoice.granted.isNotEmpty()) {
            ConnectPermissionChecklist(connectChoice, onChoiceChange)
        }
        Spacer(Modifier.height(8.dp))
        DeleteAfterSelector(
            selected = connectChoice.deleteAfter,
            existingDeleteAfter = req.existingDeleteAfter,
            onSelect = { onChoiceChange(connectChoice.copy(deleteAfter = it)) },
        )
    }
}

@Composable
private fun ConnectRelaysNotice(relayUrls: List<String>) {
    Column {
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(Res.string.d_relays_label, relayUrls.joinToString()),
            style = MaterialTheme.typography.bodySmall,
        )
        if (relayUrls.any { LocalRelays.isInsecure(it) }) {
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
private fun ConnectPermissionChecklist(
    connectChoice: ConnectChoice,
    onChoiceChange: (ConnectChoice) -> Unit,
) {
    val selectedCount = connectChoice.granted.count { it.checked }
    val allCheckedState = when {
        connectChoice.granted.isNotEmpty() && selectedCount == connectChoice.granted.size -> ToggleableState.On
        selectedCount == 0 -> ToggleableState.Off
        else -> ToggleableState.Indeterminate
    }
    val toggleAll = {
        val next = allCheckedState != ToggleableState.On
        onChoiceChange(connectChoice.copy(granted = connectChoice.granted.map { it.copy(checked = next) }))
    }

    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT
    Column(Modifier.padding(start = if (compact) 8.dp else 24.dp, top = 4.dp)) {
        Text(
            stringResource(Res.string.connect_permissions_count, selectedCount, connectChoice.granted.size),
            style = MaterialTheme.typography.labelMedium,
        )
        Text(
            stringResource(Res.string.connect_permissions_forever_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 2.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { toggleAll() },
        ) {
            TriStateCheckbox(state = allCheckedState, onClick = toggleAll, colors = amberCheckboxColors())
            Text(stringResource(Res.string.select_deselect_all), style = MaterialTheme.typography.bodyMedium)
        }
        connectChoice.granted.forEachIndexed { index, perm ->
            ConnectPermissionRow(
                permission = perm,
                onToggle = { checked ->
                    val granted = connectChoice.granted.toMutableList()
                    granted[index] = perm.copy(checked = checked)
                    onChoiceChange(connectChoice.copy(granted = granted))
                },
            )
        }
    }
}

@Composable
private fun ConnectPermissionRow(
    permission: Permission,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onToggle(!permission.checked) },
    ) {
        Checkbox(
            checked = permission.checked,
            onCheckedChange = onToggle,
            colors = amberCheckboxColors(),
        )
        Text(
            Permission(permission.type, permission.kind).localizedBasicGrantLabel(shouldTranslateConnect = true),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun RequestGrantOptions(
    req: PendingBunkerRequest,
    rememberType: RememberType,
) {
    Column {
        if (req.type in nip44v3SignerTypes) {
            Nip44v3ContextNotice(req)
        }
        if (req.hasScopeChoice) {
            val scopeChoices by RequestChoices.scopeChoices.collectAsState()
            ScopeChips(req, scopeChoices[req.queueKey] ?: req.defaultScope) { RequestChoices.setScopeChoice(req.queueKey, it) }
            Spacer(Modifier.height(4.dp))
        }
        if (req.type != SignerType.CONNECT) {
            RememberTypeSelector(rememberType, onValueChange = { RequestChoices.setRememberChoice(req.queueKey, it) })
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun Nip44v3ContextNotice(req: PendingBunkerRequest) {
    Column {
        Spacer(Modifier.height(4.dp))
        Text(stringResource(Res.string.nip44_v3_context), style = MaterialTheme.typography.labelMedium)
        val kindLabel = req.kind?.let { "$it (${Permission("sign_event", it).localizedBlocking()})" } ?: "-"
        Text(stringResource(Res.string.nip44_v3_kind, kindLabel), style = MaterialTheme.typography.bodySmall)
        Text(
            stringResource(Res.string.nip44_v3_scope, req.nip44v3Scope.ifEmpty { stringResource(Res.string.nip44_v3_no_scope) }),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun RequestActionBar(
    req: PendingBunkerRequest,
    working: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit,
) {
    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT
    Row(
        modifier = if (compact) Modifier.fillMaxWidth() else Modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AmberButton(
            text = if (working) stringResource(Res.string.d_working) else stringResource(Res.string.d_approve),
            enabled = !working,
            onClick = onApprove,
            modifier = if (compact) Modifier.weight(1f) else Modifier,
        )
        AmberOutlinedButton(
            text = stringResource(Res.string.reject),
            onClick = onReject,
            modifier = if (compact) Modifier.weight(1f) else Modifier,
        )
        if (!compact) {
            Spacer(Modifier.weight(1f))
            ShortcutHint(req)
        }
    }
}

@Composable
private fun ShortcutHint(
    req: PendingBunkerRequest,
) {
    Text(
        stringResource(
            when {
                req.type == SignerType.CONNECT -> Res.string.d_shortcut_hint_connect
                req.hasScopeChoice -> Res.string.d_shortcut_hint_scope
                else -> Res.string.d_shortcut_hint
            },
            shortcutLabel("↵"),
            shortcutLabel("↵", shift = true),
        ),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SigningAccountRow(
    npub: String,
    canSwitch: Boolean,
    onSelect: (String) -> Unit,
) {
    val accounts by AccountsStore.accounts.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    val switchable = canSwitch && accounts.size > 1
    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT

    fun label(npub: String): String {
        val name = accounts.firstOrNull { it.npub == npub }?.name.orEmpty()
        return if (name.isBlank()) npub.toShortenHex() else "$name · ${npub.toShortenHex()}"
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${stringResource(Res.string.account)}:",
            style = MaterialTheme.typography.bodyMedium,
        )
        AccountAvatar(npub, size = 24.dp)
        Text(
            label(npub),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (switchable) {
            Box {
                AmberTextButton(
                    text = if (compact) stringResource(Res.string.switch_account) else "${stringResource(Res.string.switch_account)} (A)",
                    onClick = { expanded = true },
                )
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    accounts.forEach { account ->
                        DropdownMenuItem(
                            leadingIcon = { AccountAvatar(account.npub, size = 24.dp) },
                            text = {
                                Text(
                                    label(account.npub),
                                    fontWeight = if (account.npub == npub) FontWeight.Bold else FontWeight.Normal,
                                )
                            },
                            onClick = {
                                onSelect(account.npub)
                                expanded = false
                            },
                        )
                    }
                }
            }
        }
    }
}
