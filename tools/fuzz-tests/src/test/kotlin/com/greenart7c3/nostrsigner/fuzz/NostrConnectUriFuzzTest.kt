package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.DictionaryEntries
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.APP_NAME_MAX
import com.greenart7c3.nostrsigner.common.CrashReports
import com.greenart7c3.nostrsigner.common.NostrConnectUri
import com.greenart7c3.nostrsigner.common.decodeQueryParamValue
import com.greenart7c3.nostrsigner.common.isAsciiOnly
import com.greenart7c3.nostrsigner.common.isHexPubKey
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.greenart7c3.nostrsigner.common.parseRequestedPermissions
import com.greenart7c3.nostrsigner.common.relayHostAndPort
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.commonsui.containsNip
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue

class NostrConnectUriFuzzTest {
    @FuzzTest
    fun fuzzParseNostrConnectUri(data: FuzzedDataProvider) {
        val raw = data.consumeRemainingAsString()
        checkParsedUri(raw)
        checkParsedUri("nostrconnect://$VALID_PUBKEY?$raw")
    }

    private fun checkParsedUri(raw: String) {
        val parsed = try {
            NostrConnectUri.parse(raw) { it.containsNip() }
        } catch (_: IllegalArgumentException) {
            return
        }

        assertTrue(isHexPubKey(parsed.clientPubKey))
        assertTrue(parsed.name.codePointCount(0, parsed.name.length) <= APP_NAME_MAX)
        assertNoDisallowedControlChars(parsed.name)
    }

    @FuzzTest
    @DictionaryEntries("wss://", "ws://", "relay.example.com", ":443", "/path", "[::1]", "xn--", "%2F", "?", "#", "@")
    fun fuzzRelayUrl(data: FuzzedDataProvider) {
        val normalized = normalizeAsciiRelayUrlOrNull(data.consumeRemainingAsString()) ?: return
        assertTrue(isAsciiOnly(normalized.url))
        assertEquals(normalized, normalizeAsciiRelayUrlOrNull(normalized.url))
    }

    @FuzzTest
    fun fuzzSanitizeAndRelayAuth(data: FuzzedDataProvider) {
        val maxLen = data.consumeInt(1, 128)
        val text = data.consumeString(512)
        val remainder = data.consumeRemainingAsString()

        val sanitized = sanitizeAppName(text, maxLen)
        assertTrue(sanitized.codePointCount(0, sanitized.length) <= maxLen)
        assertNoDisallowedControlChars(sanitized)

        decodeQueryParamValue(text)
        parseRequestedPermissions(text) { it.containsNip() }
        relayHostAndPort(remainder)

        val withSecret = "$text $SAMPLE_NSEC $VALID_PUBKEY amber_db_$SAMPLE_NSEC ${VALID_PUBKEY}\u030c $remainder"
        val redacted = CrashReports.redactKeys(withSecret)
        if (!text.contains(SAMPLE_NSEC) && !remainder.contains(SAMPLE_NSEC)) {
            assertFalse(redacted.contains(SAMPLE_NSEC))
        }
        if (!text.contains(VALID_PUBKEY) && !remainder.contains(VALID_PUBKEY)) {
            assertFalse(redacted.contains(VALID_PUBKEY))
        }
    }

    private fun assertNoDisallowedControlChars(value: String) {
        value.codePoints().forEach { cp ->
            val type = Character.getType(cp).toByte()
            assertFalse(type in DISALLOWED_TYPES)
        }
    }

    private companion object {
        val VALID_PUBKEY = "a".repeat(64)
        const val SAMPLE_NSEC = "nsec1vl029mgpspedva04g90vltkh6fvh240zqtv9k0t9af8935ke9laqsnlfe5"
        val DISALLOWED_TYPES = setOf(
            Character.CONTROL,
            Character.FORMAT,
            Character.PRIVATE_USE,
            Character.UNASSIGNED,
            Character.SURROGATE,
            Character.LINE_SEPARATOR,
            Character.PARAGRAPH_SEPARATOR,
        )
    }
}
