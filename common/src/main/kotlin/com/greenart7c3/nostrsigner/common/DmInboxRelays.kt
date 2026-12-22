package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip59Giftwrap.wraps.GiftWrapEvent

const val DM_RELAY_LIST_KIND = 10050
const val NIP65_RELAY_LIST_KIND = 10002
const val MAX_DM_INBOX_RELAYS = 8

enum class Nip65Direction {
    READ,
    WRITE,
}

fun newestVerifiedEventOfKind(
    events: List<Event>,
    pubKey: String,
    kind: Int,
    verify: (Event) -> Boolean = { it.verify() },
): Event? = events
    .asSequence()
    .filter { it.kind == kind && it.pubKey == pubKey && verify(it) }
    .maxByOrNull { it.createdAt }

fun extractDmInboxRelays(
    event: Event,
    isAllowedUrl: (NormalizedRelayUrl) -> Boolean,
    maxRelays: Int = MAX_DM_INBOX_RELAYS,
): List<NormalizedRelayUrl> = event.tags
    .asSequence()
    .filter { it.size >= 2 && it[0] == "relay" }
    .mapNotNull { normalizeAsciiRelayUrlOrNull(it[1].trim()) }
    .filter(isAllowedUrl)
    .distinct()
    .take(maxRelays)
    .toList()

fun extractNip65Relays(
    event: Event,
    direction: Nip65Direction,
    isAllowedUrl: (NormalizedRelayUrl) -> Boolean,
    maxRelays: Int = MAX_DM_INBOX_RELAYS,
): List<NormalizedRelayUrl> = event.tags
    .asSequence()
    .filter { it.size >= 2 && it[0] == "r" }
    .filter { tag ->
        val marker = tag.getOrNull(2)?.trim()?.lowercase().orEmpty()
        when (direction) {
            Nip65Direction.READ -> marker.isEmpty() || marker == "read"
            Nip65Direction.WRITE -> marker.isEmpty() || marker == "write"
        }
    }
    .mapNotNull { normalizeAsciiRelayUrlOrNull(it[1].trim()) }
    .filter(isAllowedUrl)
    .distinct()
    .take(maxRelays)
    .toList()

suspend fun resolveDmInboxRelays(
    pubKey: String,
    discoveryRelays: Set<NormalizedRelayUrl>,
    isAllowedUrl: (NormalizedRelayUrl) -> Boolean,
    fetch: suspend (Set<NormalizedRelayUrl>, Filter) -> List<Event>,
    verify: (Event) -> Boolean = { it.verify() },
): Set<NormalizedRelayUrl> {
    if (discoveryRelays.isEmpty()) return emptySet()

    val phase1Events = fetch(
        discoveryRelays,
        Filter(
            kinds = listOf(DM_RELAY_LIST_KIND, NIP65_RELAY_LIST_KIND),
            authors = listOf(pubKey),
            limit = 4,
        ),
    )
    val phase1DmRelays = dmInboxRelaysFrom(phase1Events, pubKey, isAllowedUrl, verify)
    if (phase1DmRelays.isNotEmpty()) return phase1DmRelays

    val nip65Event = newestVerifiedEventOfKind(phase1Events, pubKey, NIP65_RELAY_LIST_KIND, verify)
        ?: return emptySet()
    val phase2Relays = extractNip65Relays(nip65Event, Nip65Direction.WRITE, isAllowedUrl).toSet() - discoveryRelays
    val phase2DmRelays = if (phase2Relays.isNotEmpty()) {
        dmInboxRelaysFrom(
            fetch(
                phase2Relays,
                Filter(
                    kinds = listOf(DM_RELAY_LIST_KIND),
                    authors = listOf(pubKey),
                    limit = 2,
                ),
            ),
            pubKey,
            isAllowedUrl,
            verify,
        )
    } else {
        emptySet()
    }
    return phase2DmRelays.ifEmpty {
        extractNip65Relays(nip65Event, Nip65Direction.READ, isAllowedUrl).toSet()
    }
}

fun wrapsForRecipient(
    wraps: List<GiftWrapEvent>,
    recipientPubKey: String,
): List<GiftWrapEvent> = wraps.filter { it.recipientPubKey() == recipientPubKey }.ifEmpty { wraps }

private fun dmInboxRelaysFrom(
    events: List<Event>,
    pubKey: String,
    isAllowedUrl: (NormalizedRelayUrl) -> Boolean,
    verify: (Event) -> Boolean,
): Set<NormalizedRelayUrl> = newestVerifiedEventOfKind(events, pubKey, DM_RELAY_LIST_KIND, verify)
    ?.let { extractDmInboxRelays(it, isAllowedUrl) }
    .orEmpty()
    .toSet()
