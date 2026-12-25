package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.commonsui.AmberIcons
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.basicPermissions
import com.greenart7c3.nostrsigner.commonsui.basic_permissions_included
import com.greenart7c3.nostrsigner.commonsui.localizedBasicGrantLabel
import com.greenart7c3.nostrsigner.commonsui.sign_policy_basic
import com.greenart7c3.nostrsigner.commonsui.sign_policy_basic_explainer
import com.greenart7c3.nostrsigner.commonsui.sign_policy_fully
import com.greenart7c3.nostrsigner.commonsui.sign_policy_fully_explainer
import com.greenart7c3.nostrsigner.commonsui.sign_policy_manual_new_app
import com.greenart7c3.nostrsigner.commonsui.sign_policy_manual_new_app_explainer
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import org.jetbrains.compose.resources.stringResource

@Composable
fun ChooseSignPolicy(
    selectedOption: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val radioOptions = listOf(
        TitleExplainer(
            title = stringResource(Res.string.sign_policy_basic),
            explainer = stringResource(Res.string.sign_policy_basic_explainer),
        ),
        TitleExplainer(
            title = stringResource(Res.string.sign_policy_manual_new_app),
            explainer = stringResource(Res.string.sign_policy_manual_new_app_explainer),
        ),
        TitleExplainer(
            title = stringResource(Res.string.sign_policy_fully),
            explainer = stringResource(Res.string.sign_policy_fully_explainer),
        ),
    )
    Column(modifier) {
        radioOptions.forEachIndexed { index, option ->
            SignPolicyOption(
                option = option,
                selected = selectedOption == index,
                onSelect = { onSelect(index) },
            )
            if (index == 0 && selectedOption == 0) {
                BasicPermissionsDisclosure(
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                )
            }
        }
    }
}

@Composable
internal fun BasicPermissionsDisclosure(
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(8.dp),
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.basic_permissions_included, basicPermissions.size),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Icon(
                imageVector = if (expanded) AmberIcons.Outlined.ExpandLess else AmberIcons.Outlined.ExpandMore,
                contentDescription = null,
            )
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                basicPermissions.forEach { permission ->
                    Text(
                        text = "• ${permission.localizedBasicGrantLabel()}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SignPolicyOption(
    option: TitleExplainer,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                color = if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                } else {
                    Color.Transparent
                },
                shape = RoundedCornerShape(10.dp),
            )
            .border(
                width = 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                } else {
                    Color.Transparent
                },
                shape = RoundedCornerShape(10.dp),
            )
            .selectable(
                selected = selected,
                onClick = onSelect,
            )
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Icon(
                Icons.Default.Check,
                contentDescription = null,
                tint = Color(0xFF1D8802),
            )
        } else {
            RadioButton(
                selected = false,
                onClick = onSelect,
            )
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = option.title,
                modifier = Modifier.padding(start = 16.dp),
                fontWeight = FontWeight.Medium,
            )
            option.explainer?.let {
                Text(
                    text = it,
                    modifier = Modifier.padding(start = 16.dp),
                )
            }
        }
    }
}

@PreviewsLightDark
@Composable
private fun ChooseSignPolicyPreview() {
    AmberPreview {
        Column(Modifier.padding(8.dp)) {
            ChooseSignPolicy(
                selectedOption = 1,
                onSelect = {},
            )
        }
    }
}
