package com.greenart7c3.nostrsigner.relays

import android.content.Context
import android.net.TrafficStats
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.network_permission_message
import com.greenart7c3.nostrsigner.commonsui.warning
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.okhttp.HttpClientManager
import com.greenart7c3.nostrsigner.okhttp.OkHttpWebSocket
import com.greenart7c3.nostrsigner.service.PrivateAddress
import com.greenart7c3.nostrsigner.service.TorManager
import com.greenart7c3.nostrsigner.ui.ToastManager
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.stats.RelayStats
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AppRelayClient(
    appContext: Context,
    private val settingsStore: SettingsStore,
    private val isSettingsLoaded: () -> Boolean,
    private val scope: CoroutineScope,
    private val updateSubscriptions: suspend () -> Unit,
    private val closeSubscriptions: () -> Unit,
    private val onSyncService: suspend () -> Unit = {},
    shouldShowKillSwitchNotification: () -> Boolean = { true },
) : RelayClient {
    override val factory = OkHttpWebSocket.Builder(
        httpClient = { url ->
            if (PrivateAddress.isPrivate(url.url)) {
                HttpClientManager.getLocalHttpClient()
            } else {
                HttpClientManager.getHttpClient(isRelayProxied(url))
            }
        },
        canConnectRelay = ::canDialRelay,
        isProxied = ::isRelayProxied,
    )

    override val client: NostrClient = NostrClient(factory, scope)

    override val relayStats = RelayStats(client)

    private val subscribedRelaysBySource = MutableStateFlow<Map<String, Set<NormalizedRelayUrl>>>(emptyMap())

    private val subscribedRelays: Flow<Set<NormalizedRelayUrl>> = subscribedRelaysBySource
        .map { bySource -> bySource.values.flatten().toSet() }
        .distinctUntilChanged()

    override val stats = AmberRelayStats(
        client = client,
        appContext = appContext,
        settingsStore = settingsStore,
        relayStats = relayStats,
        scope = scope,
        availableRelays = subscribedRelays,
        shouldShowKillSwitchNotification = shouldShowKillSwitchNotification,
    )

    @Volatile override var intentionalDisconnectTime = 0L

    init {
        disconnectWhenIdleOnEmptyRelays()
    }

    fun updateSubscribedRelays(source: String, relays: Set<NormalizedRelayUrl>) {
        subscribedRelaysBySource.update { current ->
            if (relays.isEmpty()) current - source else current + (source to relays)
        }
    }

    fun isRelayProxied(url: NormalizedRelayUrl): Boolean = when {
        PrivateAddress.isPrivate(url.url) -> false
        !isSettingsLoaded() -> true
        else -> settingsStore.settings.torMode != TorMode.DISABLED
    }

    private fun canDialRelay(url: NormalizedRelayUrl): Boolean = when {
        PrivateAddress.isPrivate(url.url) -> true
        !isSettingsLoaded() -> false
        settingsStore.settings.torMode == TorMode.BUILTIN -> TorManager.isRunning.value && TorManager.socksPort.value > 0
        else -> true
    }

    private fun hasActiveSubscriptions(): Boolean = client.registrySizes().let { it.liveRequests > 0 || it.liveCounts > 0 }

    private fun disconnectWhenIdleOnEmptyRelays() {
        scope.launch {
            var hadRelays = false
            client.availableRelaysFlow().collect { relays ->
                if (relays.isNotEmpty()) {
                    hadRelays = true
                } else if (hadRelays) {
                    hadRelays = false
                    if (client.isActive() && !hasActiveSubscriptions()) {
                        disconnectIntentionally()
                    }
                }
            }
        }
    }

    override fun ensureConnected() {
        if (BuildFlavorChecker.isOfflineFlavor() || settingsStore.settings.killSwitch.value) return
        if (!client.isActive()) client.connect()
    }

    override fun isSocksProxyAlive(proxyHost: String, proxyPort: Int): Boolean {
        if (settingsStore.settings.torMode == TorMode.BUILTIN) {
            val port = TorManager.socksPort.value
            return port != 0 &&
                try {
                    if (TrafficStats.getThreadStatsTag() == -1) {
                        TrafficStats.setThreadStatsTag(0x0001)
                    }
                    val socket = Socket()
                    socket.connect(InetSocketAddress(proxyHost, port), PROXY_PROBE_TIMEOUT_MILLIS)
                    TrafficStats.tagSocket(socket)
                    socket.close()
                    true
                } catch (_: Exception) {
                    false
                }
        }
        try {
            if (TrafficStats.getThreadStatsTag() == -1) {
                TrafficStats.setThreadStatsTag(0x0001)
            }
            val socket = Socket()
            socket.connect(InetSocketAddress(proxyHost, proxyPort), PROXY_PROBE_TIMEOUT_MILLIS)
            TrafficStats.tagSocket(socket)
            socket.close()
            return true
        } catch (e: Exception) {
            if (e.message?.contains("EACCES (Permission denied)") == true) {
                ToastManager.toast(getStringBlocking(Res.string.warning), getStringBlocking(Res.string.network_permission_message))
            } else if (e.message?.contains("socket failed: EPERM (Operation not permitted)") == true) {
                ToastManager.toast(getStringBlocking(Res.string.warning), getStringBlocking(Res.string.network_permission_message))
            }
            AmberLog.e(Amber.TAG, "Failed to connect to proxy", e)
            return false
        }
    }

    override suspend fun resubscribeAll() {
        closeSubscriptions()
        disconnectIntentionally()
        checkForNewRelaysAndUpdateAllFilters(shouldReconnect = true)
    }

    override fun disconnectIntentionally() {
        intentionalDisconnectTime = System.currentTimeMillis()
        client.disconnect()
    }

    override fun reconnect() {
        if (settingsStore.settings.killSwitch.value) {
            return
        }
        AmberLog.d(Amber.TAG, "reconnecting relays")
        RelayHealthTracker.reset()
        client.resetBackoff()
        val wasActive = client.isActive()
        client.connect()
        client.reconnect(wasActive)
        if (!BuildFlavorChecker.isOfflineFlavor()) {
            stats.updateNotification()
        }
    }

    override suspend fun resetRelayConnections(reason: String) {
        if (BuildFlavorChecker.isOfflineFlavor()) return
        if (settingsStore.settings.killSwitch.value) return

        AmberLog.d(Amber.TAG, "Resetting relay connections: $reason")
        RelayHealthTracker.reset()

        disconnectIntentionally()
        client.resetBackoff()
        client.connect()

        checkForNewRelaysAndUpdateAllFilters()
        stats.updateNotification()
    }

    override suspend fun checkForNewRelaysAndUpdateAllFilters(shouldReconnect: Boolean) {
        onSyncService()
        if (settingsStore.settings.killSwitch.value) {
            disconnectIntentionally()
            return
        }

        val wasActive = client.isActive()
        if (!BuildFlavorChecker.isOfflineFlavor()) {
            updateSubscriptions()
        }
        if (!hasActiveSubscriptions()) {
            if (wasActive) {
                disconnectIntentionally()
            }
            return
        }
        AmberLog.d(Amber.TAG, "checkForNewRelaysAndUpdateAllFilters wasActive: $wasActive")
        if (!wasActive) {
            delay(3.seconds)
            client.connect()
        }

        if (shouldReconnect) {
            client.reconnect(wasActive)
        }
    }
}

private const val PROXY_PROBE_TIMEOUT_MILLIS = 5000
