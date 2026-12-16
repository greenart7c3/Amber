package com.greenart7c3.nostrsigner.service

import android.content.Context
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.AmberSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

object KillSwitchActions {
    private var controller: KillSwitchController? = null
    private val fallbackUpdates = MutableSharedFlow<Boolean>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    fun install(
        settingsStore: SettingsStore,
        relayClientProvider: () -> RelayClient,
        appScope: CoroutineScope,
        saveSettings: (Context, AmberSettings) -> Unit = LocalPreferences::saveSettingsToEncryptedStorage,
        requestTileRefresh: (Context) -> Unit = KillSwitchTileService::requestRefresh,
    ) {
        controller = KillSwitchController(
            settingsStore = settingsStore,
            relayClientProvider = relayClientProvider,
            scope = appScope,
            saveSettings = saveSettings,
            requestTileRefresh = requestTileRefresh,
        )
    }

    fun isEnabled(): Boolean = controller?.isEnabled() == true

    fun updates(): SharedFlow<Boolean> = controller?.updates ?: fallbackUpdates

    fun toggle(context: Context): Boolean? = controller?.toggle(context.applicationContext ?: context)

    fun sync(context: Context) {
        controller?.sync(context.applicationContext ?: context)
    }

    fun syncState() {
        controller?.syncState()
    }
}

internal class KillSwitchController(
    private val settingsStore: SettingsStore,
    private val relayClientProvider: () -> RelayClient,
    private val scope: CoroutineScope,
    private val saveSettings: (Context, AmberSettings) -> Unit = LocalPreferences::saveSettingsToEncryptedStorage,
    private val requestTileRefresh: (Context) -> Unit = KillSwitchTileService::requestRefresh,
) {
    private val stateLock = Any()
    private var relayApplyJob: Job? = null

    private val _updates = MutableSharedFlow<Boolean>(
        replay = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val updates: SharedFlow<Boolean> = _updates

    fun isEnabled(): Boolean = settingsStore.settings.killSwitch.value

    fun toggle(context: Context): Boolean {
        val enabled: Boolean
        val settings: AmberSettings
        synchronized(stateLock) {
            settings = settingsStore.settings
            enabled = !settings.killSwitch.value
            settings.killSwitch.value = enabled
            relayApplyJob?.cancel()
            relayApplyJob = scope.launch {
                applyKillSwitchState(context, settings, enabled)
            }
        }
        _updates.tryEmit(enabled)
        requestTileRefresh(context)
        return enabled
    }

    fun sync(context: Context) {
        _updates.tryEmit(isEnabled())
        requestTileRefresh(context)
    }

    fun syncState() {
        _updates.tryEmit(isEnabled())
    }

    private suspend fun applyKillSwitchState(
        context: Context,
        settings: AmberSettings,
        enabled: Boolean,
    ) {
        saveSettings(context, settings)
        if (settingsStore.settings.killSwitch.value != enabled) return
        val relayClient = relayClientProvider()
        if (enabled) {
            relayClient.disconnectIntentionally()
        } else {
            relayClient.checkForNewRelaysAndUpdateAllFilters(shouldReconnect = true)
        }
    }
}
