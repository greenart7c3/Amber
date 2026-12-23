package com.greenart7c3.nostrsigner.ui

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.allow
import com.greenart7c3.nostrsigner.commonsui.cancel
import com.greenart7c3.nostrsigner.commonsui.local_network_permission_message
import com.greenart7c3.nostrsigner.commonsui.local_network_permission_required
import com.greenart7c3.nostrsigner.commonsui.local_network_permission_required_message
import com.greenart7c3.nostrsigner.commonsui.local_network_permission_title
import com.greenart7c3.nostrsigner.commonsui.settings
import com.greenart7c3.nostrsigner.service.LocalNetworkAccess
import com.greenart7c3.nostrsigner.service.LocalNetworkPermissionRequest
import com.greenart7c3.nostrsigner.service.hasLocalNetworkPermission
import com.greenart7c3.nostrsigner.ui.theme.amoledBorder
import com.greenart7c3.nostrsigner.ui.theme.outlineIfAny
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
fun LocalNetworkPermissionPrompt() {
    if (BuildFlavorChecker.isOfflineFlavor()) return
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
    LocalNetworkPermissionHost()
}

@Stable
internal class LocalNetworkPromptState {
    var launchedRequest by mutableStateOf<LocalNetworkPermissionRequest?>(null)
    var pendingHost by mutableStateOf<String?>(null)
    var deniedHost by mutableStateOf<String?>(null)
    var openedSettings by mutableStateOf(false)

    fun clearPending() {
        launchedRequest = null
        pendingHost = null
    }

    fun onGrant() {
        deniedHost = null
        openedSettings = false
    }

    fun onOpenSettings() {
        deniedHost = null
        openedSettings = true
    }

    fun launchInteractive(
        request: LocalNetworkPermissionRequest,
        launcher: ManagedActivityResultLauncher<String, Boolean>,
    ) {
        launchedRequest = request
        pendingHost = request.host
        deniedHost = null
        if (!launcher.tryLaunchLocalNetworkPermission()) {
            LocalNetworkAccess.completeInteractive(request, granted = false)
            LocalNetworkAccess.dismissPassivePrompt()
            clearPending()
            deniedHost = request.host
        }
    }

    fun launchPassive(
        host: String,
        launcher: ManagedActivityResultLauncher<String, Boolean>,
    ) {
        LocalNetworkAccess.dismissPassivePrompt()
        pendingHost = host
        if (!launcher.tryLaunchLocalNetworkPermission()) {
            pendingHost = null
            deniedHost = host
        }
    }
}

@RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
@Composable
private fun LocalNetworkPermissionHost() {
    val context = LocalContext.current
    val relayClient = LocalRelayClient.current
    val appScope = LocalAppScope.current
    val interactiveRequest by LocalNetworkAccess.interactiveRequest.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val blockedHosts by LocalNetworkAccess.blockedHosts.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val passiveDismissed by LocalNetworkAccess.passivePromptDismissed.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
    val state = remember { LocalNetworkPromptState() }

    val onGrant: () -> Unit = {
        state.onGrant()
        LocalNetworkAccess.clearBlockedHosts()
        appScope.launch { relayClient.resetRelayConnections("local_network_permission_granted") }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val active = state.launchedRequest
        val host = active?.host ?: state.pendingHost
        state.clearPending()
        if (active != null) LocalNetworkAccess.completeInteractive(active, granted)
        if (granted) {
            onGrant()
        } else {
            LocalNetworkAccess.dismissPassivePrompt()
            state.deniedHost = host
        }
    }

    LaunchInteractiveLocalNetworkRequest(interactiveRequest, state, launcher)
    RecoverLocalNetworkOnResume(
        context = context,
        shouldRecover = { state.openedSettings || state.deniedHost != null || blockedHosts.isNotEmpty() },
        onRecover = onGrant,
        onResumeWithoutGrant = { state.openedSettings = false },
    )
    LocalNetworkPermissionDialogs(
        deniedHost = state.deniedHost,
        passiveHost = blockedHosts.firstOrNull()?.takeIf { interactiveRequest == null && !passiveDismissed },
        onOpenSettings = {
            state.onOpenSettings()
            runCatching { context.startActivity(appDetailsSettingsIntent(context.packageName)) }
        },
        onCancelSettings = { state.deniedHost = null },
        onAllowPassive = { host -> state.launchPassive(host, launcher) },
        onDismissPassive = LocalNetworkAccess::dismissPassivePrompt,
    )
}

@Composable
private fun LaunchInteractiveLocalNetworkRequest(
    interactiveRequest: LocalNetworkPermissionRequest?,
    state: LocalNetworkPromptState,
    launcher: ManagedActivityResultLauncher<String, Boolean>,
) {
    DisposableEffect(Unit) {
        onDispose {
            state.launchedRequest?.let { LocalNetworkAccess.completeInteractive(it, granted = false) }
        }
    }

    LaunchedEffect(interactiveRequest) {
        val request = interactiveRequest ?: return@LaunchedEffect
        if (state.launchedRequest === request) return@LaunchedEffect
        state.launchInteractive(request, launcher)
    }
}

@Composable
private fun LocalNetworkPermissionDialogs(
    deniedHost: String?,
    passiveHost: String?,
    onOpenSettings: () -> Unit,
    onCancelSettings: () -> Unit,
    onAllowPassive: (String) -> Unit,
    onDismissPassive: () -> Unit,
) {
    if (deniedHost != null) {
        LocalNetworkDeniedDialog(
            host = deniedHost,
            onOpenSettings = onOpenSettings,
            onDismiss = onCancelSettings,
        )
    } else if (passiveHost != null) {
        LocalNetworkRationaleDialog(
            host = passiveHost,
            onAllow = { onAllowPassive(passiveHost) },
            onDismiss = onDismissPassive,
        )
    }
}

@Composable
private fun RecoverLocalNetworkOnResume(
    context: Context,
    shouldRecover: () -> Boolean,
    onRecover: () -> Unit,
    onResumeWithoutGrant: () -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentShouldRecover by rememberUpdatedState(shouldRecover)
    val currentOnRecover by rememberUpdatedState(onRecover)
    val currentOnResumeWithoutGrant by rememberUpdatedState(onResumeWithoutGrant)
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (currentShouldRecover() && hasLocalNetworkPermission(context)) {
                    currentOnRecover()
                } else {
                    currentOnResumeWithoutGrant()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

private fun ManagedActivityResultLauncher<String, Boolean>.tryLaunchLocalNetworkPermission(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return false
    return runCatching { launch(Manifest.permission.ACCESS_LOCAL_NETWORK) }.isSuccess
}

@Composable
private fun LocalNetworkRationaleDialog(
    host: String,
    onAllow: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        modifier = Modifier.outlineIfAny(amoledBorder(), AlertDialogDefaults.shape),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.local_network_permission_title)) },
        text = { Text(stringResource(Res.string.local_network_permission_message, host)) },
        confirmButton = {
            TextButton(onClick = onAllow) {
                Text(stringResource(Res.string.allow))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

@Composable
private fun LocalNetworkDeniedDialog(
    host: String,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        modifier = Modifier.outlineIfAny(amoledBorder(), AlertDialogDefaults.shape),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.local_network_permission_required)) },
        text = { Text(stringResource(Res.string.local_network_permission_required_message, host)) },
        confirmButton = {
            TextButton(onClick = onOpenSettings) {
                Text(stringResource(Res.string.settings))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}
