package com.greenart7c3.nostrsigner.common.relays

import com.greenart7c3.nostrsigner.common.AmberJson
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRelayCommandHandlerTest {
    private val keyPair = KeyPair()
    private val signer = NostrSignerInternal(keyPair)
    private val pubKey = keyPair.pubKey.toHexKey()

    private fun signedEvent(
        kind: Int = 1,
        tags: Array<Array<String>> = emptyArray(),
        content: String = "hello",
        createdAt: Long = TimeUtils.now(),
    ): Event = signer.signerSync.sign(createdAt, kind, tags, content)

    @Test
    fun `rejects non-array, empty array, unknown commands, and closes after malformed budget`() {
        val sent = mutableListOf<String>()
        var closed = false
        val limiters = LocalRelayLimiters(
            perConnectionCommand = SenderRateLimiter(capacity = 3, windowSeconds = 60, aggregateCapacity = 100),
        )
        val handler = LocalRelayCommandHandler(
            connectionId = 1L,
            store = LocalRelayEventStore(),
            limiters = limiters,
            approvedSenders = { emptySet() },
            send = { sent += it },
            close = { closed = true },
        )
        val now = 1_000_000L

        handler.handleCommand("{}", now)
        handler.handleCommand("[]", now)
        handler.handleCommand("""["UNKNOWN"]""", now)
        assertFalse(closed)
        assertEquals(3, sent.size)
        assertEquals("a command must be a non-empty array", AmberJson.parse(sent[0]).jsonArray[1].jsonPrimitive.content)
        assertEquals("a command must be a non-empty array", AmberJson.parse(sent[1]).jsonArray[1].jsonPrimitive.content)
        assertEquals("unknown command", AmberJson.parse(sent[2]).jsonArray[1].jsonPrimitive.content)

        handler.handleCommand("not-json", now)
        assertTrue(closed)
        assertEquals("rate limited", AmberJson.parse(sent[3]).jsonArray[1].jsonPrimitive.content)
    }

    @Test
    fun `rejects non-object events, unparseable events, tampered signatures, and rate limited senders`() {
        val sent = mutableListOf<String>()
        val limiters = LocalRelayLimiters(
            unapprovedEventSender = SenderRateLimiter(capacity = 1, windowSeconds = 60, aggregateCapacity = 100),
        )
        var approved = emptySet<String>()
        val handler = LocalRelayCommandHandler(
            connectionId = 2L,
            store = LocalRelayEventStore(),
            limiters = limiters,
            approvedSenders = { approved },
            send = { sent += it },
            close = {},
        )
        val now = 2_000_000L

        handler.handleCommand("""["EVENT","not-an-object"]""", now)
        assertFalse(AmberJson.parse(sent.last()).jsonArray[2].jsonPrimitive.boolean)
        assertEquals("invalid: event must be an object", AmberJson.parse(sent.last()).jsonArray[3].jsonPrimitive.content)

        handler.handleCommand("""["EVENT",{"id":"abc"}]""", now)
        assertFalse(AmberJson.parse(sent.last()).jsonArray[2].jsonPrimitive.boolean)
        assertEquals("invalid: event could not be parsed", AmberJson.parse(sent.last()).jsonArray[3].jsonPrimitive.content)

        val valid = signedEvent(content = "original")
        val tampered = Event(
            id = valid.id,
            pubKey = valid.pubKey,
            createdAt = valid.createdAt,
            kind = valid.kind,
            tags = valid.tags,
            content = "tampered",
            sig = valid.sig,
        )
        handler.handleCommand("""["EVENT",${tampered.toJson()}]""", now)
        assertFalse(AmberJson.parse(sent.last()).jsonArray[2].jsonPrimitive.boolean)
        assertEquals("invalid: id or signature verification failed", AmberJson.parse(sent.last()).jsonArray[3].jsonPrimitive.content)

        val second = signedEvent(content = "rate-limited")
        handler.handleCommand("""["EVENT",${second.toJson()}]""", now)
        assertFalse(AmberJson.parse(sent.last()).jsonArray[2].jsonPrimitive.boolean)
        assertEquals("rate limited", AmberJson.parse(sent.last()).jsonArray[3].jsonPrimitive.content)

        approved = setOf(pubKey)
        handler.handleCommand("""["EVENT",${second.toJson()}]""", now)
        assertTrue(AmberJson.parse(sent.last()).jsonArray[2].jsonPrimitive.boolean)
    }

    @Test
    fun `handles REQ validation, subscription limit, CLOSE, and tag filtering`() {
        val sent = mutableListOf<String>()
        val limiters = LocalRelayLimiters(
            perConnectionCommand = SenderRateLimiter(capacity = 25, windowSeconds = 60, aggregateCapacity = 100),
        )
        val store = LocalRelayEventStore()
        val delivered = mutableListOf<LocalRelayStoredEvent>()
        val handler = LocalRelayCommandHandler(
            connectionId = 3L,
            store = store,
            limiters = limiters,
            approvedSenders = { setOf(pubKey) },
            send = { sent += it },
            close = {},
            onNewEvent = { delivered += it },
        )
        val now = 3_000_000L

        handler.handleCommand("""["REQ",""]""", now)
        assertEquals("REQ needs a subscription id", AmberJson.parse(sent.last()).jsonArray[1].jsonPrimitive.content)

        val tagged = signedEvent(
            kind = 1,
            tags = arrayOf(arrayOf("p", "alice"), arrayOf("p", "bob"), arrayOf("longtag", "ignored"), arrayOf("x")),
            content = "tagged",
        )
        handler.handleCommand("""["EVENT",${tagged.toJson()}]""", now)
        assertEquals(1, delivered.size)

        handler.handleCommand("""["REQ","tag-match",{"#p":["bob"]}]""", now)
        assertEquals(1, handler.activeSubscriptionCount())
        assertTrue(sent.any { AmberJson.parse(it).jsonArray[0].jsonPrimitive.content == "EVENT" })

        val otherEvent = signedEvent(kind = 1, tags = arrayOf(arrayOf("e", "event-1")), content = "no-p-tag")
        handler.handleCommand("""["EVENT",${otherEvent.toJson()}]""", now)
        val storedOther = delivered.last()
        val sizeBefore = sent.size
        handler.maybeDeliver(storedOther)
        assertEquals(sizeBefore, sent.size)

        handler.handleCommand("""["CLOSE"]""", now)
        assertEquals(1, handler.activeSubscriptionCount())
        handler.handleCommand("""["CLOSE","tag-match"]""", now)
        assertEquals(0, handler.activeSubscriptionCount())

        repeat(LocalRelayCommandHandler.MAX_SUBSCRIPTIONS_PER_CLIENT) { idx ->
            handler.handleCommand("""["REQ","s$idx",{"kinds":[1]}]""", now)
        }
        assertEquals(LocalRelayCommandHandler.MAX_SUBSCRIPTIONS_PER_CLIENT, handler.activeSubscriptionCount())
        handler.handleCommand("""["REQ","overflow",{"kinds":[1]}]""", now)
        assertEquals("too many subscriptions", AmberJson.parse(sent.last()).jsonArray[1].jsonPrimitive.content)

        repeat(5) { idx ->
            handler.handleCommand("""["REQ","s0",{"kinds":[$idx]}]""", now)
        }
        assertEquals("rate limited", AmberJson.parse(sent.last()).jsonArray[1].jsonPrimitive.content)
    }

    @Test
    fun `LocalRelayWire covers closed handshake, 64-bit frames, tag filters, and store eviction`() {
        assertEquals(LocalRelayHandshakeResult.Closed, LocalRelayWire.processHandshake(ByteArrayInputStream(ByteArray(0))))

        val bigPayload = ByteArray(70_000) { (it and 0x7F).toByte() }
        val encoded = ByteArrayOutputStream()
        LocalRelayWire.writeFrame(encoded, LocalRelayWire.OP_TEXT, bigPayload)
        val bytes = encoded.toByteArray()
        assertEquals(0x81.toByte(), bytes[0])
        assertEquals(127.toByte(), bytes[1])
        assertEquals(2 + 8 + bigPayload.size, bytes.size)

        val filterNode = AmberJson.parse("""{"#p":["target"],"#e":["ref"],"#":[],"#bad":"not-array"}""").jsonObject
        val filter = LocalRelayFilter.of(filterNode)
        val matching = LocalRelayStoredEvent(
            id = "id1",
            raw = "{}",
            createdAt = 100L,
            kind = 1,
            pubKey = pubKey,
            filterableTags = mapOf("p" to listOf("target"), "e" to listOf("ref")),
        )
        val wrongTagValue = LocalRelayStoredEvent(
            id = "id2",
            raw = "{}",
            createdAt = 100L,
            kind = 1,
            pubKey = pubKey,
            filterableTags = mapOf("p" to listOf("other"), "e" to listOf("ref")),
        )
        val missingTag = LocalRelayStoredEvent(
            id = "id3",
            raw = "{}",
            createdAt = 100L,
            kind = 1,
            pubKey = pubKey,
            filterableTags = emptyMap(),
        )
        assertTrue(filter.matches(matching))
        assertFalse(filter.matches(wrongTagValue))
        assertFalse(filter.matches(missingTag))

        val store = LocalRelayEventStore()
        repeat(LocalRelayEventStore.MAX_EVENTS + 5) { idx ->
            assertTrue(
                store.addIfNew(
                    LocalRelayStoredEvent(
                        id = "ev-$idx",
                        raw = "{}",
                        createdAt = idx.toLong(),
                        kind = 1,
                        pubKey = pubKey,
                        filterableTags = emptyMap(),
                    ),
                ),
            )
        }
        val queried = store.query(listOf(LocalRelayFilter()))
        assertEquals(LocalRelayEventStore.MAX_EVENTS, queried.size)
        assertEquals("ev-5", queried.first().id)
        assertEquals("ev-${LocalRelayEventStore.MAX_EVENTS + 4}", queried.last().id)
    }
}
