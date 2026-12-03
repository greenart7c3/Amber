package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl

const val PROFILE_AUTHORS_PER_FILTER = 100

fun profileFetchFilters(
    relaysByAuthor: Map<String, Set<NormalizedRelayUrl>>,
    defaultRelays: Set<NormalizedRelayUrl>,
    kinds: List<Int>,
): Map<NormalizedRelayUrl, List<Filter>> = profileFilters(authorsByRelay(relaysByAuthor, defaultRelays), kinds)

fun profileFilters(authorsByRelay: Map<NormalizedRelayUrl, List<String>>, kinds: List<Int>): Map<NormalizedRelayUrl, List<Filter>> = authorsByRelay.filterValues { it.isNotEmpty() }.mapValues { (_, authors) ->
    authors.chunked(PROFILE_AUTHORS_PER_FILTER).map { chunk -> Filter(kinds = kinds, authors = chunk) }
}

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
