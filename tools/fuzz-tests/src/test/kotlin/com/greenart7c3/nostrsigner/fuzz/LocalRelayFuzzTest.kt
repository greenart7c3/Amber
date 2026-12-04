package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.DictionaryEntries
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.relays.LocalRelayCommandHandler
import com.greenart7c3.nostrsigner.common.relays.LocalRelayEventStore
import com.greenart7c3.nostrsigner.common.relays.LocalRelayFilter
import com.greenart7c3.nostrsigner.common.relays.LocalRelayHandshakeResult
import com.greenart7c3.nostrsigner.common.relays.LocalRelayLimiters
import com.greenart7c3.nostrsigner.common.relays.LocalRelayProtocolError
import com.greenart7c3.nostrsigner.common.relays.LocalRelayStoredEvent
import com.greenart7c3.nostrsigner.common.relays.LocalRelayWire
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue

class LocalRelayFuzzTest {
    @FuzzTest
    @DictionaryEntries(
        "GET / HTTP/1.1\\x0d\\x0a", "OPTIONS / HTTP/1.1\\x0d\\x0a", "Host: 127.0.0.1\\x0d\\x0a", "Upgrade: websocket\\x0d\\x0a",
        "Connection: Upgrade\\x0d\\x0a", "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\\x0d\\x0a", "Sec-WebSocket-Version: 13\\x0d\\x0a",
        "Origin: https://example.com\\x0d\\x0a", "Accept: application/nostr+json\\x0d\\x0a", "\\x0d\\x0a\\x0d\\x0a",
    )
    fun fuzzHandshake(data: ByteArray) {
        val result = LocalRelayWire.processHandshake(ByteArrayInputStream(data))
        val response = when (result) {
            is LocalRelayHandshakeResult.Accepted -> result.response
            is LocalRelayHandshakeResult.RespondAndClose -> result.response
            LocalRelayHandshakeResult.Closed -> return
        }
        assertTrue(response.endsWith("\r\n\r\n"))
        val headerBlock = response.removeSuffix("\r\n\r\n")
        headerBlock.split("\r\n").forEach { line ->
            assertFalse(line.contains('\r'))
            assertFalse(line.contains('\n'))
        }
    }

    @FuzzTest
    fun fuzzWebSocketFrames(data: ByteArray) {
        val stream = ByteArrayInputStream(data)
        try {
            while (true) {
                val message = LocalRelayWire.nextTextMessageUntilClose(
                    input = stream,
                    onPing = {},
                    onClose = {},
                ) ?: break
                val utf8 = message.toByteArray(Charsets.UTF_8)
                assertTrue(message.length <= LocalRelayWire.MAX_MESSAGE_BYTES)
                assertTrue(utf8.size <= LocalRelayWire.MAX_MESSAGE_BYTES * 3)
                if (utf8.size <= 70_000) {
                    val encoded = ByteArrayOutputStream()
                    LocalRelayWire.writeFrame(encoded, LocalRelayWire.OP_TEXT, utf8)
                    assertTrue(encoded.size() >= utf8.size + 2)
                }
            }
        } catch (_: LocalRelayProtocolError) {
        } catch (_: EOFException) {
        }
    }

    @FuzzTest
    @DictionaryEntries("[\"EVENT\",", "[\"REQ\",", "[\"CLOSE\",", "\"ids\":", "\"authors\":", "\"kinds\":", "\"since\":", "\"until\":", "\"limit\":", "\"#p\":", "\"#e\":")
    fun fuzzRelayCommands(data: FuzzedDataProvider) {
        val store = LocalRelayEventStore()
        SAMPLE_EVENTS.forEach(store::addIfNew)
        val replies = mutableListOf<String>()
        var closed = false
        val handler = LocalRelayCommandHandler(
            connectionId = 1L,
            store = store,
            limiters = LocalRelayLimiters(),
            approvedSenders = { emptySet() },
            send = { replies += it },
            close = { closed = true },
        )

        val commandCount = data.consumeInt(1, 24)
        var nowMs = 1_700_000_000_000L
        repeat(commandCount) {
            if (closed || data.remainingBytes() == 0) return@repeat
            val text = if (it == commandCount - 1) data.consumeRemainingAsString() else data.consumeString(512)
            handler.handleCommand(text, nowMs)
            nowMs += 10L
            verifyFilterQuery(store, text)
        }

        assertTrue(handler.activeSubscriptionCount() <= LocalRelayCommandHandler.MAX_SUBSCRIPTIONS_PER_CLIENT)
        replies.forEach(::assertWellFormedReply)
    }

    @FuzzTest
    fun fuzzRelaySession(data: FuzzedDataProvider) {
        val session = RelaySession()
        var nowMs = 1_700_000_000_000L
        val steps = data.consumeInt(1, 32)
        repeat(steps) {
            if (session.closed || data.remainingBytes() == 0) return@repeat
            when (data.consumeInt(0, 4)) {
                0 -> session.publish(data.pickValue(SIGNED_EVENTS), nowMs)
                1 -> session.publishTampered(data.pickValue(SIGNED_EVENTS), data.consumeInt(0, 3), nowMs)
                2 -> session.subscribe(subscriptionId(data), List(data.consumeInt(1, 3)) { filterFrom(data) }, nowMs)
                3 -> session.unsubscribe(subscriptionId(data), nowMs)
                else -> session.raw(data.consumeString(256), nowMs)
            }
            nowMs += data.consumeLong(0, 120_000L)
        }
        session.verifyStoreHoldsOnlyValidEvents()
    }

    private class RelaySession {
        val store = LocalRelayEventStore().apply { SAMPLE_EVENTS.forEach(::addIfNew) }
        val replies = mutableListOf<String>()
        var closed = false
        val filtersEverSentPerSubscription = mutableMapOf<String, MutableList<LocalRelayFilter>>()
        val handler: LocalRelayCommandHandler = LocalRelayCommandHandler(
            connectionId = 7L,
            store = store,
            limiters = LocalRelayLimiters(),
            approvedSenders = { setOf(APPROVED_KEY.pubKey.toHexKey()) },
            send = { replies += it },
            close = { closed = true },
            onNewEvent = { handler.maybeDeliver(it) },
        )

        fun publish(event: Event, nowMs: Long) {
            val okReply = sendAndCollect("""["EVENT",${event.toJson()}]""", nowMs).single(::isOk)
            val accepted = okReply[2].jsonPrimitive.content.toBoolean()
            assertEquals(event.id, okReply[1].jsonPrimitive.content)
            if (event.pubKey == APPROVED_KEY.pubKey.toHexKey()) assertTrue(accepted, okReply.toString())
            if (!accepted) assertEquals("rate limited", okReply[3].jsonPrimitive.content)
        }

        fun publishTampered(event: Event, field: Int, nowMs: Long) {
            val original = AmberJson.parse(event.toJson()) as JsonObject
            val tampered = JsonObject(
                original.toMutableMap().apply {
                    when (field) {
                        0 -> put("content", JsonPrimitive(event.content + "!"))
                        1 -> put("created_at", JsonPrimitive(event.createdAt + 1))
                        2 -> put("kind", JsonPrimitive(event.kind + 1))
                        else -> put(
                            "tags",
                            buildJsonArray {
                                add(
                                    buildJsonArray {
                                        add(JsonPrimitive("t"))
                                        add(JsonPrimitive("x"))
                                    },
                                )
                            },
                        )
                    }
                },
            )
            sendAndCollect("""["EVENT",$tampered]""", nowMs).filter(::isOk).forEach { ok ->
                assertFalse(ok[2].jsonPrimitive.content.toBoolean(), "accepted a tampered event: $ok")
            }
        }

        fun subscribe(subId: String, filters: List<JsonObject>, nowMs: Long) {
            filtersEverSentPerSubscription.getOrPut(subId) { mutableListOf() } += filters.map(LocalRelayFilter::of)
            val command = buildJsonArray {
                add(JsonPrimitive("REQ"))
                add(JsonPrimitive(subId))
                filters.forEach { add(it) }
            }
            sendAndCollect(command.toString(), nowMs)
            val parsedFilters = filters.map(LocalRelayFilter::of)
            val matches = store.query(parsedFilters)
            assertTrue(matches.all { event -> parsedFilters.any { it.matches(event) } })
            parsedFilters.mapNotNull { it.limit }.maxOrNull()?.let { assertTrue(matches.size <= it) }
        }

        fun unsubscribe(subId: String, nowMs: Long) {
            sendAndCollect("""["CLOSE",${JsonPrimitive(subId)}]""", nowMs)
        }

        fun raw(text: String, nowMs: Long) {
            sendAndCollect(text, nowMs)
        }

        private fun sendAndCollect(text: String, nowMs: Long): List<JsonArray> {
            val before = replies.size
            handler.handleCommand(text, nowMs)
            val fresh = replies.subList(before, replies.size).map { reply ->
                assertWellFormedReply(reply)
                AmberJson.parse(reply) as JsonArray
            }
            fresh.filter { it.firstOrNull().stringValueOrNull() == "EVENT" }.forEach(::verifyDelivery)
            assertTrue(handler.activeSubscriptionCount() <= LocalRelayCommandHandler.MAX_SUBSCRIPTIONS_PER_CLIENT)
            return fresh
        }

        private fun verifyDelivery(reply: JsonArray) {
            val subId = reply[1].jsonPrimitive.content
            val raw = reply[2].toString()
            val event = Event.fromJson(raw)
            assertTrue(event.id in VALID_IDS, "delivered an event the relay never accepted: ${event.id}")
            val stored = LocalRelayStoredEvent(event.id, raw, event.createdAt, event.kind, event.pubKey, event.filterableTags())
            val sent = filtersEverSentPerSubscription[subId]
            assertNotNull(sent, "delivered on a subscription that was never opened: $subId")
            assertTrue(sent!!.any { it.matches(stored) }, "delivered an event no filter of $subId matches")
        }

        fun verifyStoreHoldsOnlyValidEvents() {
            store.query(listOf(LocalRelayFilter())).forEach { assertTrue(it.id in VALID_IDS) }
        }

        private fun isOk(reply: JsonArray) = reply.firstOrNull().stringValueOrNull() == "OK"
    }

    private fun subscriptionId(data: FuzzedDataProvider): String = data.pickValue(SUBSCRIPTION_IDS)

    private fun filterFrom(data: FuzzedDataProvider): JsonObject = buildJsonObject {
        if (data.consumeBoolean()) putJsonArray("ids") { add(JsonPrimitive(data.pickValue(VALID_IDS.toList()).take(data.consumeInt(1, 64)))) }
        if (data.consumeBoolean()) putJsonArray("authors") { add(JsonPrimitive(data.pickValue(AUTHORS).take(data.consumeInt(1, 64)))) }
        if (data.consumeBoolean()) putJsonArray("kinds") { add(JsonPrimitive(data.pickValue(KINDS))) }
        if (data.consumeBoolean()) put("since", data.consumeLong(BASE_CREATED_AT - 10, BASE_CREATED_AT + 1_000))
        if (data.consumeBoolean()) put("until", data.consumeLong(BASE_CREATED_AT - 10, BASE_CREATED_AT + 1_000))
        if (data.consumeBoolean()) put("limit", data.consumeInt(-1, 8))
        if (data.consumeBoolean()) putJsonArray("#p") { add(JsonPrimitive(PEER_KEY.pubKey.toHexKey())) }
    }

    private fun verifyFilterQuery(
        store: LocalRelayEventStore,
        text: String,
    ) {
        val parsed = try {
            AmberJson.parse(text)
        } catch (_: Exception) {
            return
        }
        val filters = parsed.asJsonArrayOrNull()
            ?.mapNotNull { it.asJsonObjectOrNull()?.let(LocalRelayFilter::of) }
            ?: parsed.asJsonObjectOrNull()?.let { listOf(LocalRelayFilter.of(it)) }
            ?: return

        if (filters.isNotEmpty()) {
            val matches = store.query(filters)
            assertTrue(matches.all { event -> filters.any { it.matches(event) } })
            filters.mapNotNull { it.limit }.maxOrNull()?.let { maxLimit ->
                assertTrue(matches.size <= maxLimit)
            }
        }
    }

    private companion object {
        val VALID_RELAY_REPLIES = setOf("EVENT", "OK", "EOSE", "NOTICE")
        const val BASE_CREATED_AT = 1_700_000_000L
        val APPROVED_KEY = KeyPair(ByteArray(32) { 3 })
        val UNAPPROVED_KEY = KeyPair(ByteArray(32) { 4 })
        val PEER_KEY = KeyPair(ByteArray(32) { 5 })
        val KINDS = listOf(0, 1, 24133, 22242, 30078)
        val SUBSCRIPTION_IDS = listOf("a", "b", "sub", "x".repeat(64), "")

        val SIGNED_EVENTS: List<Event> = listOf(APPROVED_KEY, UNAPPROVED_KEY).flatMap { key ->
            val signer = NostrSignerInternal(key).signerSync
            KINDS.mapIndexed { index, kind ->
                val tags = when (kind) {
                    24133 -> arrayOf(arrayOf("p", PEER_KEY.pubKey.toHexKey()))
                    30078 -> arrayOf(arrayOf("d", "amber"))
                    22242 -> arrayOf(arrayOf("relay", "ws://127.0.0.1:4869"), arrayOf("challenge", "c"))
                    else -> emptyArray()
                }
                signer.sign<Event>(BASE_CREATED_AT + index * 100L, kind, tags, "event $index")
            }
        }

        val SAMPLE_EVENTS = listOf(
            LocalRelayStoredEvent(
                id = "0".repeat(64),
                raw = """{"id":"${"0".repeat(64)}","pubkey":"${"1".repeat(64)}","created_at":1700000000,"kind":24133,"tags":[["p","${"2".repeat(64)}"]],"content":"","sig":"${"0".repeat(128)}"}""",
                createdAt = 1_700_000_000L,
                kind = 24133,
                pubKey = "1".repeat(64),
                filterableTags = mapOf("p" to listOf("2".repeat(64))),
            ),
            LocalRelayStoredEvent(
                id = "a".repeat(64),
                raw = """{"id":"${"a".repeat(64)}","pubkey":"${"b".repeat(64)}","created_at":1700000100,"kind":1,"tags":[["e","${"0".repeat(64)}"]],"content":"hi","sig":"${"a".repeat(128)}"}""",
                createdAt = 1_700_000_100L,
                kind = 1,
                pubKey = "b".repeat(64),
                filterableTags = mapOf("e" to listOf("0".repeat(64))),
            ),
        )

        val VALID_IDS: Set<String> = SIGNED_EVENTS.map { it.id }.toSet() + SAMPLE_EVENTS.map { it.id }
        val AUTHORS: List<String> = SIGNED_EVENTS.map { it.pubKey }.distinct() + SAMPLE_EVENTS.map { it.pubKey }

        fun assertWellFormedReply(reply: String) {
            val arr = AmberJson.parse(reply).asJsonArrayOrNull()
            assertNotNull(arr)
            assertTrue(arr!!.firstOrNull().stringValueOrNull() in VALID_RELAY_REPLIES)
        }

        fun Event.filterableTags(): Map<String, List<String>> = buildMap {
            for (tag in tags) {
                if (tag.size > 1 && tag[0].length == 1) merge(tag[0].lowercase(), listOf(tag[1])) { old, extra -> old + extra }
            }
        }
    }
}
