package com.greenart7c3.nostrsigner.service

import android.content.Context
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.TorMode
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val MAX_TOR_START_ATTEMPTS = 5
private const val FIRST_RETRY_PAUSE_SECONDS = 3L
private val BOOTSTRAP_TIMEOUT_PER_ATTEMPT = 120.seconds

class TorStartup(
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val relayClient: RelayClient,
    private val scope: CoroutineScope,
) {
    private var recoveryObserverStartedInThisProcess = false

    private val usesBuiltInTor get() = settingsStore.settings.torMode == TorMode.BUILTIN && !BuildFlavorChecker.isOfflineFlavor()

    suspend fun start(): Boolean {
        reconnectRelaysWheneverTorComesBack()
        if (!usesBuiltInTor) return true
        TorManager.start(appContext, scope)

        val ready = startWithBoundedRetries()
        if (!ready) {
            TorManager.stop()
            TorManager.showFailed()
            AmberLog.e(
                Amber.TAG,
                "Built-in Tor failed to start after $MAX_TOR_START_ATTEMPTS attempts; relays stay disconnected until it recovers",
            )
        }
        return ready
    }

    suspend fun waitIfNeeded() {
        if (usesBuiltInTor) {
            TorManager.isRunning.first { it }
        }
    }

    private suspend fun startWithBoundedRetries(): Boolean {
        var attempt = 0
        while (!TorManager.isRunning.value) {
            if (attempt >= MAX_TOR_START_ATTEMPTS) return false
            if (attempt > 0) {
                TorManager.showRetrying()
                TorManager.stop()
                delay(doublingRetryPause(attempt))
                TorManager.start(appContext, scope)
            }
            attempt++
            withTimeoutOrNull(BOOTSTRAP_TIMEOUT_PER_ATTEMPT) {
                combine(TorManager.isRunning, TorManager.status) { running, status ->
                    running || status is TorStatus.Failed
                }.first { it }
            }
        }
        return true
    }

    private fun doublingRetryPause(attempt: Int) = (FIRST_RETRY_PAUSE_SECONDS shl (attempt - 1)).seconds

    private fun reconnectRelaysWheneverTorComesBack() {
        if (recoveryObserverStartedInThisProcess) return
        recoveryObserverStartedInThisProcess = true
        var wasRunning = TorManager.isRunning.value
        scope.launch {
            TorManager.isRunning.collect { running ->
                if (running && !wasRunning && usesBuiltInTor) {
                    AmberLog.d(Amber.TAG, "Built-in Tor is up; refreshing relay connections")
                    relayClient.client.resetBackoff()
                    relayClient.checkForNewRelaysAndUpdateAllFilters(true)
                }
                wasRunning = running
            }
        }
    }
}
