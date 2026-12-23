package com.greenart7c3.nostrsigner.service

import android.content.Context
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.TorMode
import java.util.concurrent.atomic.AtomicBoolean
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
    private val recoveryObserverStartedInThisProcess = AtomicBoolean(false)

    private val usesBuiltInTor get() = settingsStore.settings.torMode == TorMode.BUILTIN && !BuildFlavorChecker.isOfflineFlavor()

    suspend fun start(): Boolean {
        reconnectRelaysWheneverTorComesBack()
        if (!usesBuiltInTor || TorManager.isRunning.value) return true
        TorManager.start(appContext, scope)

        val outcome = startWithBoundedRetries()
        if (outcome == StartOutcome.FAILED) {
            TorManager.stop()
            TorManager.showFailed()
            AmberLog.e(
                Amber.TAG,
                "Built-in Tor failed to start after $MAX_TOR_START_ATTEMPTS attempts; relays stay disconnected until it recovers",
            )
        }
        return outcome == StartOutcome.READY
    }

    suspend fun waitIfNeeded() {
        if (usesBuiltInTor) {
            TorManager.isRunning.first { it }
        }
    }

    private suspend fun startWithBoundedRetries(): StartOutcome {
        var attempt = 0
        var outcome: StartOutcome? = null
        while (outcome == null) {
            outcome = when {
                TorManager.isRunning.value -> StartOutcome.READY
                wasStoppedOrDisabled() -> StartOutcome.STOPPED
                attempt >= MAX_TOR_START_ATTEMPTS -> StartOutcome.FAILED
                attempt > 0 && !restartForRetry(attempt) -> StartOutcome.STOPPED
                else -> {
                    attempt++
                    val attemptOutcome = awaitAttemptOutcome()
                    when {
                        attemptOutcome == StartOutcome.READY -> StartOutcome.READY
                        attemptOutcome == StartOutcome.STOPPED || !usesBuiltInTor -> StartOutcome.STOPPED
                        else -> null
                    }
                }
            }
        }
        return outcome
    }

    private fun wasStoppedOrDisabled(): Boolean = !usesBuiltInTor || TorManager.status.value is TorStatus.Stopped

    private suspend fun restartForRetry(attempt: Int): Boolean {
        TorManager.showRetrying()
        TorManager.stop()
        delay(doublingRetryPause(attempt))
        if (!usesBuiltInTor) return false
        TorManager.start(appContext, scope)
        return true
    }

    private suspend fun awaitAttemptOutcome(): StartOutcome? = withTimeoutOrNull(BOOTSTRAP_TIMEOUT_PER_ATTEMPT) {
        combine(TorManager.isRunning, TorManager.status) { running, status ->
            when {
                running -> StartOutcome.READY
                status is TorStatus.Stopped -> StartOutcome.STOPPED
                status is TorStatus.Failed -> StartOutcome.FAILED
                else -> null
            }
        }.first { it != null }
    }

    private enum class StartOutcome {
        READY,
        STOPPED,
        FAILED,
    }

    private fun doublingRetryPause(attempt: Int) = (FIRST_RETRY_PAUSE_SECONDS shl (attempt - 1)).seconds

    private fun reconnectRelaysWheneverTorComesBack() {
        if (!recoveryObserverStartedInThisProcess.compareAndSet(false, true)) return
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
