package com.greenart7c3.nostrsigner.common.relays

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import java.util.concurrent.ConcurrentHashMap

object RelayHealthTracker {
    private const val MAX_RECONNECT_ATTEMPTS = 10
    const val DEAD_COOLDOWN_MS = 15 * 60 * 1000L

    private class Health(val failures: Int, val lastFailureAt: Long)

    private val health = ConcurrentHashMap<NormalizedRelayUrl, Health>()

    internal var clock: () -> Long = System::currentTimeMillis

    fun recordFailure(relay: NormalizedRelayUrl): Boolean {
        val now = clock()
        val updated = health.merge(relay, Health(1, now)) { old, _ -> Health(old.failures + 1, now) }
        return updated == null || updated.failures <= MAX_RECONNECT_ATTEMPTS
    }

    fun recordSuccess(relay: NormalizedRelayUrl) {
        health.remove(relay)
    }

    fun isDead(relay: NormalizedRelayUrl): Boolean {
        val entry = health[relay] ?: return false
        return entry.failures > MAX_RECONNECT_ATTEMPTS && clock() - entry.lastFailureAt < DEAD_COOLDOWN_MS
    }

    fun reset() {
        health.clear()
    }
}
