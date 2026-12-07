package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.SubcomposeAsyncImage
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.account_picture
import com.greenart7c3.nostrsigner.commonsui.approve
import com.greenart7c3.nostrsigner.commonsui.batch_approve_all
import com.greenart7c3.nostrsigner.commonsui.batch_approved_count
import com.greenart7c3.nostrsigner.commonsui.batch_blocked_count
import com.greenart7c3.nostrsigner.commonsui.batch_denied_count
import com.greenart7c3.nostrsigner.commonsui.batch_deny_all
import com.greenart7c3.nostrsigner.commonsui.batch_requests_count
import com.greenart7c3.nostrsigner.commonsui.confirm
import com.greenart7c3.nostrsigner.commonsui.d_remember_prefix
import com.greenart7c3.nostrsigner.commonsui.deny
import com.greenart7c3.nostrsigner.commonsui.encryption_scope
import com.greenart7c3.nostrsigner.commonsui.for_all_kinds
import com.greenart7c3.nostrsigner.commonsui.for_all_methods
import com.greenart7c3.nostrsigner.commonsui.for_all_relays
import com.greenart7c3.nostrsigner.commonsui.for_this_kind_only
import com.greenart7c3.nostrsigner.commonsui.for_this_method_only
import com.greenart7c3.nostrsigner.commonsui.for_this_relay_only
import com.greenart7c3.nostrsigner.commonsui.relay_auth_scope
import com.greenart7c3.nostrsigner.commonsui.remember_my_choice_for
import com.greenart7c3.nostrsigner.commonsui.several_apps_are_requiring_some_permissions_please_review_them
import com.greenart7c3.nostrsigner.commonsui.signing_as
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.service.toShortenHex
import com.greenart7c3.nostrsigner.ui.RememberType
import com.greenart7c3.nostrsigner.ui.rememberTypeDisplayOrder
import com.greenart7c3.nostrsigner.ui.theme.amoledBorder
import com.greenart7c3.nostrsigner.ui.theme.isAmberDarkTheme
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

enum class GroupApprovalState {
    ALL_APPROVED,
    PARTIAL,
    ALL_DENIED,
}

fun groupApprovalState(approvedCount: Int, totalCount: Int): GroupApprovalState = when {
    totalCount <= 0 || approvedCount <= 0 -> GroupApprovalState.ALL_DENIED
    approvedCount >= totalCount -> GroupApprovalState.ALL_APPROVED
    else -> GroupApprovalState.PARTIAL
}

data class BatchDecisionCounts(
    val approved: Int,
    val denied: Int,
    val blocked: Int,
)

data class BatchGroupHeaderInfo(
    val label: String,
    val approvedCount: Int,
    val totalCount: Int,
    val collapsible: Boolean,
    val expanded: Boolean,
)

data class BatchGroupOptions(
    val groupKey: RequestGroupKey,
    val rememberType: RememberType,
    val onRememberTypeChange: (RememberType) -> Unit,
    val relayAuthScope: RelayAuthScope,
    val onRelayAuthScopeChange: (RelayAuthScope) -> Unit,
    val decryptTypeScope: DecryptTypeScope,
    val onDecryptTypeScopeChange: (DecryptTypeScope) -> Unit,
)

private data class BatchGroupHeaderState(
    val label: String,
    val approvedCount: Int,
    val totalCount: Int,
    val state: GroupApprovalState,
    val collapsible: Boolean,
    val expanded: Boolean,
    val collapsedSummary: String?,
)

@Composable
fun BatchContextHeader(
    appName: String,
    requestCount: Int,
    signingAccount: Account?,
    onApproveAll: () -> Unit,
    onDenyAll: () -> Unit,
    modifier: Modifier = Modifier,
    iconUrl: String? = null,
    packageName: String? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = batchElevatedCardColor(),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AppAvatar(
                    iconUrl = iconUrl,
                    packageName = packageName,
                    name = appName,
                    size = 38.dp,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = appName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = pluralStringResource(Res.plurals.batch_requests_count, requestCount, requestCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                BatchBulkActions(onApproveAll = onApproveAll, onDenyAll = onDenyAll)
            }
            signingAccount?.let { account ->
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )
                CompactSigningAsRow(account)
            }
        }
    }
}

@Composable
fun BatchMultiAppHeader(
    appCount: Int,
    requestCount: Int,
    signingAccount: Account?,
    onApproveAll: () -> Unit,
    onDenyAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = pluralStringResource(
                        Res.plurals.several_apps_are_requiring_some_permissions_please_review_them,
                        appCount,
                        appCount,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = pluralStringResource(Res.plurals.batch_requests_count, requestCount, requestCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            BatchBulkActions(onApproveAll = onApproveAll, onDenyAll = onDenyAll)
        }
        signingAccount?.let { account ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = batchElevatedCardColor(),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    CompactSigningAsRow(account)
                }
            }
        }
    }
}

@Composable
private fun BatchBulkActions(
    onApproveAll: () -> Unit,
    onDenyAll: () -> Unit,
) {
    val dark = isAmberDarkTheme()
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(Res.string.batch_approve_all),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (dark) MaterialTheme.colorScheme.primary else Color(0xFF7A4900),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                .clickable(onClick = onApproveAll)
                .padding(horizontal = 9.dp, vertical = 6.dp),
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
                .padding(horizontal = 9.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun CompactSigningAsRow(account: Account) {
    ProfileSubscriptionEffect(account)
    val name by account.name.collectAsStateWithLifecycle()
    val shortNpub = account.npub.toShortenHex()
    val prefix = stringResource(Res.string.signing_as)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CompactAccountAvatar(account, size = 24.dp)
        Text(
            text = buildAnnotatedString {
                append("$prefix ")
                if (name.isNotBlank()) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)) {
                        append(name)
                    }
                    append(" · $shortNpub")
                } else {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)) {
                        append(shortNpub)
                    }
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun BatchAccountChip(
    account: Account,
    modifier: Modifier = Modifier,
) {
    ProfileSubscriptionEffect(account)
    val name by account.name.collectAsStateWithLifecycle()
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(start = 4.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CompactAccountAvatar(account, size = 16.dp)
        Text(
            text = name.ifBlank { account.npub.toShortenHex() },
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompactAccountAvatar(
    account: Account,
    size: Dp,
) {
    val profileUrl by account.picture.collectAsStateWithLifecycle()
    val description = stringResource(Res.string.account_picture)
    val sizeMod = Modifier.size(size)
    if (profileUrl.isNotBlank() && !BuildFlavorChecker.isOfflineFlavor()) {
        SubcomposeAsyncImage(
            model = profileUrl,
            contentDescription = description,
            modifier = sizeMod.clip(CircleShape),
            error = { AccountPlaceholderIcon(account, description, sizeMod, borderWidth = 1.5.dp) },
        )
    } else {
        AccountPlaceholderIcon(account, description, sizeMod, borderWidth = 1.5.dp)
    }
}

@Composable
fun BatchGroupCard(
    header: BatchGroupHeaderInfo,
    options: BatchGroupOptions,
    onApproveChange: (Boolean) -> Unit,
    onExpandToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = groupApprovalState(header.approvedCount, header.totalCount)
    val border = amoledBorder() ?: BorderStroke(
        width = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (header.expanded) 0.75f else 0.45f),
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (header.expanded) batchElevatedCardColor() else MaterialTheme.colorScheme.surfaceContainerLow,
        border = border,
    ) {
        Column(Modifier.fillMaxWidth()) {
            BatchGroupHeaderRow(
                header = BatchGroupHeaderState(
                    label = header.label,
                    approvedCount = header.approvedCount,
                    totalCount = header.totalCount,
                    state = state,
                    collapsible = header.collapsible,
                    expanded = header.expanded,
                    collapsedSummary = if (!header.expanded && options.groupKey.hasGroupOptions()) {
                        collapsedOptionsSummary(options)
                    } else {
                        null
                    },
                ),
                onApproveChange = onApproveChange,
                onExpandToggle = onExpandToggle,
            )
            if (header.expanded) {
                if (options.groupKey.hasGroupOptions()) {
                    BatchGroupOptionsStrip(options)
                }
                content()
            }
        }
    }
}

@Composable
private fun BatchGroupHeaderRow(
    header: BatchGroupHeaderState,
    onApproveChange: (Boolean) -> Unit,
    onExpandToggle: () -> Unit,
) {
    val rotation by animateFloatAsState(
        targetValue = if (header.expanded) 180f else 0f,
        label = "batch group chevron rotation",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (header.collapsible) Modifier.clickable(onClick = onExpandToggle) else Modifier)
            .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = header.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                BatchCountPill(approvedCount = header.approvedCount, totalCount = header.totalCount, state = header.state)
            }
            if (header.collapsedSummary != null) {
                Text(
                    text = header.collapsedSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        CompactApproveDenyToggle(state = header.state, onApproveChange = onApproveChange)
        if (header.collapsible) {
            Icon(
                imageVector = Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp).rotate(rotation),
            )
        }
    }
}

@Composable
private fun BatchCountPill(
    approvedCount: Int,
    totalCount: Int,
    state: GroupApprovalState,
) {
    val dark = isAmberDarkTheme()
    val containerColor = when (state) {
        GroupApprovalState.ALL_DENIED -> MaterialTheme.colorScheme.errorContainer
        GroupApprovalState.ALL_APPROVED, GroupApprovalState.PARTIAL -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    }
    val textColor = when (state) {
        GroupApprovalState.ALL_DENIED -> MaterialTheme.colorScheme.onErrorContainer
        GroupApprovalState.ALL_APPROVED, GroupApprovalState.PARTIAL -> if (dark) MaterialTheme.colorScheme.primary else Color(0xFF6B4100)
    }
    val borderMod = if (state == GroupApprovalState.PARTIAL) {
        Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(999.dp))
    } else {
        Modifier
    }
    Text(
        text = "$approvedCount/$totalCount",
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = textColor,
        modifier = borderMod
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun CompactApproveDenyToggle(
    state: GroupApprovalState,
    onApproveChange: (Boolean) -> Unit,
) {
    val dark = isAmberDarkTheme()
    val approveBg = when (state) {
        GroupApprovalState.ALL_APPROVED -> MaterialTheme.colorScheme.primary
        GroupApprovalState.PARTIAL -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
        GroupApprovalState.ALL_DENIED -> Color.Transparent
    }
    val approveText = when (state) {
        GroupApprovalState.ALL_APPROVED -> Color.Black
        GroupApprovalState.PARTIAL -> if (dark) MaterialTheme.colorScheme.primary else Color(0xFF5C3900)
        GroupApprovalState.ALL_DENIED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val denyBg = if (state == GroupApprovalState.ALL_DENIED) MaterialTheme.colorScheme.error else Color.Transparent
    val denyText = if (state == GroupApprovalState.ALL_DENIED) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(2.dp),
    ) {
        Text(
            text = stringResource(Res.string.approve),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (state != GroupApprovalState.ALL_DENIED) FontWeight.SemiBold else FontWeight.Medium,
            color = approveText,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(approveBg)
                .clickable { onApproveChange(true) }
                .padding(horizontal = 9.dp, vertical = 5.dp),
        )
        Text(
            text = stringResource(Res.string.deny),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (state == GroupApprovalState.ALL_DENIED) FontWeight.SemiBold else FontWeight.Medium,
            color = denyText,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(denyBg)
                .clickable { onApproveChange(false) }
                .padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun collapsedOptionsSummary(options: BatchGroupOptions): String {
    val rememberLabel = stringResource(
        Res.string.d_remember_prefix,
        stringResource(options.rememberType.shortResourceId),
    )
    val scopeRes = scopeSummaryResource(options.groupKey, options.relayAuthScope, options.decryptTypeScope)
    return if (scopeRes != null) "${stringResource(scopeRes)} · $rememberLabel" else rememberLabel
}

@Composable
private fun BatchGroupOptionsStrip(options: BatchGroupOptions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BatchScopeRow(options)
        CompactOptionGroup(
            label = stringResource(Res.string.remember_my_choice_for),
            selected = options.rememberType,
            options = rememberTypeDisplayOrder,
            onSelect = options.onRememberTypeChange,
            optionLabel = { stringResource(it.shortResourceId) },
        )
    }
}

@Composable
private fun BatchScopeRow(options: BatchGroupOptions) {
    when (options.groupKey.scopeKind()) {
        RequestGroupScopeKind.RELAY_AUTH -> CompactOptionGroup(
            label = stringResource(Res.string.relay_auth_scope),
            selected = options.relayAuthScope,
            options = RelayAuthScope.entries,
            onSelect = options.onRelayAuthScopeChange,
            optionLabel = { stringResource(if (it == RelayAuthScope.SPECIFIC) Res.string.for_this_relay_only else Res.string.for_all_relays) },
        )
        RequestGroupScopeKind.ENCRYPTION_METHOD -> CompactOptionGroup(
            label = stringResource(Res.string.encryption_scope),
            selected = options.decryptTypeScope,
            options = DecryptTypeScope.entries,
            onSelect = options.onDecryptTypeScopeChange,
            optionLabel = { stringResource(if (it == DecryptTypeScope.SPECIFIC) Res.string.for_this_method_only else Res.string.for_all_methods) },
        )
        RequestGroupScopeKind.NIP44_V3_KIND -> if (options.groupKey.kind != null) {
            CompactOptionGroup(
                label = stringResource(Res.string.encryption_scope),
                selected = options.decryptTypeScope,
                options = DecryptTypeScope.entries,
                onSelect = options.onDecryptTypeScopeChange,
                optionLabel = { stringResource(if (it == DecryptTypeScope.SPECIFIC) Res.string.for_this_kind_only else Res.string.for_all_kinds) },
            )
        }
        RequestGroupScopeKind.NONE -> Unit
    }
}

@Composable
private fun <T> CompactOptionGroup(
    label: String,
    selected: T,
    options: List<T>,
    onSelect: (T) -> Unit,
    optionLabel: @Composable (T) -> String,
) {
    val scrollState = rememberScrollState()
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(batchElevatedCardColor())
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                .horizontalScroll(scrollState)
                .padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                Text(
                    text = optionLabel(option),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) Color.Black else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .clickable { onSelect(option) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
fun CompactItemApprovalToggle(
    blockedByAuthWhitelist: Boolean,
    approved: Boolean,
    onApproveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (blockedByAuthWhitelist) {
        BlockedItemBadge(modifier)
        return
    }
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(2.dp),
    ) {
        ToggleIconButton(
            selected = approved,
            selectedBackground = MaterialTheme.colorScheme.primary,
            selectedContentColor = Color.Black,
            icon = Icons.Default.Check,
            contentDescription = stringResource(Res.string.approve),
            onClick = { onApproveChange(true) },
        )
        ToggleIconButton(
            selected = !approved,
            selectedBackground = MaterialTheme.colorScheme.error,
            selectedContentColor = MaterialTheme.colorScheme.onError,
            icon = Icons.Default.Close,
            contentDescription = stringResource(Res.string.deny),
            onClick = { onApproveChange(false) },
        )
    }
}

@Composable
private fun BlockedItemBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.errorContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Block,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun ToggleIconButton(
    selected: Boolean,
    selectedBackground: Color,
    selectedContentColor: Color,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(width = 32.dp, height = 28.dp)
            .clip(CircleShape)
            .background(if (selected) selectedBackground else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) selectedContentColor else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
fun BatchConfirmFooter(
    counts: BatchDecisionCounts,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        Spacer(Modifier.height(8.dp))
        BatchDecisionSummaryRow(counts)
        Spacer(Modifier.height(4.dp))
        AmberButton(
            modifier = Modifier.fillMaxWidth(),
            text = stringResource(Res.string.confirm),
            onClick = onConfirm,
        )
    }
}

@Composable
private fun BatchDecisionSummaryRow(counts: BatchDecisionCounts) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SummaryDotLabel(
            color = MaterialTheme.colorScheme.primary,
            text = stringResource(Res.string.batch_approved_count, counts.approved),
        )
        if (counts.denied > 0) {
            SummaryDotLabel(
                color = MaterialTheme.colorScheme.error,
                text = stringResource(Res.string.batch_denied_count, counts.denied),
            )
        }
        if (counts.blocked > 0) {
            SummaryDotLabel(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                text = stringResource(Res.string.batch_blocked_count, counts.blocked),
            )
        }
    }
}

@Composable
private fun SummaryDotLabel(
    color: Color,
    text: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun batchElevatedCardColor(): Color = if (isAmberDarkTheme()) {
    MaterialTheme.colorScheme.surfaceContainerLow
} else {
    MaterialTheme.colorScheme.surfaceContainerLowest
}

@Composable
fun BatchAppSectionHeader(
    name: String,
    iconUrl: String,
    count: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 2.dp),
    ) {
        AppAvatar(
            iconUrl = iconUrl,
            name = name,
            size = 28.dp,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "($count)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

fun scopeSummaryResource(
    groupKey: RequestGroupKey,
    relayAuthScope: RelayAuthScope,
    decryptTypeScope: DecryptTypeScope,
): StringResource? = when (groupKey.scopeKind()) {
    RequestGroupScopeKind.RELAY_AUTH -> if (relayAuthScope == RelayAuthScope.SPECIFIC) Res.string.for_this_relay_only else Res.string.for_all_relays
    RequestGroupScopeKind.ENCRYPTION_METHOD -> if (decryptTypeScope == DecryptTypeScope.SPECIFIC) Res.string.for_this_method_only else Res.string.for_all_methods
    RequestGroupScopeKind.NIP44_V3_KIND -> if (groupKey.kind != null) {
        if (decryptTypeScope == DecryptTypeScope.SPECIFIC) Res.string.for_this_kind_only else Res.string.for_all_kinds
    } else {
        null
    }
    RequestGroupScopeKind.NONE -> null
}
