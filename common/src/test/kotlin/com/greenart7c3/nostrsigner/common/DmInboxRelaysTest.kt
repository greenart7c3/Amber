package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip01Core.tags.people.PTag
import com.vitorpamplona.quartz.nip17Dm.NIP17Factory
import com.vitorpamplona.quartz.nip17Dm.messages.ChatMessageEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DmInboxRelaysTest {
    private val signer = NostrSignerInternal(KeyPair())
    private val otherSigner = NostrSignerInternal(KeyPair())
    private val pubKey = signer.keyPair.pubKey.toHexKey()

    private fun relay(url: String): NormalizedRelayUrl = RelayUrlNormalizer.normalize(url)

    private fun signedEvent(
        kind: Int,
        createdAt: Long,
        tags: Array<Array<String>>,
        eventSigner: NostrSignerInternal = signer,
    ): Event = runBlocking {
        eventSigner.sign(EventTemplate<Event>(createdAt, kind, tags, ""))
    }

    private fun allowPublic(url: NormalizedRelayUrl): Boolean {
        val host = url.url.substringAfter("://").substringBefore("/").substringBefore(":")
        return !PrivateHosts.isLocalOrPrivateHost(host) && !PrivateHosts.isOnionHost(host)
    }

    @Test
    fun `default app relay urls are normalized ASCII and omit auth nostr1`() {
        assertEquals(
            listOf(
                "wss://bucket.coracle.social/",
                "wss://nrs.primal.net/",
                "wss://relay.nip46.com/",
            ),
            DEFAULT_APP_RELAY_URLS,
        )
        assertFalse(DEFAULT_APP_RELAY_URLS.any { it.contains("auth.nostr1.com") })
        DEFAULT_APP_RELAY_URLS.forEach { url ->
            assertTrue(isAsciiOnly(url))
            assertEquals(url, normalizeAsciiRelayUrlOrNull(url)?.url)
        }
    }

    @Test
    fun `phase 1 picks the newest verified kind 10050 event over stale or invalid copies`() = runBlocking {
        val older = signedEvent(
            kind = DM_RELAY_LIST_KIND,
            createdAt = 100,
            tags = arrayOf(arrayOf("relay", "wss://old.example.com")),
        )
        val newer = signedEvent(
            kind = DM_RELAY_LIST_KIND,
            createdAt = 200,
            tags = arrayOf(
                arrayOf("relay", "wss://inbox1.example.com"),
                arrayOf("relay", "wss://inbox2.example.com"),
                arrayOf("relay", "wss://inbox1.example.com/"),
            ),
        )
        val forged = Event(
            id = newer.id,
            pubKey = pubKey,
            createdAt = 300,
            kind = DM_RELAY_LIST_KIND,
            tags = arrayOf(arrayOf("relay", "wss://forged.example.com")),
            content = "",
            sig = newer.sig,
        )
        val wrongAuthor = signedEvent(
            kind = DM_RELAY_LIST_KIND,
            createdAt = 400,
            tags = arrayOf(arrayOf("relay", "wss://other.example.com")),
            eventSigner = otherSigner,
        )

        val resolved = resolveDmInboxRelays(
            pubKey = pubKey,
            discoveryRelays = setOf(relay("wss://indexer.example.com")),
            isAllowedUrl = ::allowPublic,
            fetch = { _, _ -> listOf(older, forged, wrongAuthor, newer) },
        )

        assertEquals(
            setOf(relay("wss://inbox1.example.com"), relay("wss://inbox2.example.com")),
            resolved,
        )
    }

    @Test
    fun `phase 2 queries unqueried NIP-65 write relays when phase 1 has no kind 10050`() = runBlocking {
        val indexer = relay("wss://indexer.example.com")
        val writeRelay = relay("wss://write.example.com")
        val readOnlyRelay = relay("wss://read.example.com")
        val nip65 = signedEvent(
            kind = NIP65_RELAY_LIST_KIND,
            createdAt = 150,
            tags = arrayOf(
                arrayOf("r", indexer.url, "write"),
                arrayOf("r", writeRelay.url, "write"),
                arrayOf("r", readOnlyRelay.url, "read"),
            ),
        )
        val dmList = signedEvent(
            kind = DM_RELAY_LIST_KIND,
            createdAt = 200,
            tags = arrayOf(arrayOf("relay", "wss://dm.example.com")),
        )
        val fetched = mutableListOf<Pair<Set<NormalizedRelayUrl>, Filter>>()

        val resolved = resolveDmInboxRelays(
            pubKey = pubKey,
            discoveryRelays = setOf(indexer),
            isAllowedUrl = ::allowPublic,
            fetch = { relays, filter ->
                fetched += relays to filter
                if (relays == setOf(indexer)) listOf(nip65) else listOf(dmList)
            },
        )

        assertEquals(setOf(relay("wss://dm.example.com")), resolved)
        assertEquals(2, fetched.size)
        assertEquals(setOf(writeRelay), fetched[1].first)
        assertEquals(listOf(DM_RELAY_LIST_KIND), fetched[1].second.kinds)
    }

    @Test
    fun `falls back to NIP-65 read relays when no kind 10050 exists anywhere`() = runBlocking {
        val indexer = relay("wss://indexer.example.com")
        val nip65 = signedEvent(
            kind = NIP65_RELAY_LIST_KIND,
            createdAt = 150,
            tags = arrayOf(
                arrayOf("r", "wss://read.example.com", "read"),
                arrayOf("r", "wss://both.example.com"),
                arrayOf("r", "wss://write.example.com", "write"),
            ),
        )

        val resolved = resolveDmInboxRelays(
            pubKey = pubKey,
            discoveryRelays = setOf(indexer),
            isAllowedUrl = ::allowPublic,
            fetch = { relays, _ ->
                if (relays == setOf(indexer)) listOf(nip65) else emptyList()
            },
        )

        assertEquals(
            setOf(relay("wss://read.example.com"), relay("wss://both.example.com")),
            resolved,
        )
    }

    @Test
    fun `filters disallowed private onion and non-ASCII URLs and caps at max relays`() = runBlocking {
        val manyTags = arrayOf(
            arrayOf("relay", "ws://127.0.0.1:8080"),
            arrayOf("relay", "ws://192.168.1.5:7777"),
            arrayOf("relay", "ws://example.onion"),
            arrayOf("relay", "ws://rñ:"),
            arrayOf("other", "wss://ignored.example.com"),
        ) + (1..10).map { arrayOf("relay", "wss://r$it.example.com") }.toTypedArray()
        val dmList = signedEvent(kind = DM_RELAY_LIST_KIND, createdAt = 100, tags = manyTags)

        val extracted = extractDmInboxRelays(dmList, ::allowPublic)

        assertEquals(MAX_DM_INBOX_RELAYS, extracted.size)
        assertEquals((1..MAX_DM_INBOX_RELAYS).map { relay("wss://r$it.example.com") }, extracted)
    }

    @Test
    fun `returns empty set when discovery relays are empty or unreachable`() = runBlocking {
        assertTrue(
            resolveDmInboxRelays(
                pubKey = pubKey,
                discoveryRelays = emptySet(),
                isAllowedUrl = ::allowPublic,
                fetch = { _, _ -> error("must not fetch") },
            ).isEmpty(),
        )
        assertTrue(
            resolveDmInboxRelays(
                pubKey = pubKey,
                discoveryRelays = setOf(relay("wss://indexer.example.com")),
                isAllowedUrl = ::allowPublic,
                fetch = { _, _ -> emptyList() },
            ).isEmpty(),
        )
    }

    @Test
    fun `newestVerifiedEventOfKind respects custom verify predicate`() {
        val event = signedEvent(kind = DM_RELAY_LIST_KIND, createdAt = 10, tags = emptyArray())
        assertNotNull(newestVerifiedEventOfKind(listOf(event), pubKey, DM_RELAY_LIST_KIND))
        assertNull(newestVerifiedEventOfKind(listOf(event), pubKey, DM_RELAY_LIST_KIND) { false })
    }

    @Test
    fun `wrapsForRecipient keeps only the target recipient wrap and falls back when absent`() = runBlocking {
        val developerPubKey = otherSigner.keyPair.pubKey.toHexKey()
        val template = ChatMessageEvent.build(msg = "report", to = listOf(PTag(developerPubKey)))
        val wraps = NIP17Factory().createMessageNIP17(template, signer).wraps
        assertEquals(2, wraps.size)

        val filtered = wrapsForRecipient(wraps, developerPubKey)
        assertEquals(1, filtered.size)
        assertEquals(developerPubKey, filtered.single().recipientPubKey())

        val unknownKey = "f".repeat(64)
        assertEquals(wraps, wrapsForRecipient(wraps, unknownKey))
    }

    @Test
    fun `falls back directly to NIP-65 read relays when all write relays were already queried in phase 1`() = runBlocking {
        val indexer = relay("wss://indexer.example.com")
        val readOnly = relay("wss://read-only.example.com")
        val nip65 = signedEvent(
            kind = NIP65_RELAY_LIST_KIND,
            createdAt = 150,
            tags = arrayOf(
                arrayOf("r", indexer.url, "write"),
                arrayOf("r", readOnly.url, "read"),
            ),
        )
        var fetchCalls = 0

        val resolved = resolveDmInboxRelays(
            pubKey = pubKey,
            discoveryRelays = setOf(indexer),
            isAllowedUrl = ::allowPublic,
            fetch = { _, _ ->
                fetchCalls++
                listOf(nip65)
            },
        )

        assertEquals(1, fetchCalls)
        assertEquals(setOf(readOnly), resolved)
    }
}
