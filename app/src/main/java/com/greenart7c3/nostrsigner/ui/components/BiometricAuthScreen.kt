package com.greenart7c3.nostrsigner.ui.components

import android.app.Activity
import android.app.Activity.RESULT_OK
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.LockSettings
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.authenticate
import com.greenart7c3.nostrsigner.commonsui.biometric_authentication_failed
import com.greenart7c3.nostrsigner.commonsui.enter_pin
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.pin_does_not_match
import com.greenart7c3.nostrsigner.commonsui.pin_locked_try_again
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.service.AppLockManager
import com.greenart7c3.nostrsigner.service.Biometrics
import com.greenart7c3.nostrsigner.service.LockState
import com.greenart7c3.nostrsigner.service.PinAttemptTracker
import com.greenart7c3.nostrsigner.service.PinVerifyResult
import com.greenart7c3.nostrsigner.ui.LocalAppLock
import com.greenart7c3.nostrsigner.ui.LocalAppScope
import com.greenart7c3.nostrsigner.ui.LocalSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun LockOverlayDialog(
    lockState: LockState,
    modifier: Modifier = Modifier,
) {
    val activity = LocalActivity.current
    Dialog(
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
        onDismissRequest = {
            activity?.finishAndRemoveTask()
        },
    ) {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            BiometricAuthScreen(lockState = lockState)
        }
    }
}

@Composable
fun BiometricAuthScreen(
    lockState: LockState,
    modifier: Modifier = Modifier,
) {
    val settingsStore = LocalSettingsStore.current
    val appLock = LocalAppLock.current
    val appScope = LocalAppScope.current
    val activity = LocalActivity.current
    val context = LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var showPinInput by remember { mutableStateOf(settingsStore.settings.usePin) }
    var promptedEpoch by remember { mutableLongStateOf(-1L) }

    val keyguardLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result: ActivityResult ->
            if (result.resultCode == RESULT_OK) {
                recordAuthentication(settingsStore, context)
                appLock.endSystemAuth(authenticated = true)
            } else {
                appLock.endSystemAuth(authenticated = false)
                finishWithToast(activity, appScope, context) { getStringBlocking(Res.string.biometric_authentication_failed) }
            }
        }

    LaunchedEffect(lockState.isLocked, lockState.lockEpoch, lifecycleState) {
        if (!lockState.isLocked || !lifecycleState.isAtLeast(Lifecycle.State.RESUMED) || promptedEpoch == lockState.lockEpoch) {
            return@LaunchedEffect
        }
        promptedEpoch = lockState.lockEpoch
        val settings = settingsStore.settings
        if (!AppLockManager.isLockEnabled(settings)) {
            appLock.syncWithSettings()
            return@LaunchedEffect
        }
        showPinInput = settings.usePin
        if (!settings.usePin) {
            launchBiometricPrompt(context, keyguardLauncher, settingsStore, appLock, activity, appScope)
        }
    }

    if (showPinInput) {
        Box(modifier.fillMaxSize().padding(40.dp)) {
            VerifiedPinInput(
                onVerify = {
                    recordAuthentication(settingsStore, context)
                    appLock.recordUnlock()
                },
                secureActivityWindow = false,
            )
        }
    } else {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

private fun launchBiometricPrompt(
    context: Context,
    keyguardLauncher: ManagedActivityResultLauncher<Intent, ActivityResult>,
    settingsStore: SettingsStore,
    appLock: AppLockManager,
    activity: Activity?,
    appScope: CoroutineScope,
) {
    Biometrics.authenticate(
        title = getStringBlocking(Res.string.authenticate),
        context = context,
        keyguardLauncher = keyguardLauncher,
        onApproved = {
            recordAuthentication(settingsStore, context)
            appLock.recordUnlock()
        },
        onError = { _, message ->
            finishWithToast(activity, appScope, context) { message }
        },
        onBeforeKeyguardLaunch = { appLock.beginSystemAuth() },
        onKeyguardLaunchFailed = { appLock.endSystemAuth(authenticated = false) },
    )
}

@Composable
fun VerifiedPinDialog(
    onDismissRequest: () -> Unit,
    onVerify: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Dialog(
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            securePolicy = SecureFlagPolicy.SecureOn,
        ),
        onDismissRequest = onDismissRequest,
    ) {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Box(Modifier.padding(40.dp)) {
                VerifiedPinInput(
                    onVerify = onVerify,
                    secureActivityWindow = false,
                )
            }
        }
    }
}

@Composable
fun VerifiedPinInput(
    onVerify: () -> Unit,
    modifier: Modifier = Modifier,
    secureActivityWindow: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var remainingLockoutMs by remember { mutableLongStateOf(0L) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var verifying by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        remainingLockoutMs = withContext(Dispatchers.IO) {
            PinAttemptTracker.forContext(context).remainingLockoutMs()
        }
    }

    val isLockedOut = remainingLockoutMs > 0L
    LaunchedEffect(isLockedOut) {
        if (!isLockedOut) return@LaunchedEffect
        while (remainingLockoutMs > 0L) {
            errorMessage = lockoutMessage(remainingLockoutMs)
            delay(1_000L)
            remainingLockoutMs = withContext(Dispatchers.IO) {
                PinAttemptTracker.forContext(context).remainingLockoutMs()
            }
        }
        errorMessage = null
    }

    RandomPinInput(
        modifier = modifier,
        text = stringResource(Res.string.enter_pin),
        enabled = !verifying && !isLockedOut,
        errorMessage = errorMessage,
        secureActivityWindow = secureActivityWindow,
        onPinEnter = { enteredPin ->
            if (verifying || remainingLockoutMs > 0L) return@RandomPinInput
            verifying = true
            verifyPinWithBackoff(
                scope = scope,
                context = context,
                enteredPin = enteredPin,
                onMatched = {
                    verifying = false
                    errorMessage = null
                    remainingLockoutMs = 0L
                    onVerify()
                },
                onWrong = { message ->
                    verifying = false
                    errorMessage = message
                },
                onLockedOut = { remaining, message ->
                    verifying = false
                    remainingLockoutMs = remaining
                    errorMessage = message
                },
            )
        },
    )
}

private fun verifyPinWithBackoff(
    scope: CoroutineScope,
    context: Context,
    enteredPin: String,
    onMatched: () -> Unit,
    onWrong: (String) -> Unit,
    onLockedOut: (Long, String) -> Unit,
) {
    scope.launch(Dispatchers.IO) {
        val storedPin = LockSettings.loadPinFromEncryptedStorage(context)
        val result = PinAttemptTracker.forContext(context).verify(enteredPin, storedPin)
        withContext(Dispatchers.Main) {
            when (result) {
                PinVerifyResult.Matched -> onMatched()
                is PinVerifyResult.Wrong -> {
                    val message = getStringBlocking(Res.string.pin_does_not_match)
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    onWrong(message)
                }
                is PinVerifyResult.LockedOut -> {
                    val message = lockoutMessage(result.remainingMs)
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    onLockedOut(result.remainingMs, message)
                }
            }
        }
    }
}

private fun lockoutMessage(remainingMs: Long): String = getStringBlocking(
    Res.string.pin_locked_try_again,
    PinAttemptTracker.formatLockoutDuration(remainingMs),
)

private fun recordAuthentication(settingsStore: SettingsStore, context: Context) {
    settingsStore.settings = settingsStore.settings.copy(
        lastBiometricsTime = System.currentTimeMillis(),
    )
    LocalPreferences.saveSettingsToEncryptedStorage(context, settingsStore.settings)
}

private fun finishWithToast(
    activity: Activity?,
    appScope: CoroutineScope,
    context: Context,
    message: () -> String,
) {
    activity?.finishAndRemoveTask()
    appScope.launch(Dispatchers.Main) {
        Toast.makeText(
            context,
            message(),
            Toast.LENGTH_SHORT,
        ).show()
    }
}
