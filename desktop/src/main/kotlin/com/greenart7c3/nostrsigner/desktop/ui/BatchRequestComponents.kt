package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.common.nip44v3SignerTypes
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.approve
import com.greenart7c3.nostrsigner.commonsui.batch_approve_all
import com.greenart7c3.nostrsigner.commonsui.batch_approved_count
import com.greenart7c3.nostrsigner.commonsui.batch_denied_count
import com.greenart7c3.nostrsigner.commonsui.batch_deny_all
import com.greenart7c3.nostrsigner.commonsui.batch_requests_count
import com.greenart7c3.nostrsigner.commonsui.confirm
import com.greenart7c3.nostrsigner.commonsui.d_hide_details
import com.greenart7c3.nostrsigner.commonsui.d_remember_prefix
import com.greenart7c3.nostrsigner.commonsui.d_selected_request_details
import com.greenart7c3.nostrsigner.commonsui.d_shortcut_hint_batch
import com.greenart7c3.nostrsigner.commonsui.d_show_details_inspector
import com.greenart7c3.nostrsigner.commonsui.d_via_local_socket
import com.greenart7c3.nostrsigner.commonsui.d_will_approve
import com.greenart7c3.nostrsigner.commonsui.d_will_deny
import com.greenart7c3.nostrsigner.commonsui.deny
import com.greenart7c3.nostrsigner.commonsui.encryption_scope
import com.greenart7c3.nostrsigner.commonsui.for_all_kinds
import com.greenart7c3.nostrsigner.commonsui.for_all_methods
import com.greenart7c3.nostrsigner.commonsui.for_all_relays
import com.greenart7c3.nostrsigner.commonsui.for_this_kind_only
import com.greenart7c3.nostrsigner.commonsui.for_this_method_only
import com.greenart7c3.nostrsigner.commonsui.for_this_relay_only
import com.greenart7c3.nostrsigner.commonsui.is_requiring_some_permissions_please_review_them
import com.greenart7c3.nostrsigner.commonsui.nip44_v3_no_scope
import com.greenart7c3.nostrsigner.commonsui.nip44_v3_scope
import com.greenart7c3.nostrsigner.commonsui.relay_auth_scope
import com.greenart7c3.nostrsigner.commonsui.see_details
import com.greenart7c3.nostrsigner.commonsui.several_apps_are_requiring_some_permissions_please_review_them
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.EncryptionScope
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.describe
import com.greenart7c3.nostrsigner.desktop.core.rememberTypeDisplayOrder
import com.greenart7c3.nostrsigner.desktop.core.toShortenHex
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal enum class DesktopGroupState {
    ALL_APPROVED,
    PARTIAL,
    ALL_DENIED,
}

internal fun desktopGroupState(approvedCount: Int, totalCount: Int): DesktopGroupState = when {
    totalCount <= 0 || approvedCount <= 0 -> DesktopGroupState.ALL_DENIED
    approvedCount >= totalCount -> DesktopGroupState.ALL_APPROVED
    else -> DesktopGroupState.PARTIAL
}

private fun PendingBunkerRequest.batchDisplayName() = appName.ifBlank { localKey.toShortenHex() }

@Composable
private fun isDesktopDark(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
private fun desktopElevatedCardColor(): Color = if (isDesktopDark()) {
    MaterialTheme.colorScheme.surfaceContainerLow
} else {
    MaterialTheme.colorScheme.surfaceContainerLowest
}

private data class DesktopBatchLayoutModel(
    val apps: List<RequestApp>,
    val allRequests: List<PendingBunkerRequest>,
    val entries: List<Any>,
    val approved: Map<String, Boolean>,
    val activeSelectedId: String,
    val selectedRequest: PendingBunkerRequest?,
)

private data class DesktopGroupHeaderModel(
    val title: String,
    val approvedCount: Int,
    val totalCount: Int,
    val state: DesktopGroupState,
    val collapsible: Boolean,
    val expanded: Boolean,
    val narrowLayout: Boolean,
    val collapsedSummary: String?,
)

@Composable
internal fun DesktopBatchWorkspace(
    apps: List<RequestApp>,
    modifier: Modifier = Modifier,
) {
    val selectedId by UiState.selectedRequestId.collectAsState()
    val detailsId by UiState.detailsRequestId.collectAsState()
    val approved by BatchDecisions.batchApproved.collectAsState()
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    var inspectorVisible by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()
    val allRequests = remember(apps) { apps.flatMap { it.requests } }
    val entries: List<Any> = remember(apps) {
        apps.flatMap { app -> (if (apps.size > 1) listOf<Any>(app) else emptyList()) + app.groups }
    }
    val activeSelectedId = selectedId ?: allRequests.firstOrNull()?.queueKey.orEmpty()
    val selectedRequest = allRequests.firstOrNull { it.queueKey == activeSelectedId } ?: allRequests.firstOrNull()

    LaunchedEffect(allRequests) { BatchDecisions.seedBatch(allRequests) }
    LaunchedEffect(selectedId, entries) {
        val index = entries.indexOfFirst { entry -> entry is RequestGroup && entry.requests.any { it.queueKey == selectedId } }
        if (index >= 0) listState.animateScrollToItem(index)
    }

    DesktopBatchResponsiveLayout(
        model = DesktopBatchLayoutModel(
            apps = apps,
            allRequests = allRequests,
            entries = entries,
            approved = approved,
            activeSelectedId = activeSelectedId,
            selectedRequest = selectedRequest,
        ),
        expanded = expanded,
        listState = listState,
        inspectorVisible = inspectorVisible,
        onInspectorVisibleChange = { inspectorVisible = it },
        modifier = modifier,
    )

    val dialogRequest = allRequests.firstOrNull { it.queueKey == detailsId }
    if (dialogRequest != null) {
        val details = remember(dialogRequest) { RequestDetails.of(dialogRequest) }
        if (details != null) {
            RequestDetailsDialog(dialogRequest, details, onDismiss = { UiState.detailsRequestId.value = null })
        }
    }
}

@Composable
private fun DesktopBatchResponsiveLayout(
    model: DesktopBatchLayoutModel,
    expanded: SnapshotStateMap<String, Boolean>,
    listState: LazyListState,
    inspectorVisible: Boolean,
    onInspectorVisibleChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wideForInspector = maxWidth >= 760.dp
        val narrowLayout = maxWidth < 460.dp
        val scrollableHeader = narrowLayout || maxHeight < 420.dp
        val selectedRequest = model.selectedRequest
        val showInspector = wideForInspector && inspectorVisible && selectedRequest != null
        val headerContent: @Composable () -> Unit = {
            DesktopBatchHeader(
                apps = model.apps,
                totalRequests = model.allRequests.size,
                wideForInspector = wideForInspector,
                inspectorVisible = inspectorVisible,
                narrowLayout = narrowLayout,
                onApproveAll = { BatchDecisions.setBatchApproved(model.allRequests, true) },
                onDenyAll = { BatchDecisions.setBatchApproved(model.allRequests, false) },
                onShowInspector = { onInspectorVisibleChange(true) },
            )
        }

        Column(Modifier.fillMaxSize()) {
            if (!scrollableHeader) {
                headerContent()
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                DesktopBatchListPane(
                    model = model,
                    expanded = expanded,
                    listState = listState,
                    narrowLayout = narrowLayout,
                    showRowDetailsButton = !showInspector,
                    header = if (scrollableHeader) headerContent else null,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
                if (showInspector) {
                    Spacer(Modifier.width(14.dp))
                    DesktopBatchDetailsInspector(
                        request = selectedRequest,
                        approved = model.approved[selectedRequest.queueKey] != false,
                        onHide = { onInspectorVisibleChange(false) },
                        modifier = Modifier.width(320.dp).fillMaxHeight().padding(vertical = 8.dp),
                    )
                }
            }
            DesktopBatchConfirmBar(
                approvedCount = model.allRequests.count { model.approved[it.queueKey] != false },
                deniedCount = model.allRequests.count { model.approved[it.queueKey] == false },
                narrowLayout = narrowLayout,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopBatchHeader(
    apps: List<RequestApp>,
    totalRequests: Int,
    wideForInspector: Boolean,
    inspectorVisible: Boolean,
    narrowLayout: Boolean,
    onApproveAll: () -> Unit,
    onDenyAll: () -> Unit,
    onShowInspector: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.padding(end = 12.dp)) {
                Text(
                    text = if (apps.size == 1) {
                        stringResource(Res.string.is_requiring_some_permissions_please_review_them, apps.first().first.batchDisplayName())
                    } else {
                        pluralStringResource(Res.plurals.several_apps_are_requiring_some_permissions_please_review_them, apps.size, apps.size)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = pluralStringResource(Res.plurals.batch_requests_count, totalRequests, totalRequests),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DesktopBulkActionRow(
                showInspectorToggle = wideForInspector && !inspectorVisible,
                onApproveAll = onApproveAll,
                onDenyAll = onDenyAll,
                onShowInspector = onShowInspector,
            )
        }
        if (apps.size == 1) {
            DesktopBatchAppHeader(apps.first(), showName = false, narrowLayout = narrowLayout)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopBulkActionRow(
    showInspectorToggle: Boolean,
    onApproveAll: () -> Unit,
    onDenyAll: () -> Unit,
    onShowInspector: () -> Unit,
) {
    val dark = isDesktopDark()
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(Res.string.batch_approve_all),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (dark) primaryColor else Color(0xFF7A4900),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(primaryColor.copy(alpha = 0.2f))
                .clickable(onClick = onApproveAll)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
        Text(
            text = stringResource(Res.string.batch_deny_all),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onDenyAll)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
        if (showInspectorToggle) {
            Text(
                text = stringResource(Res.string.d_show_details_inspector),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(onClick = onShowInspector)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun DesktopBatchListPane(
    model: DesktopBatchLayoutModel,
    expanded: SnapshotStateMap<String, Boolean>,
    listState: LazyListState,
    narrowLayout: Boolean,
    showRowDetailsButton: Boolean,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
) {
    val totalGroups = model.apps.sumOf { it.groups.size }
    ScrollbarBox(rememberScrollbarAdapter(listState), modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            if (header != null) {
                item(key = "batch-header") {
                    header()
                }
            }
            items(
                model.entries.size,
                key = { (model.entries[it] as? RequestGroup)?.id ?: "app:${(model.entries[it] as RequestApp).first.queueKey}" },
            ) { index ->
                when (val entry = model.entries[index]) {
                    is RequestApp -> DesktopBatchAppHeader(entry, showName = true, narrowLayout = narrowLayout)
                    is RequestGroup -> {
                        val collapsible = totalGroups > 1
                        val isExpanded = !collapsible || expanded[entry.id] == true || entry.requests.any { it.queueKey == model.activeSelectedId }
                        DesktopBatchGroupCard(
                            group = entry,
                            approved = model.approved,
                            selectedId = model.activeSelectedId,
                            collapsible = collapsible,
                            expanded = isExpanded,
                            narrowLayout = narrowLayout,
                            showRowDetailsButton = showRowDetailsButton,
                            onExpandToggle = { expanded[entry.id] = expanded[entry.id] != true },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopBatchAppHeader(
    app: RequestApp,
    showName: Boolean,
    narrowLayout: Boolean,
) {
    val req = app.first
    val accounts by AccountsStore.accounts.collectAsState()
    val accountName = accounts.firstOrNull { it.npub == req.account.npub }?.name.orEmpty()
    val accountLabel = if (accountName.isBlank()) req.account.npub.toShortenHex() else "$accountName · ${req.account.npub.toShortenHex()}"

    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = if (showName) 6.dp else 0.dp),
        horizontalArrangement = if (narrowLayout) Arrangement.spacedBy(8.dp) else Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DesktopBatchAppIdentity(app = app, showName = showName)
        DesktopAccountBadge(npub = req.account.npub, label = accountLabel)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopBatchAppIdentity(
    app: RequestApp,
    showName: Boolean,
) {
    val req = app.first
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (showName) {
            Text(
                text = "${req.batchDisplayName()} (${app.requests.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
        }
        if (req.appUrl.isNotBlank()) {
            DesktopMetaBadge(req.appUrl)
        }
        if (req.isLocalSocket) {
            DesktopMetaBadge(stringResource(Res.string.d_via_local_socket))
        }
    }
}

@Composable
private fun DesktopMetaBadge(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun DesktopAccountBadge(
    npub: String,
    label: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(desktopElevatedCardColor())
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(999.dp))
            .padding(start = 5.dp, end = 9.dp, top = 3.dp, bottom = 3.dp),
    ) {
        AccountAvatar(npub, size = 18.dp)
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DesktopBatchGroupCard(
    group: RequestGroup,
    approved: Map<String, Boolean>,
    selectedId: String,
    collapsible: Boolean,
    expanded: Boolean,
    narrowLayout: Boolean,
    showRowDetailsButton: Boolean,
    onExpandToggle: () -> Unit,
) {
    val first = group.requests.first()
    val rememberChoices by RequestChoices.rememberChoices.collectAsState()
    val scopeChoices by RequestChoices.scopeChoices.collectAsState()
    val rememberType = rememberChoices[first.queueKey] ?: RememberType.NEVER
    val scope = scopeChoices[first.queueKey] ?: first.defaultScope
    val approvedCount = group.requests.count { approved[it.queueKey] != false }
    val state = desktopGroupState(approvedCount, group.requests.size)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (expanded) desktopElevatedCardColor() else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (expanded) 0.7f else 0.45f)),
    ) {
        Column(Modifier.fillMaxWidth()) {
            DesktopGroupHeaderRow(
                header = DesktopGroupHeaderModel(
                    title = group.type.describe(group.kind, group.content),
                    approvedCount = approvedCount,
                    totalCount = group.requests.size,
                    state = state,
                    collapsible = collapsible,
                    expanded = expanded,
                    narrowLayout = narrowLayout,
                    collapsedSummary = if (!expanded) desktopCollapsedSummary(first, rememberType, scope) else null,
                ),
                onApproveChange = { BatchDecisions.setBatchApproved(group.requests, it) },
                onExpandToggle = onExpandToggle,
            )
            if (expanded) {
                DesktopGroupOptionsBar(
                    first = first,
                    scope = scope,
                    rememberType = rememberType,
                    onScopeChange = { RequestChoices.setGroupScope(group.requests, it) },
                    onRememberChange = { RequestChoices.setGroupRemember(group.requests, it) },
                )
                group.requests.forEach { req ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    DesktopBatchRequestRow(
                        req = req,
                        approved = approved[req.queueKey] != false,
                        selected = req.queueKey == selectedId,
                        showDetailsButton = showRowDetailsButton,
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopGroupHeaderRow(
    header: DesktopGroupHeaderModel,
    onApproveChange: (Boolean) -> Unit,
    onExpandToggle: () -> Unit,
) {
    val rotation by animateFloatAsState(targetValue = if (header.expanded) 180f else 0f, label = "desktop group chevron")
    val headerMod = Modifier
        .fillMaxWidth()
        .then(if (header.collapsible) Modifier.clickable(onClick = onExpandToggle) else Modifier)
        .padding(horizontal = 14.dp, vertical = 10.dp)

    if (header.narrowLayout) {
        Column(headerMod, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(header.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                DesktopCountPill(header.approvedCount, header.totalCount, header.state)
                if (header.collapsible) {
                    Icon(Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp).rotate(rotation))
                }
            }
            if (header.collapsedSummary != null) {
                Text(header.collapsedSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            DesktopApproveDenyToggle(state = header.state, onApproveChange = onApproveChange)
        }
    } else {
        Row(headerMod, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(header.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    DesktopCountPill(header.approvedCount, header.totalCount, header.state)
                }
                if (header.collapsedSummary != null) {
                    Text(header.collapsedSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
            DesktopApproveDenyToggle(state = header.state, onApproveChange = onApproveChange)
            if (header.collapsible) {
                Icon(Icons.Default.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp).rotate(rotation))
            }
        }
    }
}

@Composable
private fun DesktopCountPill(
    approvedCount: Int,
    totalCount: Int,
    state: DesktopGroupState,
) {
    val dark = isDesktopDark()
    val bg = if (state == DesktopGroupState.ALL_DENIED) MaterialTheme.colorScheme.errorContainer else primaryColor.copy(alpha = 0.22f)
    val fg = when (state) {
        DesktopGroupState.ALL_DENIED -> MaterialTheme.colorScheme.onErrorContainer
        else -> if (dark) primaryColor else Color(0xFF6B4100)
    }
    val borderMod = if (state == DesktopGroupState.PARTIAL) Modifier.border(1.dp, primaryColor, RoundedCornerShape(999.dp)) else Modifier
    Text(
        text = "$approvedCount/$totalCount",
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = fg,
        modifier = borderMod.clip(RoundedCornerShape(999.dp)).background(bg).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun DesktopApproveDenyToggle(
    state: DesktopGroupState,
    onApproveChange: (Boolean) -> Unit,
) {
    val dark = isDesktopDark()
    val approveBg = when (state) {
        DesktopGroupState.ALL_APPROVED -> primaryColor
        DesktopGroupState.PARTIAL -> primaryColor.copy(alpha = 0.28f)
        DesktopGroupState.ALL_DENIED -> Color.Transparent
    }
    val approveFg = when (state) {
        DesktopGroupState.ALL_APPROVED -> Color(0xFF201A0B)
        DesktopGroupState.PARTIAL -> if (dark) primaryColor else Color(0xFF5C3900)
        DesktopGroupState.ALL_DENIED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val denyBg = if (state == DesktopGroupState.ALL_DENIED) MaterialTheme.colorScheme.error else Color.Transparent
    val denyFg = if (state == DesktopGroupState.ALL_DENIED) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(2.dp),
    ) {
        Text(
            text = stringResource(Res.string.approve),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (state != DesktopGroupState.ALL_DENIED) FontWeight.SemiBold else FontWeight.Medium,
            color = approveFg,
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(approveBg)
                .clickable { onApproveChange(true) }
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
        Text(
            text = stringResource(Res.string.deny),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (state == DesktopGroupState.ALL_DENIED) FontWeight.SemiBold else FontWeight.Medium,
            color = denyFg,
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(denyBg)
                .clickable { onApproveChange(false) }
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun desktopCollapsedSummary(
    first: PendingBunkerRequest,
    rememberType: RememberType,
    scope: EncryptionScope,
): String {
    val remember = stringResource(Res.string.d_remember_prefix, rememberType.label())
    if (!first.hasScopeChoice) return remember
    val scopeRes = when {
        first.isRelayAuth -> if (scope == EncryptionScope.SPECIFIC) Res.string.for_this_relay_only else Res.string.for_all_relays
        first.type in nip44v3SignerTypes -> if (scope == EncryptionScope.SPECIFIC) Res.string.for_this_kind_only else Res.string.for_all_kinds
        else -> if (scope == EncryptionScope.SPECIFIC) Res.string.for_this_method_only else Res.string.for_all_methods
    }
    return "${stringResource(scopeRes)} · $remember"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopGroupOptionsBar(
    first: PendingBunkerRequest,
    scope: EncryptionScope,
    rememberType: RememberType,
    onScopeChange: (EncryptionScope) -> Unit,
    onRememberChange: (RememberType) -> Unit,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (first.hasScopeChoice) {
            DesktopInlineScopeOption(first, scope, onScopeChange)
        }
        DesktopInlineRememberOption(rememberType, onRememberChange)
    }
}

@Composable
private fun DesktopInlineScopeOption(
    req: PendingBunkerRequest,
    scope: EncryptionScope,
    onSelect: (EncryptionScope) -> Unit,
) {
    val options = when {
        req.isRelayAuth -> listOf(EncryptionScope.SPECIFIC to Res.string.for_this_relay_only, EncryptionScope.ALL to Res.string.for_all_relays)
        req.type in nip44v3SignerTypes -> listOf(EncryptionScope.SPECIFIC to Res.string.for_this_kind_only, EncryptionScope.ALL to Res.string.for_all_kinds)
        else -> listOf(EncryptionScope.SPECIFIC to Res.string.for_this_method_only, EncryptionScope.ALL to Res.string.for_all_methods)
    }
    val label = stringResource(if (req.isRelayAuth) Res.string.relay_auth_scope else Res.string.encryption_scope)
    DesktopInlineOptionStrip(
        label = label,
        selected = scope,
        options = options.map { it.first },
        onSelect = onSelect,
        optionLabel = { option -> stringResource(options.first { it.first == option }.second) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopInlineRememberOption(
    selected: RememberType,
    onSelect: (RememberType) -> Unit,
) {
    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT
    if (compact) {
        RememberTypeSelector(value = selected, onValueChange = onSelect)
    } else {
        DesktopInlineOptionStrip(
            label = stringResource(Res.string.d_remember_prefix, "").trimEnd(':', ' '),
            selected = selected,
            options = rememberTypeDisplayOrder,
            onSelect = onSelect,
            optionLabel = { it.label() },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> DesktopInlineOptionStrip(
    label: String,
    selected: T,
    options: List<T>,
    onSelect: (T) -> Unit,
    optionLabel: @Composable (T) -> String,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(desktopElevatedCardColor())
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(7.dp))
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                Text(
                    text = optionLabel(option),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) Color(0xFF201A0B) else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (isSelected) primaryColor else Color.Transparent)
                        .clickable { onSelect(option) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun DesktopBatchRequestRow(
    req: PendingBunkerRequest,
    approved: Boolean,
    selected: Boolean,
    showDetailsButton: Boolean,
) {
    val details = remember(req) { RequestDetails.of(req) }
    val summary = details?.summary().orEmpty().ifBlank { req.preview }
    val selectedBg = if (selected) primaryColor.copy(alpha = if (isDesktopDark()) 0.1f else 0.14f) else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(selectedBg)
            .drawBehind {
                if (selected) {
                    drawRect(color = orange, topLeft = Offset.Zero, size = Size(3.dp.toPx(), size.height))
                }
            }
            .clickable { UiState.selectedRequestId.value = req.queueKey }
            .padding(start = 14.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = summary.ifBlank { req.type.describe(req.kind, req.encryptedContent) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (req.type in nip44v3SignerTypes) {
                Text(
                    text = stringResource(Res.string.nip44_v3_scope, req.nip44v3Scope.ifEmpty { stringResource(Res.string.nip44_v3_no_scope) }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (showDetailsButton && details != null) {
                Text(
                    text = if (selected) "${stringResource(Res.string.see_details)} (D)" else stringResource(Res.string.see_details),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDesktopDark()) primaryColor else primaryVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { UiState.detailsRequestId.value = req.queueKey }
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
        }
        DesktopItemApprovalToggle(
            approved = approved,
            onApproveChange = { BatchDecisions.setBatchApproved(listOf(req), it) },
        )
    }
}

@Composable
private fun DesktopItemApprovalToggle(
    approved: Boolean,
    onApproveChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 30.dp, height = 26.dp)
                .clip(CircleShape)
                .background(if (approved) primaryColor else Color.Transparent)
                .clickable { onApproveChange(true) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = stringResource(Res.string.approve),
                tint = if (approved) Color(0xFF201A0B) else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
        }
        Box(
            modifier = Modifier
                .size(width = 30.dp, height = 26.dp)
                .clip(CircleShape)
                .background(if (!approved) MaterialTheme.colorScheme.error else Color.Transparent)
                .clickable { onApproveChange(false) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(Res.string.deny),
                tint = if (!approved) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun DesktopBatchDetailsInspector(
    request: PendingBunkerRequest,
    approved: Boolean,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val details = remember(request) { RequestDetails.of(request) }
    val rememberChoices by RequestChoices.rememberChoices.collectAsState()
    val rememberType = rememberChoices[request.queueKey] ?: RememberType.NEVER
    val scroll = rememberScrollState()

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = stringResource(Res.string.d_selected_request_details),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(Res.string.d_hide_details),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(desktopElevatedCardColor())
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .clickable(onClick = onHide)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
            InspectorDecisionBanner(approved = approved, rememberType = rememberType)
            ScrollbarBox(rememberScrollbarAdapter(scroll), Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    if (details != null) {
                        RequestDetailsBody(details)
                    } else {
                        Text(
                            text = request.type.describe(request.kind, request.encryptedContent),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectorDecisionBanner(
    approved: Boolean,
    rememberType: RememberType,
) {
    val bg = if (approved) primaryColor.copy(alpha = 0.16f) else MaterialTheme.colorScheme.errorContainer
    val fg = if (approved) {
        if (isDesktopDark()) primaryColor else Color(0xFF5C3900)
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    val statusText = stringResource(if (approved) Res.string.d_will_approve else Res.string.d_will_deny)
    val rememberText = stringResource(Res.string.d_remember_prefix, rememberType.label())
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$statusText · $rememberText",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopBatchConfirmBar(
    approvedCount: Int,
    deniedCount: Int,
    narrowLayout: Boolean,
) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        if (narrowLayout) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    DesktopSummaryDot(primaryColor, stringResource(Res.string.batch_approved_count, approvedCount))
                    if (deniedCount > 0) {
                        DesktopSummaryDot(MaterialTheme.colorScheme.error, stringResource(Res.string.batch_denied_count, deniedCount))
                    }
                }
                AmberButton(
                    text = "${stringResource(Res.string.confirm)} (${shortcutLabel("↵")})",
                    onClick = { BatchDecisions.confirmBatch() },
                    fillWidth = true,
                )
            }
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                AmberButton(
                    text = "${stringResource(Res.string.confirm)} (${shortcutLabel("↵")})",
                    onClick = { BatchDecisions.confirmBatch() },
                    fillWidth = false,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    DesktopSummaryDot(primaryColor, stringResource(Res.string.batch_approved_count, approvedCount))
                    if (deniedCount > 0) {
                        DesktopSummaryDot(MaterialTheme.colorScheme.error, stringResource(Res.string.batch_denied_count, deniedCount))
                    }
                }
                Text(
                    text = stringResource(Res.string.d_shortcut_hint_batch, shortcutLabel("↵")),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DesktopSummaryDot(
    color: Color,
    text: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
