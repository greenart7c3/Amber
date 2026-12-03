package com.greenart7c3.nostrsigner.service

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import kotlinx.coroutines.Job

data class QueuedProfileFetch(
    val authors: List<String>,
    val ownRelays: Map<String, Set<NormalizedRelayUrl>>,
    val isRefresh: Boolean,
)

class ProfileFetchQueue {
    private val authors = LinkedHashSet<String>()
    private val ownRelays = LinkedHashMap<String, MutableSet<NormalizedRelayUrl>>()
    private var isRefresh = false
    private var flushJob: Job? = null

    @Synchronized
    fun add(hexKeys: List<String>, isRefresh: Boolean) {
        authors.addAll(hexKeys)
        if (isRefresh) this.isRefresh = true
    }

    @Synchronized
    fun addOwnRelays(author: String, relays: Set<NormalizedRelayUrl>) {
        ownRelays.getOrPut(author) { LinkedHashSet() }.addAll(relays)
    }

    @Synchronized
    fun scheduleOnce(launchFlush: () -> Job) {
        if (flushJob == null) flushJob = launchFlush()
    }

    @Synchronized
    fun drain(): QueuedProfileFetch {
        flushJob = null
        val queued = QueuedProfileFetch(authors.toList(), ownRelays.mapValues { it.value.toSet() }, isRefresh)
        authors.clear()
        ownRelays.clear()
        isRefresh = false
        return queued
    }

    @Synchronized
    fun hasRefresh(): Boolean = isRefresh

    @Synchronized
    fun clear() {
        flushJob?.cancel()
        flushJob = null
        authors.clear()
        ownRelays.clear()
        isRefresh = false
    }
}
