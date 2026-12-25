package com.greenart7c3.nostrsigner.ui.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.service.AppLockManager
import com.greenart7c3.nostrsigner.service.Biometrics
import com.greenart7c3.nostrsigner.ui.LocalAppLock
import com.greenart7c3.nostrsigner.ui.LocalSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

enum class SensitiveActionAuthDecision {
    PIN,
    BIOMETRIC,
    AUTO_APPROVE,
}

internal fun resolveSensitiveActionAuth(
    settings: AmberSettings,
    isDeviceSecure: Boolean,
): SensitiveActionAuthDecision = when {
    settings.usePin -> SensitiveActionAuthDecision.PIN
    isDeviceSecure -> SensitiveActionAuthDecision.BIOMETRIC
    else -> SensitiveActionAuthDecision.AUTO_APPROVE
}

@Stable
internal class SensitiveActionAuth(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val appLock: AppLockManager,
    private val scope: CoroutineScope,
    private val keyguardLauncher: ManagedActivityResultLauncher<Intent, ActivityResult>,
) {
    private var pendingAction: (() -> Unit)? = null
    var showPinDialog by mutableStateOf(false)
        private set

    fun authenticate(title: String, onApproved: () -> Unit) {
        when (resolveSensitiveActionAuth(settingsStore.settings, Biometrics.isDeviceSecure(context))) {
            SensitiveActionAuthDecision.PIN -> {
                pendingAction = onApproved
                showPinDialog = true
            }
            SensitiveActionAuthDecision.BIOMETRIC -> {
                pendingAction = onApproved
                Biometrics.authenticate(
                    title = title,
                    context = context,
                    keyguardLauncher = keyguardLauncher,
                    onApproved = { completePending() },
                    onError = { _, message ->
                        pendingAction = null
                        scope.launch(Dispatchers.Main) {
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onBeforeKeyguardLaunch = { appLock.beginSystemAuth() },
                    onKeyguardLaunchFailed = { appLock.endSystemAuth(authenticated = false) },
                )
            }
            SensitiveActionAuthDecision.AUTO_APPROVE -> onApproved()
        }
    }

    internal fun onKeyguardResult(resultCode: Int) {
        appLock.endSystemAuth(authenticated = false)
        if (resultCode == Activity.RESULT_OK) {
            completePending()
        } else {
            pendingAction = null
        }
    }

    internal fun onPinVerified() {
        showPinDialog = false
        completePending()
    }

    internal fun onPinDismissed() {
        showPinDialog = false
        pendingAction = null
    }

    private fun completePending() {
        val action = pendingAction
        pendingAction = null
        action?.invoke()
    }
}

@Composable
internal fun rememberSensitiveActionAuth(): SensitiveActionAuth {
    val context = LocalContext.current
    val settingsStore = LocalSettingsStore.current
    val appLock = LocalAppLock.current
    val scope = rememberCoroutineScope()
    val authRef = remember { arrayOfNulls<SensitiveActionAuth>(1) }
    val keyguardLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result: ActivityResult ->
        authRef[0]?.onKeyguardResult(result.resultCode)
    }
    return remember(context, settingsStore, appLock, scope, keyguardLauncher) {
        SensitiveActionAuth(context, settingsStore, appLock, scope, keyguardLauncher).also { authRef[0] = it }
    }
}

@Composable
internal fun SensitiveActionAuthDialog(auth: SensitiveActionAuth) {
    if (auth.showPinDialog) {
        VerifiedPinDialog(
            onDismissRequest = auth::onPinDismissed,
            onVerify = auth::onPinVerified,
        )
    }
}
