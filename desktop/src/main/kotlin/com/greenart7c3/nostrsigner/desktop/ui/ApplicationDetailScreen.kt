package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.greenart7c3.nostrsigner.common.RELAY_AUTH_KIND
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_FULLY_TRUST
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.isAllRelaysGrant
import com.greenart7c3.nostrsigner.common.localPubKeyFromPrivKey
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.action
import com.greenart7c3.nostrsigner.commonsui.allow
import com.greenart7c3.nostrsigner.commonsui.ask
import com.greenart7c3.nostrsigner.commonsui.automatically_sign_this_for
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.connected_app_relays_edit_warning
import com.greenart7c3.nostrsigner.commonsui.copy
import com.greenart7c3.nostrsigner.commonsui.d_accepted
import com.greenart7c3.nostrsigner.commonsui.d_activity
import com.greenart7c3.nostrsigner.commonsui.d_application_removed
import com.greenart7c3.nostrsigner.commonsui.d_application_updated
import com.greenart7c3.nostrsigner.commonsui.d_back
import com.greenart7c3.nostrsigner.commonsui.d_connection_string
import com.greenart7c3.nostrsigner.commonsui.d_connection_string_copied
import com.greenart7c3.nostrsigner.commonsui.d_delete_permission
import com.greenart7c3.nostrsigner.commonsui.d_disconnect_delete
import com.greenart7c3.nostrsigner.commonsui.d_key_label
import com.greenart7c3.nostrsigner.commonsui.d_local_socket
import com.greenart7c3.nostrsigner.commonsui.d_no_activity
import com.greenart7c3.nostrsigner.commonsui.d_rejected
import com.greenart7c3.nostrsigner.commonsui.d_relays_label
import com.greenart7c3.nostrsigner.commonsui.d_reset_bunker_message
import com.greenart7c3.nostrsigner.commonsui.d_saved
import com.greenart7c3.nostrsigner.commonsui.deny
import com.greenart7c3.nostrsigner.commonsui.edit_permissions_description
import com.greenart7c3.nostrsigner.commonsui.for_all_kinds
import com.greenart7c3.nostrsigner.commonsui.for_all_relays
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.commonsui.name
import com.greenart7c3.nostrsigner.commonsui.no_relays_added
import com.greenart7c3.nostrsigner.commonsui.notify_on_auto_sign
import com.greenart7c3.nostrsigner.commonsui.notify_on_auto_sign_description
import com.greenart7c3.nostrsigner.commonsui.permissions
import com.greenart7c3.nostrsigner.commonsui.relays
import com.greenart7c3.nostrsigner.commonsui.remove
import com.greenart7c3.nostrsigner.commonsui.remove_all_message
import com.greenart7c3.nostrsigner.commonsui.remove_all_permissions
import com.greenart7c3.nostrsigner.commonsui.reset_bunker
import com.greenart7c3.nostrsigner.commonsui.save
import com.greenart7c3.nostrsigner.commonsui.sign
import com.greenart7c3.nostrsigner.commonsui.sign_policy_fully
import com.greenart7c3.nostrsigner.commonsui.sign_policy_fully_explainer
import com.greenart7c3.nostrsigner.commonsui.update
import com.greenart7c3.nostrsigner.desktop.core.AccountStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppPermissionRecord
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.DateTimes
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.HistoryRecord
import com.greenart7c3.nostrsigner.desktop.core.PendingErrors
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.dropPending
import com.greenart7c3.nostrsigner.desktop.core.isLocalSocket
import com.greenart7c3.nostrsigner.desktop.core.toShortenHex
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
fun ApplicationDetailScreen(
    account: DesktopAccount,
    appKey: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val store = AmberDesktop.store(account.npub)
    val apps by store.apps.collectAsState()
    val history by store.history.collectAsState()
    val scope = rememberCoroutineScope()
    val app = apps.firstOrNull { it.app.key == appKey }
    var tab by remember { mutableIntStateOf(0) }
    var showRemoveAll by remember { mutableStateOf(false) }

    if (app == null) {
        onBack()
        return
    }

    var editedRelays by remember(app.app.key, app.app.relays) { mutableStateOf(app.app.relays) }
    val appHistory = remember(history, appKey) {
        history.filter { it.appKey == appKey }.sortedByDescending { it.time }
    }

    if (showRemoveAll) {
        RemoveAllPermissionsDialog(
            onConfirm = {
                showRemoveAll = false
                store.upsert(app.withoutAllPermissions())
            },
            onDismiss = { showRemoveAll = false },
        )
    }

    Column(modifier.fillMaxSize()) {
        ApplicationDetailHeader(app.app, onBack = onBack)
        ApplicationDetailList(
            model = ApplicationDetailListModel(
                account = account,
                app = app,
                editedRelays = editedRelays,
                appHistory = appHistory,
                store = store,
                scope = scope,
                tab = tab,
            ),
            onRelaysChange = { editedRelays = it },
            onSelectTab = { tab = it },
            onRequestRemoveAll = { showRemoveAll = true },
            onDisconnect = {
                deleteApplication(account, store, appKey)
                onBack()
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}

private data class ApplicationDetailListModel(
    val account: DesktopAccount,
    val app: AppWithPermissions,
    val editedRelays: List<String>,
    val appHistory: List<HistoryRecord>,
    val store: AccountStore,
    val scope: CoroutineScope,
    val tab: Int,
)

@Composable
private fun ApplicationDetailList(
    model: ApplicationDetailListModel,
    onRelaysChange: (List<String>) -> Unit,
    onSelectTab: (Int) -> Unit,
    onRequestRemoveAll: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    ScrollbarBox(listState, modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
        ) {
            applicationOverviewItems(
                account = model.account,
                app = model.app,
                store = model.store,
                scope = model.scope,
                tab = model.tab,
                onSelectTab = onSelectTab,
            )
            when (model.tab) {
                0 -> applicationPermissionsItems(model.app, model.store, onRequestRemoveAll = onRequestRemoveAll)
                1 -> applicationRelaysItems(model.app, model.editedRelays, onRelaysChange, model.store, model.scope)
                else -> applicationActivityItems(model.appHistory)
            }
            item(key = "disconnect-app") {
                Spacer(Modifier.height(8.dp))
                AmberOutlinedButton(
                    text = stringResource(Res.string.d_disconnect_delete),
                    onClick = onDisconnect,
                )
            }
        }
    }
}

private fun LazyListScope.applicationOverviewItems(
    account: DesktopAccount,
    app: AppWithPermissions,
    store: AccountStore,
    scope: CoroutineScope,
    tab: Int,
    onSelectTab: (Int) -> Unit,
) {
    item(key = "app-metadata") {
        ApplicationMetadataSummary(app.app)
    }
    item(key = "app-name") {
        ApplicationNameRow(
            app = app,
            onSave = { newName ->
                store.upsert(app.copy(app = app.app.copy(name = newName)))
                Toaster.toast(getStringBlocking(Res.string.d_application_updated))
            },
        )
    }
    item(key = "app-auto-sign-notify") {
        SettingSwitch(
            title = stringResource(Res.string.notify_on_auto_sign),
            description = stringResource(Res.string.notify_on_auto_sign_description),
            checked = app.app.notifyOnAutoSign,
            onCheckedChange = { enabled ->
                store.upsert(app.copy(app = app.app.copy(notifyOnAutoSign = enabled)))
            },
            modifier = Modifier.widthIn(max = 640.dp),
        )
    }
    if (!app.app.isLocalSocket) {
        item(key = "app-bunker-connection") {
            BunkerConnectionSection(
                account = account,
                app = app,
                onReset = { resetBunkerConnection(store, app, scope) },
            )
        }
    }
    item(key = "app-detail-tabs") {
        ApplicationDetailTabs(isSocket = app.app.isLocalSocket, tab = tab, onSelect = onSelectTab)
    }
}

@Composable
private fun ApplicationDetailHeader(
    app: AppRecord,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.d_back))
        }
        Text(
            app.displayName(),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ApplicationMetadataSummary(app: AppRecord) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        if (app.url.isNotBlank()) {
            Text(
                app.url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            buildString {
                append(stringResource(Res.string.d_key_label, app.key.toShortenHex()))
                if (app.isLocalSocket) append(" · ${stringResource(Res.string.d_local_socket)}")
                if (app.relays.isNotEmpty()) append(" · ${stringResource(Res.string.d_relays_label, app.relays.joinToString())}")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ApplicationNameRow(
    app: AppWithPermissions,
    onSave: (String) -> Unit,
) {
    var name by remember(app.app.key) { mutableStateOf(app.app.name) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text(stringResource(Res.string.name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSave(name) }),
            colors = amberOutlinedTextFieldColors(),
            modifier = Modifier.widthIn(max = 420.dp).weight(1f).bringIntoViewOnFocusAndResize(),
        )
        AmberOutlinedButton(
            text = stringResource(Res.string.save),
            onClick = { onSave(name) },
        )
    }
}

@Composable
private fun ApplicationDetailTabs(
    isSocket: Boolean,
    tab: Int,
    onSelect: (Int) -> Unit,
) {
    AmberTabRow(
        selectedTabIndex = if (isSocket && tab == 2) 1 else tab,
        titles = if (isSocket) {
            listOf(stringResource(Res.string.permissions), stringResource(Res.string.d_activity))
        } else {
            listOf(stringResource(Res.string.permissions), stringResource(Res.string.relays), stringResource(Res.string.d_activity))
        },
        onSelect = { onSelect(if (isSocket && it == 1) 2 else it) },
    )
}

@Composable
private fun BunkerConnectionSection(
    account: DesktopAccount,
    app: AppWithPermissions,
    onReset: () -> Unit,
) {
    val bunkerUri = remember(account.hexKey, app.app.localKey, app.app.relays, app.app.useSecret, app.app.secret) {
        bunkerUriFor(account, app.app)
    }
    val copyText = rememberCopyText()
    var showResetBunker by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.d_connection_string), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(4.dp))
        DesktopSelectionContainer {
            Text(
                bunkerUri,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(8.dp))
                    .padding(8.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AmberTextButton(
                text = stringResource(Res.string.copy).trim(),
                onClick = {
                    copyText(bunkerUri)
                    Toaster.toast(getStringBlocking(Res.string.d_connection_string_copied))
                },
            )
            AmberOutlinedButton(
                text = stringResource(Res.string.reset_bunker),
                onClick = { showResetBunker = true },
            )
        }
    }
    if (showResetBunker) {
        ResetBunkerDialog(
            onConfirm = {
                showResetBunker = false
                onReset()
            },
            onDismiss = { showResetBunker = false },
        )
    }
}

private fun bunkerUriFor(account: DesktopAccount, app: AppRecord): String {
    val connectionPubKey = if (app.localKey.isNotEmpty()) localPubKeyFromPrivKey(app.localKey) else account.hexKey
    val relayParams = app.relays.joinToString(separator = "&") { "relay=$it" }
    val localSecret = if (app.useSecret) "&secret=${app.secret}" else ""
    return "bunker://$connectionPubKey?$relayParams$localSecret"
}

@Composable
private fun ResetBunkerDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(),
        title = { Text(stringResource(Res.string.reset_bunker)) },
        text = { Text(stringResource(Res.string.d_reset_bunker_message)) },
        confirmButton = {
            AmberTextButton(text = stringResource(Res.string.reset_bunker), onClick = onConfirm)
        },
        dismissButton = {
            AmberTextButton(text = stringResource(Res.string.cancel), onClick = onDismiss)
        },
    )
}

private fun resetBunkerConnection(
    store: AccountStore,
    app: AppWithPermissions,
    scope: CoroutineScope,
) {
    val oldKey = app.app.key
    val newSecret = UUID.randomUUID().toString()
    store.upsert(
        AppWithPermissions(
            app = app.app.copy(
                key = newSecret,
                isConnected = false,
                secret = newSecret,
                useSecret = true,
                localKey = generateBunkerPrivKey(),
            ),
            permissions = app.permissions,
        ),
    )
    store.delete(oldKey)
    scope.launch {
        AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters()
    }
    Toaster.toast(getStringBlocking(Res.string.d_saved))
}

private fun deleteApplication(
    account: DesktopAccount,
    store: AccountStore,
    appKey: String,
) {
    AmberDesktop.applicationIOScope.launch {
        store.delete(appKey)
        AmberDesktop.engine.dropPending(PendingErrors.APPLICATION_REMOVED) { it.account.npub == account.npub && it.localKey == appKey }
        AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters()
        Toaster.toast(getStringBlocking(Res.string.d_application_removed))
    }
}

private fun LazyListScope.applicationPermissionsItems(
    app: AppWithPermissions,
    store: AccountStore,
    onRequestRemoveAll: () -> Unit,
) {
    item(key = "perm-description") {
        Text(
            stringResource(Res.string.edit_permissions_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    item(key = "perm-full-trust") {
        FullTrustToggleCard(
            fullyTrusted = app.app.signPolicy == SIGN_POLICY_FULLY_TRUST,
            onToggle = { enabled ->
                store.upsert(app.withFullTrust(enabled))
                Toaster.toast(getStringBlocking(Res.string.d_application_updated))
            },
        )
    }
    items(
        count = app.permissions.size,
        key = { index ->
            val perm = app.permissions[index]
            "perm-$index-${perm.type}-${perm.kind}-${perm.relay}"
        },
    ) { index ->
        PermissionCard(
            permission = app.permissions[index],
            onChange = { updated -> store.upsert(app.withUpdatedPermission(index, updated)) },
            onDelete = { store.upsert(app.withoutPermissionAt(index)) },
        )
    }
    if (app.permissions.isNotEmpty() || app.app.signPolicy == SIGN_POLICY_FULLY_TRUST) {
        item(key = "perm-remove-all") {
            AmberButton(
                modifier = Modifier.padding(top = 8.dp),
                text = stringResource(Res.string.remove_all_permissions),
                onClick = onRequestRemoveAll,
            )
        }
    }
}

private fun AppWithPermissions.withUpdatedPermission(index: Int, updated: AppPermissionRecord): AppWithPermissions = copy(
    permissions = permissions.toMutableList().apply { this[index] = updated },
)

private fun AppWithPermissions.withoutPermissionAt(index: Int): AppWithPermissions = copy(
    permissions = permissions.toMutableList().apply { removeAt(index) },
)

@Composable
private fun FullTrustToggleCard(
    fullyTrusted: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val borderColor = if (fullyTrusted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant
    val containerColor = if (fullyTrusted) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val contentColor = if (fullyTrusted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, borderColor),
        colors = CardDefaults.cardColors(containerColor = containerColor, contentColor = contentColor),
    ) {
        SettingSwitch(
            title = stringResource(Res.string.sign_policy_fully),
            description = stringResource(Res.string.sign_policy_fully_explainer),
            checked = fullyTrusted,
            onCheckedChange = onToggle,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun RemoveAllPermissionsDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(),
        title = { Text(stringResource(Res.string.remove)) },
        text = { Text(stringResource(Res.string.remove_all_message)) },
        confirmButton = {
            AmberTextButton(text = stringResource(Res.string.remove), onClick = onConfirm)
        },
        dismissButton = {
            AmberTextButton(text = stringResource(Res.string.cancel), onClick = onDismiss)
        },
    )
}

private fun LazyListScope.applicationRelaysItems(
    app: AppWithPermissions,
    relays: List<String>,
    onRelaysChange: (List<String>) -> Unit,
    store: AccountStore,
    scope: CoroutineScope,
) {
    val editable = app.app.secret.isNotEmpty() || app.app.relays.isNotEmpty()
    if (editable && app.app.isConnected) {
        item(key = "relays-edit-warning") {
            Card(
                modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                ),
            ) {
                Text(
                    text = stringResource(Res.string.connected_app_relays_edit_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
    item(key = "relays-editor") {
        RelayListEditor(
            relays = relays,
            onChange = onRelaysChange,
            editable = editable,
            modifier = Modifier.widthIn(max = 640.dp),
        )
    }
    if (editable) {
        item(key = "relays-update") {
            AmberButton(
                modifier = Modifier.padding(top = 4.dp),
                text = stringResource(Res.string.update),
                enabled = relays != app.app.relays,
                onClick = {
                    if (relays.isEmpty()) {
                        Toaster.toast(getStringBlocking(Res.string.no_relays_added))
                        return@AmberButton
                    }
                    store.upsert(app.copy(app = app.app.copy(relays = relays)))
                    scope.launch {
                        AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters()
                    }
                    Toaster.toast(getStringBlocking(Res.string.d_application_updated))
                },
            )
        }
    }
}

private fun LazyListScope.applicationActivityItems(
    appHistory: List<HistoryRecord>,
) {
    if (appHistory.isEmpty()) {
        item(key = "activity-empty") {
            Text(stringResource(Res.string.d_no_activity), style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    items(
        count = appHistory.size,
        key = { index -> "activity-$index-${appHistory[index].time}" },
    ) { index ->
        val entry = appHistory[index]
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(permissionTitle(entry.type, entry.kind), style = MaterialTheme.typography.bodyMedium)
            Text(
                "${DateTimes.format(entry.time * 1000)} · " +
                    if (entry.accepted) stringResource(Res.string.d_accepted) else stringResource(Res.string.d_rejected),
                style = MaterialTheme.typography.bodySmall,
            )
            HorizontalDivider()
        }
    }
}

private fun permissionTitle(type: String, kind: Int?): String {
    val description = Permission(type, kind).localizedBlocking()
    return when (type.trim().lowercase()) {
        "sign_event", "nip" -> getStringBlocking(Res.string.sign, description)
        "nip44_v3_encrypt", "nip44_v3_decrypt" ->
            "$description · " + (kind?.let { "$it (${Permission("sign_event", it).localizedBlocking()})" } ?: getStringBlocking(Res.string.for_all_kinds))
        else -> description
    }
}

@Composable
private fun PermissionCard(
    permission: AppPermissionRecord,
    onChange: (AppPermissionRecord) -> Unit,
    onDelete: () -> Unit,
) {
    val title = permissionTitle(permission.type, permission.kind)
    val optionIndex = permissionActionIndex(permission)
    val rememberType = editableRememberType(permission.rememberType)

    Column(
        Modifier
            .fillMaxWidth()
            .border(BorderStroke(1.dp, amberAccentColor()), RoundedCornerShape(6.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        PermissionHeader(title = title, permission = permission, onDelete = onDelete)
        PermissionActionChips(
            optionIndex = optionIndex,
            onSelect = { onChange(updatedPermission(permission, it, rememberType)) },
        )
        if (optionIndex != 2) {
            PermissionDurationChips(
                rememberType = rememberType,
                onSelect = { onChange(updatedPermission(permission, optionIndex, it)) },
            )
        }
    }
}

@Composable
private fun PermissionHeader(
    title: String,
    permission: AppPermissionRecord,
    onDelete: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (permission.type == "SIGN_EVENT" && permission.kind == RELAY_AUTH_KIND) {
                Text(
                    if (isAllRelaysGrant(permission.relay)) stringResource(Res.string.for_all_relays) else permission.relay,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, stringResource(Res.string.d_delete_permission))
        }
    }
}

@Composable
private fun ColumnScope.PermissionActionChips(
    optionIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Text(
        stringResource(Res.string.action),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0 to Res.string.allow, 1 to Res.string.deny, 2 to Res.string.ask).forEach { (index, key) ->
            FilterChip(
                selected = optionIndex == index,
                onClick = { onSelect(index) },
                label = { Text(stringResource(key)) },
            )
        }
    }
}

@Composable
private fun ColumnScope.PermissionDurationChips(
    rememberType: RememberType,
    onSelect: (RememberType) -> Unit,
) {
    Text(
        stringResource(Res.string.automatically_sign_this_for),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            RememberType.FIVE_MINUTES,
            RememberType.TEN_MINUTES,
            RememberType.ONE_HOUR,
            RememberType.ONE_DAY,
            RememberType.ONE_WEEK,
            RememberType.ALWAYS,
        ).forEach { type ->
            FilterChip(
                selected = rememberType == type,
                onClick = { onSelect(type) },
                label = { Text(type.shortLabel()) },
            )
        }
    }
}

private fun permissionActionIndex(permission: AppPermissionRecord): Int = when {
    permission.acceptable && permission.acceptUntil > 0 -> 0
    !permission.acceptable && permission.rejectUntil > 0 -> 1
    else -> 2
}

private fun editableRememberType(screenCode: Int): RememberType = (RememberType.entries.firstOrNull { it.screenCode == screenCode } ?: RememberType.ALWAYS)
    .let { if (it == RememberType.NEVER) RememberType.ALWAYS else it }

private fun updatedPermission(
    permission: AppPermissionRecord,
    optionIndex: Int,
    rememberType: RememberType,
): AppPermissionRecord {
    val time = rememberType.acceptUntil()
    return permission.copy(
        acceptable = optionIndex == 0 || optionIndex == 2,
        acceptUntil = if (optionIndex == 0) time else 0L,
        rejectUntil = if (optionIndex == 1) time else 0L,
        rememberType = rememberType.screenCode,
    )
}
