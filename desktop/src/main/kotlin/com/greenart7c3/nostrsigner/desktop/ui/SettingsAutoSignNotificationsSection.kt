package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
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
import com.greenart7c3.nostrsigner.commonsui.auto_sign_search_kinds
import com.greenart7c3.nostrsigner.commonsui.auto_sign_selected_kinds
import com.greenart7c3.nostrsigner.commonsui.availableAutoSignEventKinds
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.custom_event_kind
import com.greenart7c3.nostrsigner.commonsui.custom_event_kind_already_added
import com.greenart7c3.nostrsigner.commonsui.matchingAutoSignEventKinds
import com.greenart7c3.nostrsigner.commonsui.mergeAutoSignKindCandidates
import com.greenart7c3.nostrsigner.commonsui.no_permissions_found
import com.greenart7c3.nostrsigner.commonsui.remove
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ColumnScope.AutoSignNotificationsSection(config: AutoSignNotificationConfig) {
    var showKindDialog by remember { mutableStateOf(false) }

    fun updateConfig(transform: (AutoSignNotificationConfig) -> AutoSignNotificationConfig) {
        SettingsStore.update { it.copy(autoSignNotifications = transform(it.autoSignNotifications)) }
    }

    SettingSwitch(
        title = stringResource(Res.string.auto_sign_notifications),
        description = stringResource(Res.string.auto_sign_notifications_description),
        checked = config.enabled,
        onCheckedChange = { enabled -> updateConfig { it.copy(enabled = enabled) } },
    )

    if (config.enabled) {
        Spacer(Modifier.height(8.dp))
        DesktopAutoSignModePicker(
            mode = config.mode,
            onSelect = { mode -> updateConfig { it.copy(mode = mode) } },
        )
        Spacer(Modifier.height(8.dp))
        DesktopAutoSignKindsList(
            mode = config.mode,
            kinds = config.kinds.sorted(),
            onAddClick = { showKindDialog = true },
            onRemoveKind = { kind -> updateConfig { it.copy(kinds = it.kinds - kind) } },
        )
        Spacer(Modifier.height(8.dp))
        DesktopAutoSignNonEventList(
            selectedTypes = config.nonEventTypes,
            onToggle = { type, enabled ->
                updateConfig { current ->
                    val next = if (enabled) current.nonEventTypes + type else current.nonEventTypes - type
                    current.copy(nonEventTypes = next)
                }
            },
        )
    }

    if (showKindDialog) {
        DesktopAddKindsDialog(
            existingKinds = config.kinds,
            onAdd = { added ->
                showKindDialog = false
                updateConfig { it.copy(kinds = it.kinds + added) }
            },
            onDismiss = { showKindDialog = false },
        )
    }
}

@Composable
private fun ColumnScope.DesktopAutoSignModePicker(
    mode: AutoSignFilterMode,
    onSelect: (AutoSignFilterMode) -> Unit,
) {
    Text(stringResource(Res.string.auto_sign_filter_mode), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = mode == AutoSignFilterMode.ALL_EXCEPT_MUTED,
            onClick = { onSelect(AutoSignFilterMode.ALL_EXCEPT_MUTED) },
            label = { Text(stringResource(Res.string.auto_sign_mode_all_except_muted)) },
        )
        FilterChip(
            selected = mode == AutoSignFilterMode.ONLY_SELECTED,
            onClick = { onSelect(AutoSignFilterMode.ONLY_SELECTED) },
            label = { Text(stringResource(Res.string.auto_sign_mode_only_selected)) },
        )
    }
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

@Composable
private fun ColumnScope.DesktopAutoSignKindsList(
    mode: AutoSignFilterMode,
    kinds: List<Int>,
    onAddClick: () -> Unit,
    onRemoveKind: (Int) -> Unit,
) {
    Text(
        text = stringResource(
            when (mode) {
                AutoSignFilterMode.ALL_EXCEPT_MUTED -> Res.string.auto_sign_muted_kinds
                AutoSignFilterMode.ONLY_SELECTED -> Res.string.auto_sign_selected_kinds
            },
        ),
        style = MaterialTheme.typography.labelLarge,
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
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            kinds.forEach { kind ->
                val label = remember(kind) { autoSignKindDisplayLabel(kind) }
                InputChip(
                    selected = false,
                    onClick = { onRemoveKind(kind) },
                    label = { Text(label) },
                    trailingIcon = { Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.remove)) },
                )
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    AmberOutlinedButton(
        text = stringResource(Res.string.auto_sign_add_kinds),
        onClick = onAddClick,
    )
}

@Composable
private fun ColumnScope.DesktopAutoSignNonEventList(
    selectedTypes: Set<SignerType>,
    onToggle: (SignerType, Boolean) -> Unit,
) {
    Text(stringResource(Res.string.auto_sign_non_event_requests), style = MaterialTheme.typography.labelLarge)
    Text(
        text = stringResource(Res.string.auto_sign_non_event_requests_description),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    CONFIGURABLE_AUTO_SIGN_NON_EVENT_TYPES.forEach { type ->
        val label = remember(type) { autoSignNonEventLabel(type.name) }
        val checked = type in selectedTypes
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable { onToggle(type, !checked) }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = { onToggle(type, it) },
                colors = amberCheckboxColors(),
            )
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private data class DesktopCustomKindInput(
    val text: String,
    val alreadyAdded: Boolean,
    val canAdd: Boolean,
)

private data class DesktopKindListState(
    val kinds: List<Int>,
    val listState: LazyListState,
    val isSelected: (Int) -> Boolean,
    val onSelectChange: (Int, Boolean) -> Unit,
)

private class DesktopKindPickerState(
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

    val customKindInput: DesktopCustomKindInput
        get() {
            val number = customKindNumber
            val alreadyAdded = number != null && (number in existingKinds || number in customKinds || selectedKinds[number] == true)
            return DesktopCustomKindInput(text = customKindText, alreadyAdded = alreadyAdded, canAdd = number != null && !alreadyAdded)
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

@Composable
private fun DesktopAddKindsDialog(
    existingKinds: Set<Int>,
    onAdd: (Set<Int>) -> Unit,
    onDismiss: () -> Unit,
) {
    val listState = rememberLazyListState()
    val picker = remember(existingKinds, listState) { DesktopKindPickerState(existingKinds, listState) }
    val filteredKinds = picker.filteredKinds

    LaunchedEffect(picker.pendingScrollKind, filteredKinds) {
        val targetKind = picker.pendingScrollKind ?: return@LaunchedEffect
        val index = filteredKinds.indexOf(targetKind)
        if (index >= 0) {
            listState.scrollToItem(index)
            picker.pendingScrollKind = null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = responsiveDialogModifier(maxWidth = 480.dp),
        title = { Text(stringResource(Res.string.auto_sign_add_kinds)) },
        text = {
            DesktopAddKindsDialogBody(
                search = picker.search,
                onSearchChange = { picker.search = it },
                customKind = picker.customKindInput,
                onCustomKindChange = { picker.customKindText = it.filter(Char::isDigit) },
                onAddCustomKind = picker::addCustomKind,
                kindList = DesktopKindListState(
                    kinds = filteredKinds,
                    listState = listState,
                    isSelected = picker::isSelected,
                    onSelectChange = picker::setSelected,
                ),
            )
        },
        confirmButton = {
            AmberTextButton(
                text = stringResource(Res.string.add),
                enabled = picker.hasSelection,
                onClick = { onAdd(picker.selectedSet()) },
            )
        },
        dismissButton = {
            AmberTextButton(text = stringResource(Res.string.cancel), onClick = onDismiss)
        },
    )
}

@Composable
private fun DesktopAddKindsDialogBody(
    search: String,
    onSearchChange: (String) -> Unit,
    customKind: DesktopCustomKindInput,
    onCustomKindChange: (String) -> Unit,
    onAddCustomKind: () -> Unit,
    kindList: DesktopKindListState,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(Res.string.auto_sign_add_kinds_description), style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            value = search,
            onValueChange = onSearchChange,
            placeholder = { Text(stringResource(Res.string.auto_sign_search_kinds)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            colors = amberOutlinedTextFieldColors(),
            modifier = Modifier.fillMaxWidth().bringIntoViewOnFocusAndResize(),
        )
        DesktopCustomKindRow(customKind, onCustomKindChange, onAddCustomKind)
        DesktopKindChoiceList(kindList)
    }
}

@Composable
private fun DesktopCustomKindRow(
    customKind: DesktopCustomKindInput,
    onCustomKindChange: (String) -> Unit,
    onAddCustomKind: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = customKind.text,
            onValueChange = onCustomKindChange,
            label = { Text(stringResource(Res.string.custom_event_kind)) },
            singleLine = true,
            isError = customKind.alreadyAdded,
            supportingText = if (customKind.alreadyAdded) {
                { Text(stringResource(Res.string.custom_event_kind_already_added)) }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (customKind.canAdd) onAddCustomKind() }),
            colors = amberOutlinedTextFieldColors(),
            modifier = Modifier.weight(1f).bringIntoViewOnFocusAndResize(),
        )
        AmberOutlinedButton(text = stringResource(Res.string.add), enabled = customKind.canAdd, onClick = onAddCustomKind)
    }
}

@Composable
private fun DesktopKindChoiceList(kindList: DesktopKindListState) {
    if (kindList.kinds.isEmpty()) {
        Text(
            text = stringResource(Res.string.no_permissions_found),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        val listMaxHeight = responsiveDialogBodyMaxHeight(
            windowHeight = LocalWindowContentSize.current.height,
            maxCap = 260.dp,
            chromeReserve = 340.dp,
            minHeight = 80.dp,
        )
        LazyColumn(
            state = kindList.listState,
            modifier = Modifier.fillMaxWidth().heightIn(max = listMaxHeight).touchDragScroll(kindList.listState),
        ) {
            items(kindList.kinds, key = { it }) { kind ->
                val selected = kindList.isSelected(kind)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { kindList.onSelectChange(kind, !selected) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { kindList.onSelectChange(kind, it) },
                        colors = amberCheckboxColors(),
                    )
                    Text(autoSignKindDisplayLabel(kind), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
