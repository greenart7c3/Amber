package com.greenart7c3.nostrsigner.desktop.core

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

object NetworkConnectivity {
    private const val TAG = "NetworkConnectivity"
    internal const val DIRECT_PROBE_TIMEOUT_MS = 2_000
    internal const val TOR_PROBE_TIMEOUT_MS = 3_000
    private const val PROBE_BUDGET_MS = 6_000L
    private const val CHECK_INTERVAL_MS = 10_000L
    private const val POST_WAKE_RETRY_MS = 2_000L
    internal const val WAKE_JUMP_THRESHOLD_MS = 25_000L
    internal const val WAKE_COOLDOWN_MS = 5_000L
    private const val UPDATE_FILTER_PERIOD_MS = 5 * 60 * 1000L

    private val offlineState = AtomicBoolean(false)
    private val wakeSignals = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var monitorJob: Job? = null

    @Volatile
    private var filterRefreshJob: Job? = null

    val isOffline: Boolean get() = offlineState.get()

    internal var wallClock: () -> Long = System::currentTimeMillis

    internal var newProbeSocket: (InetSocketAddress) -> Socket = { target ->
        val settings = SettingsStore.settings.value
        val proxy = probeProxy(target, settings.torMode, settings.proxyPort, TorManager.socksPort.value)
        if (proxy == null) Socket() else Socket(proxy)
    }

    internal fun clearOffline() {
        offlineState.set(false)
    }

    internal fun markOffline() {
        offlineState.set(true)
    }

    internal fun notifyWake() {
        wakeSignals.trySend(Unit)
    }

    internal fun probeProxy(
        target: InetSocketAddress,
        mode: TorMode,
        externalPort: Int,
        builtinPort: Int,
    ): Proxy? = RelayHttpClients.socksPortFor(target.hostString, mode, externalPort, builtinPort)
        ?.let { Proxy(Proxy.Type.SOCKS, InetSocketAddress(RelayHttpClients.LOCALHOST, it)) }

    enum class Transition { OPENED, ONLINE, OFFLINE, UNCHANGED }

    enum class RecoveryAction { NONE, RECOVER, OFFLINE }

    fun transition(wasOnline: Boolean?, nowOnline: Boolean): Transition = when {
        wasOnline == null -> Transition.OPENED
        !wasOnline && nowOnline -> Transition.ONLINE
        wasOnline && !nowOnline -> Transition.OFFLINE
        else -> Transition.UNCHANGED
    }

    @Synchronized
    fun start(scope: CoroutineScope) {
        stop()
        LinuxSleepMonitor.start(scope, ::notifyWake)
        monitorJob = scope.launch { monitorLoop() }
        filterRefreshJob = scope.launch {
            delay(UPDATE_FILTER_PERIOD_MS.milliseconds)
            while (true) {
                AmberDesktop.engine.updateFilter()
                delay(UPDATE_FILTER_PERIOD_MS.milliseconds)
            }
        }
    }

    @Synchronized
    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
        filterRefreshJob?.cancel()
        filterRefreshJob = null
        drainPendingWakeSignals()
        LinuxSleepMonitor.stop()
        clearOffline()
    }

    internal fun drainPendingWakeSignals(): Boolean {
        var drained = false
        while (wakeSignals.tryReceive().isSuccess) {
            drained = true
        }
        return drained
    }

    private suspend fun monitorLoop() {
        var wasOnline: Boolean? = null
        var awaitingPostWakeOnline = false
        var lastRecoveryMs = 0L
        var wokeFromSleep = false
        while (true) {
            val nowOnline = isOnline()
            val currentTransition = transition(wasOnline, nowOnline)
            when (recoveryAction(currentTransition, nowOnline, wokeFromSleep)) {
                RecoveryAction.RECOVER -> {
                    AmberLogger.d(TAG, "transition=$currentTransition woke=$wokeFromSleep online=$nowOnline -> recovering relays")
                    awaitingPostWakeOnline = false
                    lastRecoveryMs = recoverRelays(currentTransition, lastRecoveryMs)
                }

                RecoveryAction.OFFLINE -> {
                    AmberLogger.d(TAG, "transition=$currentTransition woke=$wokeFromSleep online=$nowOnline -> marking offline")
                    markOffline()
                    if (wokeFromSleep) awaitingPostWakeOnline = true
                    if (!usesLocalRelays()) RelayConnections.disconnectIntentionally()
                }

                RecoveryAction.NONE -> {
                    if (currentTransition == Transition.OPENED) {
                        AmberLogger.d(TAG, "initial probe online=$nowOnline")
                    }
                    if (nowOnline) {
                        clearOffline()
                        awaitingPostWakeOnline = false
                    }
                }
            }
            wasOnline = nowOnline
            wokeFromSleep = awaitNextProbe(awaitingPostWakeOnline)
        }
    }

    internal suspend fun recoverRelays(transition: Transition, lastRecoveryMs: Long): Long {
        clearOffline()
        val nowMs = wallClock()
        if (shouldSkipDuplicateWakeRecovery(transition, lastRecoveryMs, nowMs)) {
            AmberLogger.d(TAG, "skipping duplicate wake recovery within cooldown")
            return lastRecoveryMs
        }
        AmberLogger.d(TAG, "resetting relay connections (transition=$transition)")
        RelayConnections.resetRelayConnections()
        return nowMs
    }

    private suspend fun awaitNextProbe(awaitingPostWakeOnline: Boolean): Boolean {
        val waitMs = if (awaitingPostWakeOnline) POST_WAKE_RETRY_MS else CHECK_INTERVAL_MS
        val beforeMs = wallClock()
        val signaledWake = withTimeoutOrNull(waitMs.milliseconds) { wakeSignals.receive() } != null
        val afterMs = wallClock()
        val clockJump = isWallClockWakeJump(beforeMs, afterMs)
        if (signaledWake) {
            AmberLogger.d(TAG, "wake signal received from system sleep monitor")
        } else if (clockJump) {
            AmberLogger.d(TAG, "wall-clock wake jump detected (${afterMs - beforeMs}ms)")
        }
        return signaledWake || clockJump
    }

    private fun usesLocalRelays(): Boolean = AmberDesktop.client.availableRelaysFlow().value.any { LocalRelays.isLocal(it) }

    internal fun isOnline(): Boolean {
        val mode = SettingsStore.settings.value.torMode
        val timeoutMs = probeTimeoutMsFor(mode)
        val deadlineNanos = System.nanoTime() + PROBE_BUDGET_MS * 1_000_000L
        for (target in probeTargetsFor(mode)) {
            val remainingMs = ((deadlineNanos - System.nanoTime()) / 1_000_000L).toInt()
            if (remainingMs <= 0) break
            val connected = runCatching {
                newProbeSocket(target).use { socket ->
                    socket.connect(target, minOf(timeoutMs, remainingMs))
                    true
                }
            }.getOrDefault(false)
            if (connected) return true
        }
        return false
    }
}

private val primaryHttpsProbeTargets = listOf(
    InetSocketAddress("1.1.1.1", 443),
    InetSocketAddress("8.8.8.8", 443),
)

private val fallbackDnsProbeTargets = listOf(
    InetSocketAddress("1.1.1.1", 53),
    InetSocketAddress("8.8.8.8", 53),
)

internal fun probeTargetsFor(mode: TorMode): List<InetSocketAddress> = if (mode == TorMode.DISABLED) {
    primaryHttpsProbeTargets + fallbackDnsProbeTargets
} else {
    primaryHttpsProbeTargets
}

internal fun probeTimeoutMsFor(mode: TorMode): Int = if (mode == TorMode.DISABLED) {
    NetworkConnectivity.DIRECT_PROBE_TIMEOUT_MS
} else {
    NetworkConnectivity.TOR_PROBE_TIMEOUT_MS
}

internal fun isWallClockWakeJump(
    beforeMs: Long,
    afterMs: Long,
    thresholdMs: Long = NetworkConnectivity.WAKE_JUMP_THRESHOLD_MS,
): Boolean = afterMs - beforeMs >= thresholdMs

internal fun recoveryAction(
    transition: NetworkConnectivity.Transition,
    nowOnline: Boolean,
    wokeFromSleep: Boolean,
): NetworkConnectivity.RecoveryAction = when {
    transition == NetworkConnectivity.Transition.ONLINE -> NetworkConnectivity.RecoveryAction.RECOVER
    wokeFromSleep && nowOnline -> NetworkConnectivity.RecoveryAction.RECOVER
    transition == NetworkConnectivity.Transition.OFFLINE || (wokeFromSleep && !nowOnline) -> NetworkConnectivity.RecoveryAction.OFFLINE
    else -> NetworkConnectivity.RecoveryAction.NONE
}

internal fun shouldSkipDuplicateWakeRecovery(
    transition: NetworkConnectivity.Transition,
    lastRecoveryMs: Long,
    nowMs: Long,
    cooldownMs: Long = NetworkConnectivity.WAKE_COOLDOWN_MS,
): Boolean = transition != NetworkConnectivity.Transition.ONLINE && lastRecoveryMs > 0L && nowMs - lastRecoveryMs < cooldownMs
