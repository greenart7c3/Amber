package com.greenart7c3.nostrsigner.service

import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job

/**
 * One profile REQ, sent to several relays for several accounts at once, until every relay
 * has answered with EOSE (or could not be reached) or it times out.
 *
 * Events are only accepted for what the REQ asked: an author and kind of this batch, asked
 * at the relay that sent it, and not dated in the future, so one relay cannot rewrite
 * another account's name or pin its created_at watermark forever.
 */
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

    /** Whether [relay] was the last one this batch waited for. */
    fun relayDone(relay: NormalizedRelayUrl): Boolean = waitingFor.remove(relay) && waitingFor.isEmpty()

    /** True only for the first caller, so a batch is wound up once. */
    fun finish(): Boolean = finished.compareAndSet(false, true)

    fun report(author: String): String {
        val byKind = kinds.joinToString("; ") { kind ->
            "kind $kind from ${answeredBy[author to kind]?.map { it.url }.orEmpty()}"
        }
        val silent = waitingFor.filter { authorsByRelay[it]?.contains(author) == true }.map { it.url }
        return "$byKind; no EOSE from $silent"
    }
}
