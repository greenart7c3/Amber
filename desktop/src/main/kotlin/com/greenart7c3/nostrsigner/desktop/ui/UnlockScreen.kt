package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.d_failed_update_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_locked_signing_paused
import com.greenart7c3.nostrsigner.commonsui.d_new_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_os_secret_unavailable
import com.greenart7c3.nostrsigner.commonsui.d_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_passphrase_desc
import com.greenart7c3.nostrsigner.commonsui.d_passphrase_never_stored
import com.greenart7c3.nostrsigner.commonsui.d_passphrases_no_match
import com.greenart7c3.nostrsigner.commonsui.d_repeat_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_set_passphrase
import com.greenart7c3.nostrsigner.commonsui.d_theme
import com.greenart7c3.nostrsigner.commonsui.d_unlock
import com.greenart7c3.nostrsigner.commonsui.d_unlocking
import com.greenart7c3.nostrsigner.commonsui.d_use_12_chars
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_corrupt
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_failed
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_key_missing
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_prompt_unlock
import com.greenart7c3.nostrsigner.commonsui.d_windows_hello_upgrade_required
import com.greenart7c3.nostrsigner.commonsui.d_working
import com.greenart7c3.nostrsigner.commonsui.d_wrong_passphrase
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.desktop.core.BuildVariant
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.WindowsHello
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

@Composable
fun UnlockScreen(modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var passphrase by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    val helloEnabled by PassphraseLock.windowsHelloEnabled.collectAsState()
    var helloAvailable by remember { mutableStateOf(false) }

    LaunchedEffect(helloEnabled) {
        helloAvailable = if (helloEnabled && WindowsHello.isSupportedPlatform()) {
            withContext(Dispatchers.IO) { WindowsHello.isAvailable() }
        } else {
            false
        }
    }

    fun submit() {
        if (passphrase.isEmpty() || working) return
        working = true
        error = null
        scope.launch {
            try {
                val failure = unlockWithPassphrase(passphrase)
                if (failure == null) passphrase = "" else error = failure
            } finally {
                working = false
            }
        }
    }

    fun submitWindowsHello() {
        if (working) return
        working = true
        error = null
        scope.launch {
            try {
                when (val result = unlockWithWindowsHelloPrompt()) {
                    HelloUnlockUiResult.Unlocked -> passphrase = ""
                    HelloUnlockUiResult.Canceled -> Unit
                    is HelloUnlockUiResult.Error -> error = result.message
                }
            } finally {
                working = false
            }
        }
    }

    LockScreenScaffold(
        subtitle = stringResource(Res.string.d_locked_signing_paused),
        onEnter = { submit() },
        modifier = modifier,
    ) {
        PassphraseField(
            label = Res.string.d_passphrase,
            value = passphrase,
            onValueChange = { passphrase = it },
            autoFocus = true,
            imeAction = ImeAction.Done,
            onKeyboardAction = ::submit,
        )
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(16.dp))
        UnlockActionButtons(
            working = working,
            canSubmitPassphrase = passphrase.isNotEmpty(),
            showWindowsHello = helloEnabled && helloAvailable,
            onSubmitPassphrase = ::submit,
            onSubmitWindowsHello = ::submitWindowsHello,
        )
    }
}

@Composable
private fun UnlockActionButtons(
    working: Boolean,
    canSubmitPassphrase: Boolean,
    showWindowsHello: Boolean,
    onSubmitPassphrase: () -> Unit,
    onSubmitWindowsHello: () -> Unit,
) {
    AmberButton(
        text = if (working) stringResource(Res.string.d_unlocking) else stringResource(Res.string.d_unlock),
        fillWidth = true,
        enabled = canSubmitPassphrase && !working,
        onClick = onSubmitPassphrase,
    )
    if (showWindowsHello) {
        Spacer(Modifier.height(10.dp))
        AmberOutlinedButton(
            text = stringResource(Res.string.d_windows_hello),
            fillWidth = true,
            enabled = !working,
            onClick = onSubmitWindowsHello,
        )
    }
}

private suspend fun unlockWithPassphrase(passphrase: String): String? = try {
    if (PassphraseLock.unlock(passphrase.toCharArray())) null else getString(Res.string.d_wrong_passphrase)
} catch (e: PassphraseLock.OsSecretUnavailableException) {
    getString(Res.string.d_os_secret_unavailable, e.storeDescription)
}

private sealed interface HelloUnlockUiResult {
    data object Unlocked : HelloUnlockUiResult

    data object Canceled : HelloUnlockUiResult

    data class Error(val message: String) : HelloUnlockUiResult
}

private suspend fun unlockWithWindowsHelloPrompt(): HelloUnlockUiResult {
    val reason = getString(Res.string.d_windows_hello_prompt_unlock)
    return when (withContext(Dispatchers.IO) { PassphraseLock.unlockWithWindowsHello(reason) }) {
        PassphraseLock.UnlockHelloResult.Unlocked -> HelloUnlockUiResult.Unlocked
        PassphraseLock.UnlockHelloResult.Canceled -> HelloUnlockUiResult.Canceled
        PassphraseLock.UnlockHelloResult.KeyMissing ->
            HelloUnlockUiResult.Error(getString(Res.string.d_windows_hello_key_missing))
        PassphraseLock.UnlockHelloResult.BlobCorrupt ->
            HelloUnlockUiResult.Error(getString(Res.string.d_windows_hello_corrupt))
        PassphraseLock.UnlockHelloResult.PassphraseUpgradeRequired ->
            HelloUnlockUiResult.Error(getString(Res.string.d_windows_hello_upgrade_required))
        PassphraseLock.UnlockHelloResult.Unavailable,
        PassphraseLock.UnlockHelloResult.Failed,
        -> HelloUnlockUiResult.Error(getString(Res.string.d_windows_hello_failed))
    }
}

@Composable
fun PassphraseSetupScreen(modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var passphrase by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }

    fun submit() {
        if (working) return
        error = null
        if (passphrase.length < PassphraseLock.MIN_PASSPHRASE_LENGTH) {
            error = getStringBlocking(Res.string.d_use_12_chars)
            return
        }
        if (passphrase != confirm) {
            error = getStringBlocking(Res.string.d_passphrases_no_match)
            return
        }
        working = true
        scope.launch {
            try {
                PassphraseLock.enable(passphrase.toCharArray())
                passphrase = ""
                confirm = ""
            } catch (e: Exception) {
                error = e.message ?: getStringBlocking(Res.string.d_failed_update_passphrase)
            }
            working = false
        }
    }

    LockScreenScaffold(
        subtitle = stringResource(Res.string.d_passphrase_desc),
        onEnter = null,
        modifier = modifier,
    ) {
        PassphraseField(
            label = Res.string.d_new_passphrase,
            value = passphrase,
            onValueChange = { passphrase = it },
            autoFocus = true,
            imeAction = ImeAction.Next,
            onKeyboardAction = { focusManager.moveFocus(FocusDirection.Next) },
        )
        Spacer(Modifier.height(8.dp))
        PassphraseField(
            label = Res.string.d_repeat_passphrase,
            value = confirm,
            onValueChange = { confirm = it },
            imeAction = ImeAction.Done,
            onKeyboardAction = ::submit,
        )
        error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(16.dp))
        AmberButton(
            text = if (working) stringResource(Res.string.d_working) else stringResource(Res.string.d_set_passphrase),
            fillWidth = true,
            enabled = !working,
            onClick = ::submit,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(Res.string.d_passphrase_never_stored),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (isSystemThemeUnknown()) {
            UnknownThemeSetupPicker()
        }
    }
}

@Composable
private fun ColumnScope.UnknownThemeSetupPicker() {
    val settings by SettingsStore.settings.collectAsState()
    Spacer(Modifier.height(16.dp))
    HorizontalDivider()
    Spacer(Modifier.height(12.dp))
    Text(
        stringResource(Res.string.d_theme),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    ThemeSection(settings.darkTheme)
}

private val primaryActionKeys = setOf(Key.Enter, Key.NumPadEnter)

@Composable
private fun LockScreenScaffold(
    subtitle: String,
    onEnter: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT
    val shortWindow = LocalWindowContentSize.current.height < 480.dp
    val scrollState = rememberScrollState()
    val cardColor = if (darkTheme) {
        MaterialTheme.colorScheme.surfaceContainerLow
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    Box(
        modifier
            .fillMaxSize()
            .touchDragScroll(scrollState)
            .verticalScroll(scrollState)
            .padding(if (compact) 12.dp else 24.dp)
            .onPreviewKeyEvent { event ->
                if (onEnter != null && event.type == KeyEventType.KeyUp && event.key in primaryActionKeys) {
                    onEnter()
                    true
                } else {
                    false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            color = cardColor,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(
                Modifier.padding(if (compact) 16.dp else 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LockScreenCardHeader(subtitle = subtitle, shortWindow = shortWindow)
                content()
            }
        }
    }
}

@Composable
private fun ColumnScope.LockScreenCardHeader(
    subtitle: String,
    shortWindow: Boolean,
) {
    Image(
        painter = amberIconPainter(),
        contentDescription = null,
        modifier = Modifier.size(if (shortWindow) 40.dp else 56.dp),
    )
    Spacer(Modifier.height(if (shortWindow) 8.dp else 12.dp))
    Text(
        BuildVariant.appName,
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
    )
    Spacer(Modifier.height(8.dp))
    Text(
        subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(if (shortWindow) 12.dp else 24.dp))
}
