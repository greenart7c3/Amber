package com.greenart7c3.nostrsigner.service

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import kotlinx.coroutines.Job

/** What one flush of [ProfileFetchQueue] sends. */
data class QueuedProfileFetch(
    val authors: List<String>,
    val ownRelays: Map<String, Set<NormalizedRelayUrl>>,
    val isRefresh: Boolean,
)

/**
 * The profile fetches asked for since the last flush: accounts whose kind 0 and relay list
 * are due, and relays a newer relay list added for an account. Thread safe; one flush job is
 * scheduled at a time, so requests that arrive together go out in one REQ per relay.
 */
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

    /** Starts [launchFlush] unless a flush is already waiting to run. */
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
