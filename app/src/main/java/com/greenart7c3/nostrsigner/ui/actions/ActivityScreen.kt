package com.greenart7c3.nostrsigner.ui.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.error_loading_data
import com.greenart7c3.nostrsigner.commonsui.loading
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.commonsui.supportedKindNumbers
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.ui.ActivityEntry
import com.greenart7c3.nostrsigner.ui.ActivityFilter
import com.greenart7c3.nostrsigner.ui.ActivityFilterRow
import com.greenart7c3.nostrsigner.ui.ActivityRow
import com.greenart7c3.nostrsigner.ui.ActivityViewModel
import com.greenart7c3.nostrsigner.ui.LocalAccountRepository
import com.greenart7c3.nostrsigner.ui.components.ActivityStatsCard
import com.greenart7c3.nostrsigner.ui.components.SimpleSearchBar
import org.jetbrains.compose.resources.stringResource

@Composable
fun ActivityScreen(
    paddingValues: PaddingValues,
    topPadding: Dp,
    account: Account,
    key: String,
    modifier: Modifier = Modifier,
    viewModel: ActivityViewModel = viewModel(factory = ActivityViewModel.factory(LocalAccountRepository.current)),
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var filter by rememberSaveable(account.npub, key) { mutableStateOf(ActivityFilter.ALL) }

    val history = remember(searchQuery, filter) { viewModel.history(account.npub, key, searchQuery, filter) }
    val lazyPagingItems = history.collectAsLazyPagingItems()

    val textFieldState by remember { mutableStateOf(TextFieldState(initialText = searchQuery)) }
    val searchResults = remember(context) { supportedKindNumbers.map { it.localizedBlocking(true) } }
    val start = paddingValues.calculateLeftPadding(LayoutDirection.Ltr)
    val end = paddingValues.calculateRightPadding(LayoutDirection.Ltr)

    Column(
        modifier = modifier.padding(top = topPadding),
    ) {
        ActivityStatsCard(
            account = account,
            pkKey = key,
            modifier = Modifier
                .padding(start = start, end = end, top = 8.dp, bottom = 4.dp)
                .fillMaxWidth(),
        )
        ActivityFilterRow(
            selected = filter,
            onSelect = { filter = it },
            modifier = Modifier
                .padding(start = start, end = end, bottom = 4.dp)
                .fillMaxWidth(),
        )
        SimpleSearchBar(
            modifier = Modifier
                .padding(start = start, end = end)
                .fillMaxWidth(),
            textFieldState = textFieldState,
            onSearch = {
                searchQuery = it
            },
            searchResults = searchResults,
        )
        ActivityList(
            activities = lazyPagingItems,
            account = account,
            resolveAppName = { appKey -> viewModel.appName(account.npub, appKey) },
            contentPadding = PaddingValues(start = start, end = end, bottom = paddingValues.calculateBottomPadding()),
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Suppress("NoComments")
@Composable
private fun ActivityList(
    activities: LazyPagingItems<ActivityEntry>,
    account: Account,
    resolveAppName: suspend (String) -> String?,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = contentPadding,
    ) {
        // Room Paging LIMIT/OFFSET pages can overlap transiently; positional keys avoid duplicate-key crashes.
        items(
            count = activities.itemCount,
        ) { index ->
            val activity = activities[index]
            activity?.let {
                ActivityRow(
                    activity = activity,
                    account = account,
                    resolveAppName = resolveAppName,
                )
            }
        }

        when (activities.loadState.refresh) {
            is LoadState.Loading -> item {
                AmberLog.d("ActivitiesScreen", "Loading...")
                Text(stringResource(Res.string.loading), Modifier.padding(16.dp))
            }
            is LoadState.Error -> item {
                AmberLog.d("ActivitiesScreen", "Error loading data")
                Text(stringResource(Res.string.error_loading_data), Modifier.padding(16.dp))
            }
            is LoadState.NotLoading -> { }
        }
    }
}
