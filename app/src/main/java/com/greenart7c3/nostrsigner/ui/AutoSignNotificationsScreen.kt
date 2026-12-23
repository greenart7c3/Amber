package com.greenart7c3.nostrsigner.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.common.AutoSignFilterMode
import com.greenart7c3.nostrsigner.common.AutoSignNotificationConfig
import com.greenart7c3.nostrsigner.common.CONFIGURABLE_AUTO_SIGN_NON_EVENT_TYPES
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.add
import com.greenart7c3.nostrsigner.commonsui.addCustomAutoSignKind
import com.greenart7c3.nostrsigner.commonsui.autoSignKindDisplayLabel
import com.greenart7c3.nostrsigner.commonsui.autoSignNonEventLabel
import com.greenart7c3.nostrsigner.commonsui.auto_sign_add_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_add_kinds_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_filter_mode
import com.greenart7c3.nostrsigner.commonsui.auto_sign_mode_all_except_muted
import com.greenart7c3.nostrsigner.commonsui.auto_sign_mode_all_except_muted_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_mode_only_selected
import com.greenart7c3.nostrsigner.commonsui.auto_sign_mode_only_selected_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_muted_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_no_muted_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_no_selected_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_non_event_requests
import com.greenart7c3.nostrsigner.commonsui.auto_sign_non_event_requests_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications_description
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications_permission_blocked
import com.greenart7c3.nostrsigner.commonsui.auto_sign_search_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_selected_kinds
import com.greenart7c3.nostrsigner.commonsui.availableAutoSignEventKinds
import com.greenart7c3.nostrsigner.commonsui.custom_event_kind
import com.greenart7c3.nostrsigner.commonsui.custom_event_kind_already_added
import com.greenart7c3.nostrsigner.commonsui.delete
import com.greenart7c3.nostrsigner.commonsui.go_back
import com.greenart7c3.nostrsigner.commonsui.matchingAutoSignEventKinds
import com.greenart7c3.nostrsigner.commonsui.mergeAutoSignKindCandidates
import com.greenart7c3.nostrsigner.commonsui.no_permissions_found
import com.greenart7c3.nostrsigner.commonsui.open_notification_settings
import com.greenart7c3.nostrsigner.ui.components.AmberButton
import com.greenart7c3.nostrsigner.ui.components.AmberToggles
import com.greenart7c3.nostrsigner.ui.components.IconRow
import com.greenart7c3.nostrsigner.ui.components.rememberFullyExpandedSheetState
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import com.greenart7c3.nostrsigner.ui.theme.amoledBorder
import com.greenart7c3.nostrsigner.ui.theme.outlineIfAny
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
fun AutoSignNotificationsScreen(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val settingsStore = LocalSettingsStore.current
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf(settingsStore.settings.autoSignNotifications) }
    var notificationsAllowed by remember { mutableStateOf(hasNotificationPermission(context)) }
    var showKindPicker by remember { mutableStateOf(false) }

    RefreshNotificationPermissionOnResume(context) { notificationsAllowed = it }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsAllowed = granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun persist(updated: AutoSignNotificationConfig) {
        config = updated
        settingsStore.settings = settingsStore.settings.copy(autoSignNotifications = updated)
        scope.launch(Dispatchers.IO) {
            LocalPreferences.saveSettingsToEncryptedStorage(context, settingsStore.settings)
        }
    }

    if (showKindPicker) {
        AddAutoSignKindsSheet(
            existingKinds = config.kinds,
            onAdd = { added -> persist(config.copy(kinds = config.kinds + added)) },
            onDismiss = { showKindPicker = false },
        )
    }

    AutoSignNotificationsContent(
        config = config,
        notificationsBlocked = config.enabled && !notificationsAllowed,
        onEnabledChange = { enabled ->
            persist(config.copy(enabled = enabled))
            if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationsGrant(context)) {
                runCatching { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
            notificationsAllowed = hasNotificationPermission(context)
        },
        onOpenSystemSettings = { openSystemNotificationSettings(context) },
        onSelectMode = { mode -> persist(config.copy(mode = mode)) },
        onAddKindsClick = { showKindPicker = true },
        onRemoveKind = { kind -> persist(config.copy(kinds = config.kinds - kind)) },
        onToggleNonEventType = { type, enabled ->
            val updatedTypes = if (enabled) config.nonEventTypes + type else config.nonEventTypes - type
            persist(config.copy(nonEventTypes = updatedTypes))
        },
        modifier = modifier,
    )
}

@Composable
private fun RefreshNotificationPermissionOnResume(
    context: Context,
    onPermissionChange: (Boolean) -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnPermissionChange by rememberUpdatedState(onPermissionChange)
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                currentOnPermissionChange(hasNotificationPermission(context))
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

private fun hasPostNotificationsGrant(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}

private fun hasNotificationPermission(context: Context): Boolean = hasPostNotificationsGrant(context) && NotificationManagerCompat.from(context).areNotificationsEnabled()

private fun openSystemNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

@Composable
private fun AutoSignNotificationsContent(
    config: AutoSignNotificationConfig,
    notificationsBlocked: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onOpenSystemSettings: () -> Unit,
    onSelectMode: (AutoSignFilterMode) -> Unit,
    onAddKindsClick: () -> Unit,
    onRemoveKind: (Int) -> Unit,
    onToggleNonEventType: (SignerType, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AutoSignSwitchRow(
            title = stringResource(Res.string.auto_sign_notifications),
            description = stringResource(Res.string.auto_sign_notifications_description),
            checked = config.enabled,
            onCheckedChange = onEnabledChange,
        )

        if (notificationsBlocked) {
            NotificationPermissionWarningCard(onOpenSystemSettings = onOpenSystemSettings)
        }

        if (config.enabled) {
            HorizontalDivider()
            AutoSignModeSection(
                mode = config.mode,
                onSelectMode = onSelectMode,
            )
            AutoSignKindsSection(
                mode = config.mode,
                kinds = config.kinds.sorted(),
                onAddClick = onAddKindsClick,
                onRemoveKind = onRemoveKind,
            )
            HorizontalDivider()
            AutoSignNonEventSection(
                selectedTypes = config.nonEventTypes,
                onToggleType = onToggleNonEventType,
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun AutoSignSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (description != null) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun NotificationPermissionWarningCard(
    onOpenSystemSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(Res.string.auto_sign_notifications_permission_blocked),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            TextButton(onClick = onOpenSystemSettings) {
                Text(text = stringResource(Res.string.open_notification_settings))
            }
        }
    }
}

@Composable
private fun AutoSignModeSection(
    mode: AutoSignFilterMode,
    onSelectMode: (AutoSignFilterMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(Res.string.auto_sign_filter_mode),
            style = MaterialTheme.typography.titleMedium,
        )
        AmberToggles(
            selected = mode,
            options = AutoSignFilterMode.entries,
            onSelect = onSelectMode,
            label = { option ->
                when (option) {
                    AutoSignFilterMode.ALL_EXCEPT_MUTED -> stringResource(Res.string.auto_sign_mode_all_except_muted)
                    AutoSignFilterMode.ONLY_SELECTED -> stringResource(Res.string.auto_sign_mode_only_selected)
                }
            },
        )
        Text(
            text = stringResource(
                when (mode) {
                    AutoSignFilterMode.ALL_EXCEPT_MUTED -> Res.string.auto_sign_mode_all_except_muted_description
                    AutoSignFilterMode.ONLY_SELECTED -> Res.string.auto_sign_mode_only_selected_description
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AutoSignKindsSection(
    mode: AutoSignFilterMode,
    kinds: List<Int>,
    onAddClick: () -> Unit,
    onRemoveKind: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(
                when (mode) {
                    AutoSignFilterMode.ALL_EXCEPT_MUTED -> Res.string.auto_sign_muted_kinds
                    AutoSignFilterMode.ONLY_SELECTED -> Res.string.auto_sign_selected_kinds
                },
            ),
            style = MaterialTheme.typography.titleMedium,
        )
        if (kinds.isEmpty()) {
            Text(
                text = stringResource(
                    when (mode) {
                        AutoSignFilterMode.ALL_EXCEPT_MUTED -> Res.string.auto_sign_no_muted_kinds
                        AutoSignFilterMode.ONLY_SELECTED -> Res.string.auto_sign_no_selected_kinds
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            kinds.forEach { kind ->
                AutoSignKindCard(kind = kind, onRemove = { onRemoveKind(kind) })
            }
        }
        AmberButton(
            onClick = onAddClick,
            text = stringResource(Res.string.auto_sign_add_kinds),
        )
    }
}

@Composable
private fun AutoSignKindCard(
    kind: Int,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = remember(kind) { autoSignKindDisplayLabel(kind) }
    Card(
        modifier = modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, Color.LightGray),
        colors = CardDefaults.cardColors().copy(
            containerColor = MaterialTheme.colorScheme.background,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRemove) {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.delete),
                    contentDescription = stringResource(Res.string.delete),
                )
            }
        }
    }
}

@Composable
private fun AutoSignNonEventSection(
    selectedTypes: Set<SignerType>,
    onToggleType: (SignerType, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(Res.string.auto_sign_non_event_requests),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = stringResource(Res.string.auto_sign_non_event_requests_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        CONFIGURABLE_AUTO_SIGN_NON_EVENT_TYPES.forEach { type ->
            val label = remember(type) { autoSignNonEventLabel(type.name) }
            AutoSignSwitchRow(
                title = label,
                checked = type in selectedTypes,
                onCheckedChange = { enabled -> onToggleType(type, enabled) },
            )
        }
    }
}

internal data class AutoSignCustomKindInput(
    val text: String,
    val alreadyAdded: Boolean,
    val canAdd: Boolean,
)

private data class AutoSignKindListState(
    val kinds: List<Int>,
    val listState: LazyListState,
    val isSelected: (Int) -> Boolean,
    val onSelectChange: (Int, Boolean) -> Unit,
)

internal class AutoSignKindPickerState(
    private val existingKinds: Set<Int>,
    val listState: LazyListState,
) {
    private val candidates = availableAutoSignEventKinds(existingKinds)
    private val selectedKinds = mutableStateMapOf<Int, Boolean>()
    private val customKinds = mutableStateListOf<Int>()
    var search by mutableStateOf("")
    var customKindText by mutableStateOf("")
    var pendingScrollKind by mutableStateOf<Int?>(null)

    private val customKindNumber: Int? get() = customKindText.toIntOrNull()
    private val allCandidates: List<Int> get() = mergeAutoSignKindCandidates(customKinds.toList(), candidates)
    val filteredKinds: List<Int> get() = matchingAutoSignEventKinds(allCandidates, search)
    val hasSelection: Boolean get() = selectedKinds.values.any { it }

    val customKindInput: AutoSignCustomKindInput
        get() {
            val number = customKindNumber
            val alreadyAdded = number != null && (number in existingKinds || number in customKinds || selectedKinds[number] == true)
            return AutoSignCustomKindInput(text = customKindText, alreadyAdded = alreadyAdded, canAdd = number != null && !alreadyAdded)
        }

    fun isSelected(kind: Int): Boolean = selectedKinds[kind] == true

    fun setSelected(kind: Int, selected: Boolean) {
        selectedKinds[kind] = selected
    }

    fun selectedSet(): Set<Int> = allCandidates.filter { selectedKinds[it] == true }.toSet()

    fun addCustomKind() {
        val kind = customKindNumber ?: return
        addCustomAutoSignKind(kind, candidates, customKinds, selectedKinds)
        if (search.isNotBlank() && kind !in matchingAutoSignEventKinds(listOf(kind), search)) {
            search = ""
        }
        pendingScrollKind = kind
        customKindText = ""
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddAutoSignKindsSheet(
    existingKinds: Set<Int>,
    onAdd: (Set<Int>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberFullyExpandedSheetState()
    val listState = rememberLazyListState()
    val picker = remember(existingKinds, listState) { AutoSignKindPickerState(existingKinds, listState) }
    val filteredKinds = picker.filteredKinds

    LaunchedEffect(picker.pendingScrollKind, filteredKinds) {
        val targetKind = picker.pendingScrollKind ?: return@LaunchedEffect
        val index = filteredKinds.indexOf(targetKind)
        if (index >= 0) {
            listState.scrollToItem(index)
            picker.pendingScrollKind = null
        }
    }

    ModalBottomSheet(
        modifier = Modifier.outlineIfAny(amoledBorder(), BottomSheetDefaults.ExpandedShape),
        sheetState = sheetState,
        onDismissRequest = onDismiss,
    ) {
        Scaffold(
            bottomBar = {
                AddAutoSignKindsBottomBar(
                    addEnabled = picker.hasSelection,
                    onAdd = {
                        onAdd(picker.selectedSet())
                        onDismiss()
                    },
                    onDismiss = onDismiss,
                )
            },
        ) { padding ->
            AddAutoSignKindsForm(
                search = picker.search,
                onSearchChange = { picker.search = it },
                customKind = picker.customKindInput,
                onCustomKindChange = { picker.customKindText = it.filter(Char::isDigit) },
                onAddCustomKind = picker::addCustomKind,
                kindList = AutoSignKindListState(
                    kinds = filteredKinds,
                    listState = listState,
                    isSelected = picker::isSelected,
                    onSelectChange = picker::setSelected,
                ),
                modifier = Modifier
                    .padding(padding)
                    .fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun AddAutoSignKindsBottomBar(
    addEnabled: Boolean,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BottomAppBar(modifier = modifier) {
        Column {
            AmberButton(
                modifier = Modifier.padding(horizontal = 16.dp),
                enabled = addEnabled,
                onClick = onAdd,
                text = stringResource(Res.string.add),
            )
            IconRow(
                center = true,
                title = stringResource(Res.string.go_back),
                icon = ImageVector.vectorResource(R.drawable.back),
                onClick = onDismiss,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AddAutoSignKindsForm(
    search: String,
    onSearchChange: (String) -> Unit,
    customKind: AutoSignCustomKindInput,
    onCustomKindChange: (String) -> Unit,
    onAddCustomKind: () -> Unit,
    kindList: AutoSignKindListState,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            text = stringResource(Res.string.auto_sign_add_kinds_description),
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            value = search,
            onValueChange = onSearchChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            placeholder = { Text(stringResource(Res.string.auto_sign_search_kinds)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
        )
        CustomAutoSignKindRow(
            text = customKind.text,
            alreadyAdded = customKind.alreadyAdded,
            addEnabled = customKind.canAdd,
            onTextChange = onCustomKindChange,
            onAdd = onAddCustomKind,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        AutoSignKindChoiceList(
            kindList = kindList,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CustomAutoSignKindRow(
    text: String,
    alreadyAdded: Boolean,
    addEnabled: Boolean,
    onTextChange: (String) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.weight(1f),
            label = { Text(stringResource(Res.string.custom_event_kind)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            isError = alreadyAdded,
            supportingText = if (alreadyAdded) {
                { Text(stringResource(Res.string.custom_event_kind_already_added)) }
            } else {
                null
            },
        )
        TextButton(enabled = addEnabled, onClick = onAdd) {
            Text(stringResource(Res.string.add))
        }
    }
}

@Composable
private fun AutoSignKindChoiceList(
    kindList: AutoSignKindListState,
    modifier: Modifier = Modifier,
) {
    if (kindList.kinds.isEmpty()) {
        Text(
            modifier = modifier.padding(16.dp),
            text = stringResource(Res.string.no_permissions_found),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        LazyColumn(
            state = kindList.listState,
            modifier = modifier.padding(bottom = 8.dp),
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            items(kindList.kinds, key = { it }) { kind ->
                val selected = kindList.isSelected(kind)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { kindList.onSelectChange(kind, !selected) }
                        .padding(vertical = 2.dp),
                ) {
                    Checkbox(checked = selected, onCheckedChange = { kindList.onSelectChange(kind, it) })
                    Text(
                        text = autoSignKindDisplayLabel(kind),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@PreviewsLightDark
@Composable
private fun AutoSignNotificationsContentPreview() {
    AmberPreview {
        AutoSignNotificationsContent(
            config = AutoSignNotificationConfig(
                enabled = true,
                mode = AutoSignFilterMode.ALL_EXCEPT_MUTED,
                kinds = setOf(7, 22242),
            ),
            notificationsBlocked = false,
            onEnabledChange = {},
            onOpenSystemSettings = {},
            onSelectMode = {},
            onAddKindsClick = {},
            onRemoveKind = {},
            onToggleNonEventType = { _, _ -> },
        )
    }
}
