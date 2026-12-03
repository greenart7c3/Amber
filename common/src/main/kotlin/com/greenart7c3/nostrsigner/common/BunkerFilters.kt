package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent

const val BUNKER_P_TAGS_PER_FILTER = 100

fun bunkerFilters(keysByRelay: Map<NormalizedRelayUrl, Set<String>>, since: Long): Map<NormalizedRelayUrl, List<Filter>> = keysByRelay.filterValues { it.isNotEmpty() }.mapValues { (_, keys) ->
    keys.chunked(BUNKER_P_TAGS_PER_FILTER).map { chunk ->
        Filter(
            kinds = listOf(NostrConnectEvent.KIND),
            tags = mapOf("p" to chunk),
            limit = chunk.size,
            since = since,
        )
    }
}
