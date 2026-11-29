package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.refresh_all_profiles
import com.greenart7c3.nostrsigner.commonsui.refreshing_profiles
import com.greenart7c3.nostrsigner.ui.LocalProfileSubscription
import org.jetbrains.compose.resources.stringResource

/** Fetches every account's profile again on click, and spins while that fetch runs. */
@Composable
fun RefreshProfilesButton(
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val refreshing by LocalProfileSubscription.current.isRefreshing.collectAsStateWithLifecycle()
    Box(modifier = modifier.size(48.dp), contentAlignment = Alignment.Center) {
        if (refreshing) {
            val description = stringResource(Res.string.refreshing_profiles)
            CircularProgressIndicator(
                modifier = Modifier
                    .size(24.dp)
                    .semantics { contentDescription = description },
                strokeWidth = 2.dp,
            )
        } else {
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = stringResource(Res.string.refresh_all_profiles),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
