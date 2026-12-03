package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue

class LocalRelayFuzzTest {
    @FuzzTest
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
        replies.forEach { reply ->
            val arr = AmberJson.parse(reply).asJsonArrayOrNull()
            assertNotNull(arr)
            assertTrue(arr!!.firstOrNull().stringValueOrNull() in VALID_RELAY_REPLIES)
        }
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
    }
}
