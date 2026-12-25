package com.greenart7c3.nostrsigner.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.save
import com.greenart7c3.nostrsigner.commonsui.sign_policy_basic
import com.greenart7c3.nostrsigner.commonsui.sign_policy_basic_explainer
import com.greenart7c3.nostrsigner.commonsui.sign_policy_manual
import com.greenart7c3.nostrsigner.commonsui.sign_policy_manual_explainer
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.ui.components.AmberButton
import com.greenart7c3.nostrsigner.ui.components.BasicPermissionsDisclosure
import com.greenart7c3.nostrsigner.ui.components.TitleExplainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
fun SignPolicySettingsScreen(
    account: Account,
    navController: NavController,
    modifier: Modifier = Modifier,
) {
    val radioOptions = listOf(
        TitleExplainer(
            title = stringResource(Res.string.sign_policy_basic),
            explainer = stringResource(Res.string.sign_policy_basic_explainer),
        ),
        TitleExplainer(
            title = stringResource(Res.string.sign_policy_manual),
            explainer = stringResource(Res.string.sign_policy_manual_explainer),
        ),
    )
    var selectedOption by remember { mutableIntStateOf(account.signPolicy) }
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScrollbar(scrollState)
                .verticalScroll(scrollState),
        ) {
            radioOptions.forEachIndexed { index, option ->
                SignPolicyOptionRow(
                    option = option,
                    selected = selectedOption == index,
                    onSelect = { selectedOption = index },
                )
                if (index == 0 && selectedOption == 0) {
                    BasicPermissionsDisclosure(
                        modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
                    )
                }
            }
        }

        AmberButton(
            onClick = {
                scope.launch(Dispatchers.IO) {
                    account.signPolicy = selectedOption
                    scope.launch(Dispatchers.Main) {
                        navController.navigateUp()
                    }
                }
            },
            text = stringResource(Res.string.save),
        )
    }
}

@Composable
private fun SignPolicyOptionRow(
    option: TitleExplainer,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .border(
                width = 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.Transparent
                },
                shape = RoundedCornerShape(8.dp),
            )
            .selectable(
                selected = selected,
                onClick = onSelect,
            )
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = onSelect,
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = option.title,
                modifier = Modifier.padding(start = 16.dp),
                style = MaterialTheme.typography.titleLarge,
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
