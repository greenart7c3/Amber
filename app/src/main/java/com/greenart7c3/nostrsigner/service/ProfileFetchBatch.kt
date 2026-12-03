package com.greenart7c3.nostrsigner.service

import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job

class ProfileFetchBatch(
    val subId: String,
    val authorsByRelay: Map<NormalizedRelayUrl, List<String>>,
    val kinds: List<Int>,
    val isRefresh: Boolean,
) {
    val authors: Set<String> = authorsByRelay.values.flatten().toSet()

    private val waitingFor = ConcurrentHashMap.newKeySet<NormalizedRelayUrl>().apply { addAll(authorsByRelay.keys) }
    private val answeredBy = ConcurrentHashMap<Pair<String, Int>, MutableSet<NormalizedRelayUrl>>()
    private val finished = AtomicBoolean(false)

    @Volatile var timeout: Job? = null

    fun accepts(relay: NormalizedRelayUrl, event: Event): Boolean {
        if (event.kind !in kinds) return false
        if (authorsByRelay[relay]?.contains(event.pubKey) != true) return false
        return event.createdAt <= TimeUtils.now() + TimeUtils.FIVE_MINUTES
    }

    fun relaysAskedAbout(author: String): Set<NormalizedRelayUrl> = authorsByRelay.filterValues { author in it }.keys

    fun recordAnswer(relay: NormalizedRelayUrl, event: Event) {
        answeredBy.getOrPut(event.pubKey to event.kind) { ConcurrentHashMap.newKeySet() }.add(relay)
    }

    fun relayDone(relay: NormalizedRelayUrl): Boolean = waitingFor.remove(relay) && waitingFor.isEmpty()

    fun finish(): Boolean = finished.compareAndSet(false, true)

    fun report(author: String): String {
        val byKind = kinds.joinToString("; ") { kind ->
            "kind $kind from ${answeredBy[author to kind]?.map { it.url }.orEmpty()}"
        }
        val silent = waitingFor.filter { authorsByRelay[it]?.contains(author) == true }.map { it.url }
        return "$byKind; no EOSE from $silent"
    }
}
