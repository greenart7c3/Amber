package com.greenart7c3.nostrsigner.ui.components

import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ExpandedFullScreenSearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.search
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimpleSearchBar(
    textFieldState: TextFieldState,
    onSearch: (String) -> Unit,
    searchResults: List<String>,
    modifier: Modifier = Modifier,
) {
    val searchBarState = rememberSearchBarState()
    val scope = rememberCoroutineScope()
    val matchingResults = searchResults.filter { result ->
        result.contains(textFieldState.text, ignoreCase = true)
    }

    fun search() {
        onSearch(textFieldState.text.toString())
        if (searchBarState.currentValue == SearchBarValue.Expanded) {
            scope.launch { searchBarState.animateToCollapsed() }
        }
    }

    KeyboardHiddenEffect { search() }

    val inputField = @Composable {
        SearchBarDefaults.InputField(
            textFieldState = textFieldState,
            searchBarState = searchBarState,
            onSearch = { search() },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(Res.string.search)) },
        )
    }

    Box(
        modifier
            .semantics { isTraversalGroup = true },
    ) {
        SearchBar(
            state = searchBarState,
            inputField = inputField,
        )
        ExpandedFullScreenSearchBar(
            state = searchBarState,
            inputField = inputField,
        ) {
            SearchSuggestions(
                suggestions = matchingResults,
                onPick = { result ->
                    textFieldState.edit { replace(0, length, result) }
                    search()
                },
            )
        }
    }
}

@Composable
private fun KeyboardHiddenEffect(onKeyboardHide: () -> Unit) {
    val view = LocalView.current
    val viewTreeObserver = view.viewTreeObserver
    val currentOnKeyboardHide by rememberUpdatedState(onKeyboardHide)
    DisposableEffect(viewTreeObserver) {
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            val isKeyboardOpen = ViewCompat.getRootWindowInsets(view)
                ?.isVisible(WindowInsetsCompat.Type.ime()) != false
            if (!isKeyboardOpen) {
                currentOnKeyboardHide()
            }
        }

        viewTreeObserver.addOnGlobalLayoutListener(listener)
        onDispose {
            viewTreeObserver.removeOnGlobalLayoutListener(listener)
        }
    }
}

@Composable
private fun SearchSuggestions(
    suggestions: List<String>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier) {
        items(suggestions) { result ->
            ListItem(
                onClick = { onPick(result) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(result)
            }
        }
    }
}

@PreviewsLightDark
@Composable
private fun SimpleSearchBarPreview() {
    AmberPreview {
        SimpleSearchBar(
            textFieldState = TextFieldState("amber"),
            onSearch = {},
            searchResults = emptyList(),
        )
    }
}
