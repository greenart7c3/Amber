package com.greenart7c3.nostrsigner.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavController
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.LockSettings
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.pin
import com.greenart7c3.nostrsigner.commonsui.pin_does_not_match
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.service.AppLockManager
import com.greenart7c3.nostrsigner.ui.components.RandomPinInput
import com.greenart7c3.nostrsigner.ui.components.VerifiedPinInput
import com.greenart7c3.nostrsigner.ui.navigation.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun SetupPinScreen(
    navController: NavController,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier,
    ) {
        RandomPinInput(
            onPinEnter = { pin ->
                navController.navigate("${Route.ConfirmPin.route.split("/")[0]}/$pin")
            },
        )
    }
}

@Composable
fun ConfirmPinScreen(
    pin: String,
    navController: NavController,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val settingsStore = LocalSettingsStore.current
    val appLock = LocalAppLock.current
    val scope = rememberCoroutineScope()
    val disablingPin = settingsStore.settings.usePin

    Column(
        modifier,
    ) {
        if (disablingPin) {
            VerifiedPinInput(
                onVerify = {
                    persistPinSetting(scope, context, settingsStore, appLock, navController, pin = null)
                },
            )
        } else {
            RandomPinInput(
                onPinEnter = { enteredPin ->
                    if (enteredPin != pin) {
                        ToastManager.toast(getStringBlocking(Res.string.pin), getStringBlocking(Res.string.pin_does_not_match))
                    } else {
                        persistPinSetting(scope, context, settingsStore, appLock, navController, pin = pin)
                    }
                },
            )
        }
    }
}

private fun persistPinSetting(
    scope: CoroutineScope,
    context: Context,
    settingsStore: SettingsStore,
    appLock: AppLockManager,
    navController: NavController,
    pin: String?,
) {
    scope.launch(Dispatchers.IO) {
        val enabled = pin != null
        val updated = settingsStore.settings.copy(
            usePin = enabled,
            lastBiometricsTime = if (enabled) System.currentTimeMillis() else settingsStore.settings.lastBiometricsTime,
        )
        settingsStore.settings = updated
        LocalPreferences.saveSettingsToEncryptedStorage(context, updated)
        LockSettings.savePinToEncryptedStorage(context, pin)
        if (AppLockManager.isLockEnabled(updated)) {
            appLock.recordUnlock()
        } else {
            appLock.syncWithSettings()
        }
        scope.launch(Dispatchers.Main) {
            navController.navigate(Route.Security.route) {
                popUpTo(Route.Security.route) {
                    inclusive = true
                }
            }
        }
    }
}
