package com.greenart7c3.nostrsigner.service

import android.net.NetworkCapabilities.TRANSPORT_VPN

data class NetworkSnapshot(
    val networkId: Long,
    val transports: Set<Int>,
    val validated: Boolean,
)

class NetworkChangeDetector {
    private var last: NetworkSnapshot? = null
    private var lost = false

    @Synchronized
    fun onNetwork(current: NetworkSnapshot): String? {
        val previous = last
        last = current

        if (previous == null) {
            val returnedAfterLoss = lost
            lost = false
            return if (returnedAfterLoss) "network available again" else null
        }

        return when {
            previous.networkId != current.networkId -> describeSwitch(previous, current)
            previous.transports != current.transports -> describeSwitch(previous, current)
            !previous.validated && current.validated -> "network regained internet access"
            else -> null
        }
    }

    @Synchronized
    fun onLost(networkId: Long): Boolean {
        if (last?.networkId != networkId) return false
        last = null
        lost = true
        return true
    }

    private fun describeSwitch(previous: NetworkSnapshot, current: NetworkSnapshot): String {
        val wasVpn = TRANSPORT_VPN in previous.transports
        val isVpn = TRANSPORT_VPN in current.transports
        return when {
            !wasVpn && isVpn -> "VPN connected"
            wasVpn && !isVpn -> "VPN disconnected"
            else -> "network changed"
        }
    }
}
