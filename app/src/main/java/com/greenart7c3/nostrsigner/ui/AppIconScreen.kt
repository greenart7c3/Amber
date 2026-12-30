package com.greenart7c3.nostrsigner.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource as androidStringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.AppIconManager
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.app_icon_applied
import com.greenart7c3.nostrsigner.commonsui.app_icon_apply
import com.greenart7c3.nostrsigner.commonsui.app_icon_color
import com.greenart7c3.nostrsigner.commonsui.app_icon_note
import com.greenart7c3.nostrsigner.commonsui.app_icon_style
import com.greenart7c3.nostrsigner.models.AppIconColor
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.models.AppIconStyle
import com.greenart7c3.nostrsigner.service.AppNotificationIconRefresher
import com.greenart7c3.nostrsigner.ui.components.AmberButton
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import com.greenart7c3.nostrsigner.ui.theme.amoledBorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private const val ADAPTIVE_ICON_SAFE_ZONE_SCALE = 1.5f
private const val ICON_CORNER_PERCENT = 24
private const val STYLE_COLUMNS = 2
private const val COLOR_COLUMNS = 3

@Composable
fun AppIconScreen(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val appScope = LocalAppScope.current
    val relayClient = LocalRelayClient.current
    var activeSelection by remember { mutableStateOf<AppIconSelection?>(null) }
    var draftStyleName by rememberSaveable { mutableStateOf<String?>(null) }
    var draftColorName by rememberSaveable { mutableStateOf<String?>(null) }
    var isApplying by remember { mutableStateOf(false) }
    val appLabel = androidStringResource(R.string.app_name)
    val appliedMessage = stringResource(Res.string.app_icon_applied)

    LaunchedEffect(appContext) {
        val current = withContext(Dispatchers.IO) { AppIconManager.currentSelection(appContext) }
        activeSelection = current
        if (draftStyleName == null) draftStyleName = current.style.name
        if (draftColorName == null) draftColorName = current.color.name
    }

    val draftSelection = resolveDraftSelection(draftStyleName, draftColorName, activeSelection)
    val canApply = canApplySelection(activeSelection, draftSelection, isApplying)

    AppIconContent(
        draftSelection = draftSelection,
        appLabel = appLabel,
        canApply = canApply,
        onStyleSelect = { style -> draftStyleName = style.name },
        onColorSelect = { color -> draftColorName = color.name },
        onApply = {
            if (!isApplying) {
                isApplying = true
                appScope.launch(Dispatchers.IO) {
                    try {
                        AppIconManager.applySelection(appContext, draftSelection)
                        AppNotificationIconRefresher.scheduleRefresh(appScope, appContext, relayClient.stats, draftSelection)
                        withContext(Dispatchers.Main) {
                            activeSelection = draftSelection
                            Toast.makeText(appContext, appliedMessage, Toast.LENGTH_SHORT).show()
                        }
                    } finally {
                        withContext(Dispatchers.Main) {
                            isApplying = false
                        }
                    }
                }
            }
        },
        modifier = modifier,
    )
}

private fun resolveDraftSelection(
    styleName: String?,
    colorName: String?,
    fallback: AppIconSelection?,
): AppIconSelection {
    val base = fallback ?: AppIconSelection.DEFAULT
    val style = styleName?.let { runCatching { AppIconStyle.valueOf(it) }.getOrNull() } ?: base.style
    val color = colorName?.let { runCatching { AppIconColor.valueOf(it) }.getOrNull() } ?: base.color
    return AppIconSelection(style = style, color = color)
}

private fun canApplySelection(
    activeSelection: AppIconSelection?,
    draftSelection: AppIconSelection,
    isApplying: Boolean,
): Boolean = activeSelection != null && !isApplying && draftSelection != activeSelection

@Composable
private fun AppIconContent(
    draftSelection: AppIconSelection,
    appLabel: String,
    canApply: Boolean,
    onStyleSelect: (AppIconStyle) -> Unit,
    onColorSelect: (AppIconColor) -> Unit,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        AppIconHeroPreview(
            selection = draftSelection,
            appLabel = appLabel,
        )
        AppIconStyleSection(
            selectedStyle = draftSelection.style,
            selectedColor = draftSelection.color,
            onStyleSelect = onStyleSelect,
        )
        AppIconColorSection(
            selectedColor = draftSelection.color,
            onColorSelect = onColorSelect,
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AmberButton(
                onClick = onApply,
                text = stringResource(Res.string.app_icon_apply),
                enabled = canApply,
            )
            Text(
                text = stringResource(Res.string.app_icon_note),
                style = MaterialTheme.typography.bodySmall,
                color = Color.Gray,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun AppIconHeroPreview(
    selection: AppIconSelection,
    appLabel: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        ),
        border = amoledBorder(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AppIconPreviewBadge(
                selection = selection,
                size = 88.dp,
            )
            Text(
                text = appLabel,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${stringResource(selection.style.labelRes)} · ${stringResource(selection.color.labelRes)}",
                style = MaterialTheme.typography.bodySmall,
                color = Color.Gray,
            )
        }
    }
}

@Composable
private fun AppIconStyleSection(
    selectedStyle: AppIconStyle,
    selectedColor: AppIconColor,
    onStyleSelect: (AppIconStyle) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(Res.string.app_icon_style),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AppIconStyle.entries.chunked(STYLE_COLUMNS).forEach { rowStyles ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rowStyles.forEach { style ->
                        AppIconStyleTile(
                            selection = AppIconSelection(style = style, color = selectedColor),
                            selected = style == selectedStyle,
                            onClick = { onStyleSelect(style) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIconStyleTile(
    selection: AppIconSelection,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    val border = if (selected) {
        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    } else {
        amoledBorder() ?: BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
    }
    Card(
        modifier = modifier
            .clip(shape)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            ),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
            },
        ),
        border = border,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp, horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AppIconPreviewBadge(
                selection = selection,
                size = 56.dp,
            )
            Text(
                text = stringResource(selection.style.labelRes),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AppIconColorSection(
    selectedColor: AppIconColor,
    onColorSelect: (AppIconColor) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(Res.string.app_icon_color),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            ),
            border = amoledBorder(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AppIconColor.entries.chunked(COLOR_COLUMNS).forEach { rowColors ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowColors.forEach { color ->
                            AppIconColorChip(
                                color = color,
                                selected = color == selectedColor,
                                onClick = { onColorSelect(color) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIconColorChip(
    color: AppIconColor,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    val checkTint = if (color == AppIconColor.AMBER) Color.Black else Color.White
    Column(
        modifier = modifier
            .clip(shape)
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(color.swatchColor)
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onBackground
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                    },
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = checkTint,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Text(
            text = stringResource(color.labelRes),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AppIconPreviewBadge(
    selection: AppIconSelection,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(percent = ICON_CORNER_PERCENT)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(selection.previewBackgroundBrush)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(selection.foregroundDrawableRes),
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .scale(ADAPTIVE_ICON_SAFE_ZONE_SCALE),
        )
    }
}

@PreviewsLightDark
@Composable
private fun AppIconContentPreview() {
    AmberPreview {
        AppIconContent(
            draftSelection = AppIconSelection(style = AppIconStyle.DARK, color = AppIconColor.PURPLE),
            appLabel = "Amber",
            canApply = true,
            onStyleSelect = {},
            onColorSelect = {},
            onApply = {},
        )
    }
}
