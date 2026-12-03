package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.relays.LocalRelayEventStore
import com.greenart7c3.nostrsigner.common.relays.LocalRelayFilter
import com.greenart7c3.nostrsigner.common.relays.LocalRelayHandshakeResult
import com.greenart7c3.nostrsigner.common.relays.LocalRelayProtocolError
import com.greenart7c3.nostrsigner.common.relays.LocalRelayStoredEvent
import com.greenart7c3.nostrsigner.common.relays.LocalRelayWire
import java.io.ByteArrayInputStream
import java.io.EOFException
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue

class LocalRelayFuzzTest {
    @FuzzTest
    fun fuzzHandshake(data: ByteArray) {
        val result = LocalRelayWire.processHandshake(ByteArrayInputStream(data))
        val response = when (result) {
            is LocalRelayHandshakeResult.Accepted -> result.response
            is LocalRelayHandshakeResult.Rejected -> result.response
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
                assertTrue(message.length <= LocalRelayWire.MAX_MESSAGE_BYTES)
            }
        } catch (_: LocalRelayProtocolError) {
        } catch (_: EOFException) {
        }
    }

    @FuzzTest
    fun fuzzRelayCommands(data: FuzzedDataProvider) {
        val store = LocalRelayEventStore()
        store.addIfNew(SAMPLE_EVENT)

        val text = data.consumeRemainingAsString()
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
            assertTrue(matches.size <= 1)
        }
    }

    private companion object {
        val SAMPLE_EVENT = LocalRelayStoredEvent(
            id = "0".repeat(64),
            raw = "{}",
            createdAt = 1_700_000_000L,
            kind = 24133,
            pubKey = "1".repeat(64),
            filterableTags = mapOf("p" to listOf("2".repeat(64))),
        )
    }
}
