package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.relays.MdnsResolver
import com.greenart7c3.nostrsigner.desktop.core.LocalSignerLines
import com.greenart7c3.nostrsigner.desktop.core.LocalSignerProtocol
import com.greenart7c3.nostrsigner.desktop.ui.DetailEvent
import java.io.ByteArrayInputStream
import java.nio.BufferUnderflowException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

class DesktopInputFuzzTest {
    @FuzzTest
    fun fuzzMdnsAnswers(data: FuzzedDataProvider) {
        val name = data.pickValue(MDNS_NAMES)
        val message = data.consumeRemainingAsBytes()
        val found = try {
            MdnsResolver.parseAnswers(message, name)
        } catch (_: IndexOutOfBoundsException) {
            return
        } catch (_: BufferUnderflowException) {
            return
        } catch (_: IllegalArgumentException) {
            return
        }
        found.forEach { address ->
            assertTrue(address.address.size == 4 || address.address.size == 16)
            assertEquals(name, address.hostName)
        }
    }

    @FuzzTest
    fun fuzzDetailEvent(data: FuzzedDataProvider) {
        val json = data.consumeRemainingAsString()
        val event = DetailEvent.parse(json) ?: return
        assertTrue(json.trimStart().startsWith("{"))
        assertTrue(event.createdAt >= 0 || json.contains("-"))
    }

    @FuzzTest
    fun fuzzLocalSignerLines(data: ByteArray) {
        val reader = ByteArrayInputStream(data)
        val expected = expectedLines(data)
        val actual = mutableListOf<String>()
        var tooLong = false
        try {
            while (true) actual += LocalSignerLines.next(reader) ?: break
        } catch (_: LocalSignerLines.LineTooLongException) {
            tooLong = true
        }
        assertEquals(expected.lines, actual)
        assertEquals(expected.tooLong, tooLong)
    }

    private class ExpectedLines(val lines: List<String>, val tooLong: Boolean)

    private fun expectedLines(data: ByteArray): ExpectedLines {
        val lines = mutableListOf<String>()
        var start = 0
        while (start <= data.size) {
            val newline = (start until data.size).firstOrNull { data[it] == '\n'.code.toByte() }
            val end = newline ?: data.size
            if (end - start > LocalSignerProtocol.MAX_LINE_BYTES) return ExpectedLines(lines, tooLong = true)
            val segment = String(data, start, end - start, Charsets.UTF_8)
            when {
                newline != null -> lines += segment.trimEnd('\r')
                end > start -> lines += segment
            }
            if (newline == null) break
            start = newline + 1
        }
        return ExpectedLines(lines, tooLong = false)
    }

    private companion object {
        val MDNS_NAMES = listOf("nas.local", "amber.local", "a.b.c.local")
    }
}
