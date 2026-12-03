package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.APP_NAME_MAX
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.hasAmbiguousRelayTags
import com.greenart7c3.nostrsigner.common.isHexPubKey
import com.greenart7c3.nostrsigner.common.nip55.Nip55PayloadUri
import com.greenart7c3.nostrsigner.common.nip55.isNip55WebRequest
import com.greenart7c3.nostrsigner.common.nip55.nip55RequestRejection
import com.greenart7c3.nostrsigner.common.nip55.parseNip55EventJson
import com.greenart7c3.nostrsigner.common.nip55.parseNip55Extras
import com.greenart7c3.nostrsigner.common.nip55.parseNip55QueryOptions
import com.greenart7c3.nostrsigner.common.nip55.parseNip55Uri
import com.greenart7c3.nostrsigner.common.nip55.utf8ByteLength
import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue

class Nip55FuzzTest {
    @FuzzTest
    fun fuzzNip55Uri(data: FuzzedDataProvider) {
        val raw = data.consumeRemainingAsString()
        verifyNip55Uri(raw)
        verifyNip55Uri("nostrsigner:$raw")
    }

    @FuzzTest
    fun fuzzNip55Extras(data: FuzzedDataProvider) {
        val replacePlus = data.consumeBoolean()
        val extras = mapOf(
            "type" to data.consumeString(32),
            "pubKey" to data.consumeString(70).ifEmpty { null },
            "pubkey" to data.consumeString(70).ifEmpty { null },
            "callbackUrl" to data.consumeString(128).ifEmpty { null },
            "appName" to data.consumeString(128).ifEmpty { null },
            "compression" to data.consumeString(16).ifEmpty { null },
            "returnType" to data.consumeString(16).ifEmpty { null },
            "current_user" to data.consumeString(70).ifEmpty { null },
            "kind" to data.consumeString(16).ifEmpty { null },
            "scope" to data.consumeString(64).ifEmpty { null },
        )
        val uri = data.consumeRemainingAsString()
        val parsed = parseNip55Extras(uri = uri, replacePlus = replacePlus) { extras[it] }

        assertFalse(parsed.fromUri)
        assertTrue(parsed.appName.codePointCount(0, parsed.appName.length) <= APP_NAME_MAX)
        assertNoDisallowedChars(parsed.appName)
        parsed.currentUser?.let { assertTrue(it.startsWith("npub1")) }
        if (parsed.type == SignerType.INVALID) {
            assertNotNull(nip55RequestRejection(parsed.type, parsed.rawType, parsed.fromUri))
        }
    }

    @FuzzTest
    fun fuzzNip55EventJson(data: FuzzedDataProvider) {
        val json = data.consumeRemainingAsString()
        val event = try {
            parseNip55EventJson(json)
        } catch (_: SerializationException) {
            return
        } catch (_: IllegalArgumentException) {
            return
        } catch (_: NoSuchElementException) {
            return
        }

        hasAmbiguousRelayTags(event.kind, event.tags)
        val id = EventHasher.hashId(
            pubKey = event.pubKey.ifEmpty { FALLBACK_PUBKEY },
            createdAt = event.createdAt,
            kind = event.kind,
            tags = event.tags,
            content = event.content,
        )
        assertTrue(isHexPubKey(id))

        val again = parseNip55EventJson(
            buildJsonObject {
                put("id", event.id)
                put("pubkey", event.pubKey)
                put("created_at", event.createdAt)
                put("kind", event.kind)
                putJsonArray("tags") { event.tags.forEach { tag -> addJsonArray { tag.forEach { add(JsonPrimitive(it)) } } } }
                put("content", event.content)
                put("sig", event.sig)
            }.toString(),
        )
        assertEquals(event.id, again.id)
        assertEquals(event.pubKey, again.pubKey)
        assertEquals(event.createdAt, again.createdAt)
        assertEquals(event.kind, again.kind)
        assertTrue(event.tags.contentDeepEquals(again.tags))
        assertEquals(event.content, again.content)
        assertEquals(event.sig, again.sig)
    }

    @FuzzTest
    fun fuzzNip55ProviderQuery(data: FuzzedDataProvider) {
        val raw = data.consumeRemainingAsString()
        parseNip55QueryOptions(raw)
        parseNip55QueryOptions("content://$APP_ID.SIGN_EVENT?$raw")

        Nip55PayloadUri.isPayloadsCollectionUri(raw, APP_ID)
        verifyExtractedToken(Nip55PayloadUri.extractToken(raw, APP_ID))
        verifyExtractedToken(Nip55PayloadUri.extractToken("content://$APP_ID.PAYLOADS/$raw", APP_ID))

        val estimated = utf8ByteLength(raw)
        val actual = raw.toByteArray(Charsets.UTF_8).size.toLong()
        assertTrue(estimated >= actual)
        if (!hasLoneSurrogate(raw)) {
            assertEquals(actual, estimated)
        }
    }

    private fun verifyNip55Uri(uri: String) {
        isNip55WebRequest(
            hasApplicationIdExtra = false,
            hasBrowsableCategory = false,
            referrerIsBrowser = false,
            typeExtra = null,
            dataString = uri,
        )
        val parsed = try {
            parseNip55Uri(uri)
        } catch (_: IllegalArgumentException) {
            return
        } ?: return
        assertTrue(parsed.fromUri)
        assertTrue(parsed.appName.codePointCount(0, parsed.appName.length) <= APP_NAME_MAX)
        assertNoDisallowedChars(parsed.appName)
        val rejection = nip55RequestRejection(parsed.type, parsed.rawType, parsed.fromUri)
        if (parsed.type == SignerType.INVALID || parsed.type == SignerType.DECRYPT_ZAP_EVENT) {
            assertNotNull(rejection)
        }
    }

    private fun verifyExtractedToken(token: String?) {
        if (token == null) return
        assertEquals(32, token.length)
        assertTrue(token.all { it in '0'..'9' || it in 'a'..'f' })
        val rebuilt = Nip55PayloadUri.buildPayloadUri(APP_ID, token)
        assertEquals(token, Nip55PayloadUri.extractToken(rebuilt, APP_ID))
    }

    private fun assertNoDisallowedChars(value: String) {
        value.codePoints().forEach { cp ->
            assertFalse(Character.getType(cp).toByte() in DISALLOWED_TYPES)
        }
    }

    private fun hasLoneSurrogate(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= text.length || !Character.isLowSurrogate(text[i + 1])) return true
                i += 2
            } else if (Character.isLowSurrogate(c)) {
                return true
            } else {
                i++
            }
        }
        return false
    }

    private companion object {
        const val APP_ID = "com.greenart7c3.nostrsigner"
        val FALLBACK_PUBKEY = "a".repeat(64)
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
