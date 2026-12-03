package com.greenart7c3.nostrsigner.data

import com.greenart7c3.nostrsigner.okhttp.OkHttpWebSocket
import com.greenart7c3.nostrsigner.relays.AmberRelayStats
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.stats.RelayStats

interface RelayClient {
    val client: NostrClient

    val factory: OkHttpWebSocket.Builder

    val stats: AmberRelayStats

    val relayStats: RelayStats

    suspend fun checkForNewRelaysAndUpdateAllFilters(shouldReconnect: Boolean = false)

    fun reconnect()

    var intentionalDisconnectTime: Long

    fun disconnectIntentionally()

    fun isSocksProxyAlive(proxyHost: String, proxyPort: Int): Boolean

    suspend fun resubscribeAll()

    suspend fun resetRelayConnections(reason: String)

    fun ensureConnected()
}
