package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object NetworkConnectivity {
    private const val PROBE_TIMEOUT_MS = 3000
    private const val CHECK_INTERVAL_MS = 10_000L
    private const val UPDATE_FILTER_PERIOD_MS = 5 * 60 * 1000L

    internal var checkIntervalMs: Long = CHECK_INTERVAL_MS
    internal var updateFilterPeriodMs: Long = UPDATE_FILTER_PERIOD_MS

    internal fun resetForTest() {
        checkIntervalMs = CHECK_INTERVAL_MS
        updateFilterPeriodMs = UPDATE_FILTER_PERIOD_MS
    }

    private val probeTargets = listOf(
        InetSocketAddress("1.1.1.1", 53),
        InetSocketAddress("8.8.8.8", 53),
    )

    internal var newProbeSocket: (InetSocketAddress) -> Socket = { target ->
        val settings = SettingsStore.settings.value
        val proxy = probeProxy(target, settings.torMode, settings.proxyPort, TorManager.socksPort.value)
        if (proxy == null) Socket() else Socket(proxy)
    }

    internal fun probeProxy(
        target: InetSocketAddress,
        mode: TorMode,
        externalPort: Int,
        builtinPort: Int,
    ): Proxy? = RelayHttpClients.socksPortFor(target.hostString, mode, externalPort, builtinPort)
        ?.let { Proxy(Proxy.Type.SOCKS, InetSocketAddress(RelayHttpClients.LOCALHOST, it)) }

    enum class Transition { OPENED, ONLINE, OFFLINE, UNCHANGED }

    fun transition(wasOnline: Boolean?, nowOnline: Boolean): Transition = when {
        wasOnline == null -> Transition.OPENED
        !wasOnline && nowOnline -> Transition.ONLINE
        wasOnline && !nowOnline -> Transition.OFFLINE
        else -> Transition.UNCHANGED
    }

    fun start(scope: CoroutineScope) {
        scope.launch {
            var wasOnline: Boolean? = null
            while (true) {
                val nowOnline = isOnline()
                when (transition(wasOnline, nowOnline)) {
                    Transition.ONLINE -> {
                        RelayHealthTracker.reset()
                        if (!PassphraseLock.isLocked()) {
                            if (!AmberDesktop.client.isActive()) {
                                AmberDesktop.client.connect()
                            }
                            AmberDesktop.client.reconnect(true)
                        }
                    }

                    Transition.OFFLINE -> if (!usesLocalRelays()) RelayConnections.disconnectIntentionally()

                    Transition.OPENED, Transition.UNCHANGED -> {}
                }
                wasOnline = nowOnline
                delay(checkIntervalMs.milliseconds)
            }
        }
        scope.launch {
            delay(updateFilterPeriodMs.milliseconds)
            while (true) {
                AmberDesktop.engine.updateFilter()
                delay(updateFilterPeriodMs.milliseconds)
            }
        }
    }

    private fun usesLocalRelays(): Boolean = AmberDesktop.client.availableRelaysFlow().value.any { LocalRelays.isLocal(it) }

    internal fun isOnline(): Boolean = probeTargets.any { target ->
        runCatching {
            newProbeSocket(target).use { socket ->
                socket.connect(target, PROBE_TIMEOUT_MS)
                true
            }
        }.getOrDefault(false)
    }
}
