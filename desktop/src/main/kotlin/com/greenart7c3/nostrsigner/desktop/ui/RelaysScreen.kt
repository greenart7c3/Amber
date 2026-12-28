package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.active_relays_connections_description
import com.greenart7c3.nostrsigner.commonsui.active_relays_default_description
import com.greenart7c3.nostrsigner.commonsui.add
import com.greenart7c3.nostrsigner.commonsui.d_default_relays
import com.greenart7c3.nostrsigner.commonsui.d_local_relay
import com.greenart7c3.nostrsigner.commonsui.d_one_relay_required
import com.greenart7c3.nostrsigner.commonsui.d_reconnect_relays
import com.greenart7c3.nostrsigner.commonsui.d_reconnecting
import com.greenart7c3.nostrsigner.commonsui.d_relay_connected
import com.greenart7c3.nostrsigner.commonsui.d_relay_disconnected
import com.greenart7c3.nostrsigner.commonsui.d_relay_hint
import com.greenart7c3.nostrsigner.commonsui.d_relay_not_in_use
import com.greenart7c3.nostrsigner.commonsui.d_remove_relay
import com.greenart7c3.nostrsigner.commonsui.d_saved
import com.greenart7c3.nostrsigner.commonsui.d_working
import com.greenart7c3.nostrsigner.commonsui.default_relays
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.insecure_relay_warning
import com.greenart7c3.nostrsigner.commonsui.relays_used_by_connections
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.BunkerRelays
import com.greenart7c3.nostrsigner.desktop.core.DesktopRelayOwner
import com.greenart7c3.nostrsigner.desktop.core.DesktopSettings
import com.greenart7c3.nostrsigner.desktop.core.LocalRelays
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
fun RelaysScreen(
    onOpenOwner: (DesktopRelayOwner) -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by SettingsStore.settings.collectAsState()
    val accounts by AccountsStore.accounts.collectAsState()
    val available by AmberDesktop.engine.subscribedRelays.collectAsState()
    val connected by AmberDesktop.client.connectedRelaysFlow().collectAsState()
    val relayOwners by remember { BunkerRelays.connectionRelayOwnersFlow() }.collectAsState(emptyMap())
    val connectionOnlyRelays = remember(relayOwners, settings.defaultRelays) {
        connectionOnlyRelayUrls(relayOwners.keys, settings)
    }
    var newRelay by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var failedCheck by remember { mutableStateOf<FailedRelayCheck?>(null) }
    val scope = rememberCoroutineScope()

    failedCheck?.let { check ->
        AddRelayAnywayDialog(
            messageKey = check.messageKey,
            onConfirm = {
                failedCheck = null
                addDefaultRelay(check.relay, scope)
                newRelay = ""
            },
            onDismiss = { failedCheck = null },
        )
    }

    Column(modifier.fillMaxSize()) {
        DefaultRelayInputRow(
            value = newRelay,
            onValueChange = { newRelay = it },
            checking = checking,
            onAdd = {
                submitDefaultRelay(newRelay, settings.defaultRelays, scope, { newRelay = "" }, { checking = it }, { failedCheck = it })
            },
        )
        Spacer(Modifier.height(8.dp))
        RelaysList(
            defaultRelays = settings.defaultRelays,
            connectionOnlyRelays = connectionOnlyRelays,
            relayOwners = relayOwners,
            hasMultipleAccounts = accounts.size > 1,
            available = available,
            connected = connected,
            onOpenOwner = onOpenOwner,
            onRemoveDefault = { removeDefaultRelay(it, settings.defaultRelays, scope) },
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.height(8.dp))
        RelaysActionRow(
            onRestoreDefaults = { restoreDefaultRelays(scope) },
            onReconnect = { reconnectRelays(scope) },
        )
        Spacer(Modifier.height(12.dp))
    }
}

private fun connectionOnlyRelayUrls(
    ownedRelays: Set<NormalizedRelayUrl>,
    settings: DesktopSettings,
): List<String> {
    val defaults = settings.normalizedDefaultRelays().toSet()
    return ownedRelays.filterNot { it in defaults }.map { it.url }.sorted()
}

@Composable
private fun DefaultRelayInputRow(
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
                modifier = Modifier.widthIn(max = 420.dp).weight(1f, fill = false).bringIntoViewOnFocusAndResize(),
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
                modifier = Modifier.widthIn(max = 520.dp).padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun RelaysList(
    defaultRelays: List<String>,
    connectionOnlyRelays: List<String>,
    relayOwners: Map<NormalizedRelayUrl, List<DesktopRelayOwner>>,
    hasMultipleAccounts: Boolean,
    available: Set<NormalizedRelayUrl>,
    connected: Set<NormalizedRelayUrl>,
    onOpenOwner: (DesktopRelayOwner) -> Unit,
    onRemoveDefault: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    ScrollbarBox(listState, modifier) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(bottom = 8.dp),
        ) {
            item {
                RelaySectionHeader(
                    stringResource(Res.string.default_relays),
                    stringResource(Res.string.active_relays_default_description),
                )
            }
            items(defaultRelays.size) { index ->
                val relay = defaultRelays[index]
                val normalized = normalizeAsciiRelayUrlOrNull(relay)
                RelayRow(
                    relay = relay,
                    available = available,
                    connected = connected,
                    owners = normalized?.let { relayOwners[it] }.orEmpty(),
                    hasMultipleAccounts = hasMultipleAccounts,
                    onOpenOwner = onOpenOwner,
                ) {
                    IconButton(onClick = { onRemoveDefault(relay) }) {
                        Icon(Icons.Default.Delete, stringResource(Res.string.d_remove_relay))
                    }
                }
                HorizontalDivider()
            }
            if (connectionOnlyRelays.isNotEmpty()) {
                item {
                    RelaySectionHeader(
                        stringResource(Res.string.relays_used_by_connections),
                        stringResource(Res.string.active_relays_connections_description),
                        Modifier.padding(top = 16.dp),
                    )
                }
                items(connectionOnlyRelays.size) { index ->
                    val relay = connectionOnlyRelays[index]
                    val normalized = normalizeAsciiRelayUrlOrNull(relay)
                    RelayRow(
                        relay = relay,
                        available = available,
                        connected = connected,
                        owners = normalized?.let { relayOwners[it] }.orEmpty(),
                        hasMultipleAccounts = hasMultipleAccounts,
                        onOpenOwner = onOpenOwner,
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun RelaysActionRow(
    onRestoreDefaults: () -> Unit,
    onReconnect: () -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AmberOutlinedButton(
            text = stringResource(Res.string.d_default_relays),
            onClick = onRestoreDefaults,
        )
        AmberOutlinedButton(
            text = stringResource(Res.string.d_reconnect_relays),
            onClick = onReconnect,
        )
    }
}

private fun submitDefaultRelay(
    input: String,
    existingRelays: List<String>,
    scope: CoroutineScope,
    onClearInput: () -> Unit,
    onCheckingChange: (Boolean) -> Unit,
    onFailure: (FailedRelayCheck) -> Unit,
) {
    submitNewRelay(
        input = input,
        existingRelays = existingRelays,
        scope = scope,
        onDuplicate = onClearInput,
        onCheckingChange = onCheckingChange,
        onChecked = { relay, failureMessage ->
            if (failureMessage == null) {
                addDefaultRelay(relay, scope)
                onClearInput()
            } else {
                onFailure(FailedRelayCheck(relay, failureMessage))
            }
        },
    )
}

private fun addDefaultRelay(relay: NormalizedRelayUrl, scope: CoroutineScope) {
    SettingsStore.update {
        it.copy(defaultRelays = (it.defaultRelays + relay.url).distinct())
    }
    scope.launch {
        AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters()
    }
}

private fun removeDefaultRelay(
    relay: String,
    currentDefaults: List<String>,
    scope: CoroutineScope,
) {
    if (currentDefaults.size == 1) {
        Toaster.toast(getStringBlocking(Res.string.d_one_relay_required))
        return
    }
    SettingsStore.update {
        it.copy(defaultRelays = it.defaultRelays.filter { url -> url != relay })
    }
    scope.launch {
        AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters()
    }
}

private fun restoreDefaultRelays(scope: CoroutineScope) {
    SettingsStore.update {
        it.copy(defaultRelays = (it.defaultRelays + DesktopSettings().defaultRelays).distinct())
    }
    scope.launch {
        AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters()
        Toaster.toast(getStringBlocking(Res.string.d_saved))
    }
}

private fun reconnectRelays(scope: CoroutineScope) {
    scope.launch {
        AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters(shouldReconnect = true)
        Toaster.toast(getStringBlocking(Res.string.d_reconnecting))
    }
}

@Composable
private fun RelaySectionHeader(title: String, description: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RelayRow(
    relay: String,
    available: Set<NormalizedRelayUrl>,
    connected: Set<NormalizedRelayUrl>,
    owners: List<DesktopRelayOwner>,
    hasMultipleAccounts: Boolean,
    onOpenOwner: (DesktopRelayOwner) -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT
    val normalized = normalizeAsciiRelayUrlOrNull(relay)
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = if (compact) 4.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (compact) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(relay, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (LocalRelays.isLocal(relay)) {
                            Text(
                                stringResource(Res.string.d_local_relay),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        RelayConnectionStatus(normalized, available, connected)
                    }
                }
            } else {
                Text(relay, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (LocalRelays.isLocal(relay)) {
                    Text(
                        stringResource(Res.string.d_local_relay),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                RelayConnectionStatus(normalized, available, connected)
            }
            Spacer(Modifier.width(8.dp))
            trailing()
        }
        if (owners.isNotEmpty()) {
            RelayOwnersChips(owners, hasMultipleAccounts, onOpenOwner)
        }
    }
}

@Composable
private fun RelayOwnersChips(
    owners: List<DesktopRelayOwner>,
    hasMultipleAccounts: Boolean,
    onOpenOwner: (DesktopRelayOwner) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        owners.forEach { owner ->
            val label = if (hasMultipleAccounts) "${owner.appName} (${owner.accountLabel})" else owner.appName
            AssistChip(
                onClick = { onOpenOwner(owner) },
                label = {
                    Text(
                        text = label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun RelayConnectionStatus(
    relay: NormalizedRelayUrl?,
    available: Set<NormalizedRelayUrl>,
    connected: Set<NormalizedRelayUrl>,
) {
    val (color, key) = when {
        relay != null && relay in connected -> Color(0xFF2E7D32) to Res.string.d_relay_connected
        relay != null && relay in available -> MaterialTheme.colorScheme.error to Res.string.d_relay_disconnected
        else -> MaterialTheme.colorScheme.outline to Res.string.d_relay_not_in_use
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(key),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
