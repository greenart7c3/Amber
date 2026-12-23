package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.utils.TimeUtils

object LockedConnectionIndex {
    class LockedConnection(
        val privKey: ByteArray,
        val relays: List<NormalizedRelayUrl>,
    ) {
        fun wipe() {
            privKey.fill(0)
        }
    }

    private data class Key(
        val connPubKey: String,
        val clientPubKey: String,
    )

    private class Entry(
        val privKey: ByteArray,
        val relays: List<NormalizedRelayUrl>,
        val deleteAfter: Long,
    )

    private const val PRIVATE_KEY_BYTES = 32

    private val entries = LinkedHashMap<Key, Entry>()

    init {
        runCatching {
            Runtime.getRuntime().addShutdownHook(Thread({ clear() }, "amber-locked-connections-wipe"))
        }
    }

    fun syncFromUnlockedStores(now: Long = TimeUtils.now()) {
        if (PassphraseLock.isLocked() || !DesktopMasterKey.isMasterKeyAvailable()) return
        val next = buildEntriesFromUnlockedStores(now)
        synchronized(entries) {
            wipeEntriesLocked()
            entries.putAll(next)
        }
    }

    fun hasEntries(now: Long = TimeUtils.now()): Boolean = synchronized(entries) {
        pruneExpiredLocked(now)
        entries.isNotEmpty()
    }

    fun hasMatch(
        connPubKey: String,
        clientPubKey: String,
        now: Long = TimeUtils.now(),
    ): Boolean = synchronized(entries) {
        pruneExpiredLocked(now)
        entries.containsKey(Key(connPubKey, clientPubKey))
    }

    fun lookupCopy(
        connPubKey: String,
        clientPubKey: String,
        now: Long = TimeUtils.now(),
    ): LockedConnection? = synchronized(entries) {
        pruneExpiredLocked(now)
        val entry = entries[Key(connPubKey, clientPubKey)] ?: return null
        LockedConnection(entry.privKey.copyOf(), entry.relays)
    }

    fun relaysByConnectionPubKey(now: Long = TimeUtils.now()): Map<NormalizedRelayUrl, MutableSet<String>> = synchronized(entries) {
        pruneExpiredLocked(now)
        val byRelay = linkedMapOf<NormalizedRelayUrl, MutableSet<String>>()
        entries.forEach { (key, entry) ->
            entry.relays
                .filterNot { RelayHealthTracker.isDead(it) }
                .forEach { relay -> byRelay.getOrPut(relay) { linkedSetOf() }.add(key.connPubKey) }
        }
        byRelay
    }

    fun approvedPubKeys(now: Long = TimeUtils.now()): Set<String> = synchronized(entries) {
        pruneExpiredLocked(now)
        buildSet {
            entries.keys.forEach { key ->
                add(key.connPubKey)
                add(key.clientPubKey)
            }
        }
    }

    fun clear() {
        synchronized(entries) {
            wipeEntriesLocked()
        }
    }

    private fun wipeEntriesLocked() {
        entries.values.forEach { it.privKey.fill(0) }
        entries.clear()
    }

    private fun pruneExpiredLocked(now: Long) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (entry.deleteAfter > 0L && now >= entry.deleteAfter) {
                entry.privKey.fill(0)
                iterator.remove()
            }
        }
    }

    private fun buildEntriesFromUnlockedStores(now: Long): Map<Key, Entry> {
        val built = LinkedHashMap<Key, Entry>()
        AccountsStore.accounts.value.forEach { record ->
            val store = AmberDesktop.store(record.npub)
            if (store.loadedWhileLocked) return@forEach
            val fallbackRelays = BunkerRelays.savedRelays(record.npub).toList()
            store.apps.value.forEach { wrapper ->
                addUnlockedAppEntry(built, wrapper.app, fallbackRelays, now)
            }
        }
        return built
    }

    private fun addUnlockedAppEntry(
        target: MutableMap<Key, Entry>,
        app: AppRecord,
        fallbackRelays: List<NormalizedRelayUrl>,
        now: Long,
    ) {
        if (!isIndexableApp(app, now)) return
        val privBytes = runCatching { app.localKey.hexToByteArray() }.getOrNull() ?: return
        if (privBytes.size != PRIVATE_KEY_BYTES) {
            privBytes.fill(0)
            return
        }
        val connPubKey = app.localPubKey()
        val relays = app.normalizedRelays().ifEmpty { fallbackRelays }
        val replaced = target.put(Key(connPubKey, app.key), Entry(privBytes, relays, app.deleteAfter))
        replaced?.privKey?.fill(0)
    }

    private fun isIndexableApp(app: AppRecord, now: Long): Boolean {
        if (!app.isConnected || app.isLocalSocket) return false
        return app.localKey.isNotEmpty() && !app.isExpired(now)
    }
}
