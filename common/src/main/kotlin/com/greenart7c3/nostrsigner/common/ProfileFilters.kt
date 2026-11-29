package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl

/** A guess at how many authors relays accept per filter; lower it if a relay rejects the filter. */
const val PROFILE_AUTHORS_PER_FILTER = 100

/**
 * The filters of the one profile REQ each relay gets when several accounts are fetched at
 * once (#801). One REQ per account ran into relays' per-socket subscription caps: an indexer
 * answering "too many concurrent REQs" left every account waiting for its timeout.
 *
 * Every author is asked at [defaultRelays] and at its own relays in [relaysByAuthor], never
 * at another account's relays, so a relay one account uses does not learn the other
 * accounts' keys. The filters carry no limit: with several authors a limit caps the events
 * of all of them together, and the [kinds] asked for are replaceable, one event per author.
 */
fun profileFetchFilters(
    relaysByAuthor: Map<String, Set<NormalizedRelayUrl>>,
    defaultRelays: Set<NormalizedRelayUrl>,
    kinds: List<Int>,
): Map<NormalizedRelayUrl, List<Filter>> = profileFilters(authorsByRelay(relaysByAuthor, defaultRelays), kinds)

/** The filters asking each relay for [kinds] of the authors listed for it, split so no filter carries too many. */
fun profileFilters(authorsByRelay: Map<NormalizedRelayUrl, List<String>>, kinds: List<Int>): Map<NormalizedRelayUrl, List<Filter>> = authorsByRelay.filterValues { it.isNotEmpty() }.mapValues { (_, authors) ->
    authors.chunked(PROFILE_AUTHORS_PER_FILTER).map { chunk -> Filter(kinds = kinds, authors = chunk) }
}

/** Which authors each relay is asked about: every author at [defaultRelays], and each at its own relays. */
fun authorsByRelay(
    relaysByAuthor: Map<String, Set<NormalizedRelayUrl>>,
    defaultRelays: Set<NormalizedRelayUrl>,
): Map<NormalizedRelayUrl, List<String>> {
    val result = LinkedHashMap<NormalizedRelayUrl, LinkedHashSet<String>>()
    relaysByAuthor.forEach { (author, ownRelays) ->
        (defaultRelays + ownRelays).forEach { relay -> result.getOrPut(relay) { LinkedHashSet() }.add(author) }
    }
    return result.mapValues { it.value.toList() }
}
