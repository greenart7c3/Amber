package com.greenart7c3.nostrsigner.common.nip55

import com.greenart7c3.nostrsigner.common.SignerType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Nip55ParsingTest {
    private val pubKey = "3bf0c63fcb93463407af97a5e5ee64fa883d107ef9e558472c4eb9aaaefa459d"

    @Test
    fun `parseNip55Uri rejects malformed percent escapes while parseNip55Extras keeps raw payload`() {
        assertThrows(IllegalArgumentException::class.java) {
            parseNip55Uri("nostrsigner:100%ig?type=nip44_encrypt&pubkey=$pubKey")
        }

        val extras = mapOf("type" to "nip44_encrypt", "pubkey" to pubKey)
        val parsed = parseNip55Extras("nostrsigner:100%20%ig") { extras[it] }
        assertEquals(SignerType.NIP44_ENCRYPT, parsed.type)
        assertEquals("100%20%ig", parsed.data)
    }

    @Test
    fun `parseNip55Uri reads query params and nip04 iv`() {
        val request = parseNip55Uri("nostrsigner:cipher?iv=abc&type=nip04_decrypt&PubKey=$pubKey&compressionType=gzip&returnType=event&kind=7&scope=s")!!

        assertEquals(SignerType.NIP04_DECRYPT, request.type)
        assertEquals("cipher?iv=abc", request.data)
        assertEquals(pubKey, request.pubKey)
        assertTrue(request.gzipCompression)
        assertTrue(request.returnEvent)
        assertEquals(7, request.nip44v3Kind)
        assertEquals("s", request.nip44v3Scope)
        assertNull(nip55RequestRejection(request.type, request.rawType, request.fromUri))
        assertNull(parseNip55Uri("nostrsigner:plain"))
        assertNull(parseNip55Uri("nostrsigner:cipher?iv=abc"))
    }

    @Test
    fun `parseNip55Uri preserves percent-encoded question marks in event and encryption payloads`() {
        val signUri = "nostrsigner:%7B%22kind%22%3A1%2C%22content%22%3A%22Is%20this%20working%3F%22%2C%22tags%22%3A%5B%5B%22r%22%2C%22https%3A%2F%2Fexample.com%2Fwatch%3Fv%3D1%26t%3D2%22%5D%5D%2C%22created_at%22%3A1765500000%7D?type=sign_event&returnType=signature&compressionType=none&callbackUrl=https%3A%2F%2Fexample.com%2F%23result%3D"
        val signRequest = parseNip55Uri(signUri)!!

        assertEquals(SignerType.SIGN_EVENT, signRequest.type)
        assertEquals("https://example.com/#result=", signRequest.callbackUrl)
        val event = parseNip55EventJson(signRequest.data)
        assertEquals(1, event.kind)
        assertEquals("Is this working?", event.content)
        assertArrayEquals(arrayOf("r", "https://example.com/watch?v=1&t=2"), event.tags[0])

        val nip44Request = parseNip55Uri("nostrsigner:hi%3F%20there?type=nip44_encrypt&pubkey=$pubKey")!!
        assertEquals(SignerType.NIP44_ENCRYPT, nip44Request.type)
        assertEquals("hi? there", nip44Request.data)

        val nip04EncryptRequest = parseNip55Uri("nostrsigner:hi%3F%20there?type=nip04_encrypt&pubkey=$pubKey")!!
        assertEquals(SignerType.NIP04_ENCRYPT, nip04EncryptRequest.type)
        assertEquals("hi? there", nip04EncryptRequest.data)
    }

    @Test
    fun `parseNip55Uri handles encoded and unencoded nip04 ciphertexts and callbackUrl question marks`() {
        val encodedNip04 = parseNip55Uri("nostrsigner:YWJj%2Bx%3D%3D%3Fiv%3DZGVm?type=nip04_decrypt&pubkey=$pubKey")!!
        assertEquals(SignerType.NIP04_DECRYPT, encodedNip04.type)
        assertEquals("YWJj+x==?iv=ZGVm", encodedNip04.data)

        val unencodedPlusNip04 = parseNip55Uri("nostrsigner:YWJj+x==?iv=ZGVm==&type=nip04_decrypt&pubkey=$pubKey")!!
        assertEquals(SignerType.NIP04_DECRYPT, unencodedPlusNip04.type)
        assertEquals("YWJj+x==?iv=ZGVm==", unencodedPlusNip04.data)

        val secondQuestionNip04 = parseNip55Uri("nostrsigner:cipher?iv=abc?type=nip04_decrypt&pubkey=$pubKey")!!
        assertEquals(SignerType.NIP04_DECRYPT, secondQuestionNip04.type)
        assertEquals("cipher?iv=abc", secondQuestionNip04.data)
        assertEquals(pubKey, secondQuestionNip04.pubKey)

        val callbackWithIv = parseNip55Uri("nostrsigner:%7B%22kind%22%3A1%7D?type=sign_event&callbackUrl=https://example.com/?iv=1")!!
        assertEquals(SignerType.SIGN_EVENT, callbackWithIv.type)
        assertEquals("""{"kind":1}""", callbackWithIv.data)
        assertEquals("https://example.com/?iv=1", callbackWithIv.callbackUrl)

        val callbackWithQuery = parseNip55Uri("nostrsigner:?type=get_public_key&callbackUrl=https://example.com/?event=")!!
        assertEquals(SignerType.GET_PUBLIC_KEY, callbackWithQuery.type)
        assertEquals("", callbackWithQuery.data)
        assertEquals("https://example.com/?event=", callbackWithQuery.callbackUrl)
    }

    @Test
    fun `nip55RequestRejection rejects invalid types and uri zap decrypt`() {
        assertNotNull(nip55RequestRejection(SignerType.INVALID, "bad", fromUri = false))
        assertNotNull(nip55RequestRejection(SignerType.DECRYPT_ZAP_EVENT, "decrypt_zap_event", fromUri = true))
        assertNull(nip55RequestRejection(SignerType.DECRYPT_ZAP_EVENT, "decrypt_zap_event", fromUri = false))
    }

    @Test
    fun `parseNip55Extras and web request detection work across all signer types`() {
        val extras = mapOf(
            "type" to "sign_psbt",
            "pubkey" to pubKey,
            "compression" to "gzip",
            "returnType" to "signature",
            "current_user" to pubKey,
            "kind" to "30078",
            "scope" to "app",
        )
        val parsed = parseNip55Extras("nostrsigner:hello%20world") { extras[it] }

        assertEquals(SignerType.SIGN_PSBT, parsed.type)
        assertEquals("hello%20world", parsed.data)
        assertTrue(parsed.gzipCompression)
        assertFalse(parsed.returnEvent)
        assertTrue(parsed.explicitSignatureOnly)
        assertTrue(parsed.currentUser!!.startsWith("npub1"))
        assertEquals("npub1abc", parseNip55PubKey("npub1abc"))
        assertNull(parseNip55PubKey("not-hex"))

        assertEquals(SignerType.SIGN_EVENT, parseNip55SignerType("sign_event"))
        assertEquals(SignerType.GET_PUBLIC_KEY, parseNip55SignerType("get_public_key"))
        assertEquals(SignerType.NIP04_ENCRYPT, parseNip55SignerType("nip04_encrypt"))
        assertEquals(SignerType.NIP44_DECRYPT, parseNip55SignerType("nip44_decrypt"))
        assertEquals(SignerType.NIP44_V3_ENCRYPT, parseNip55SignerType("nip44v3_encrypt"))
        assertEquals(SignerType.NIP44_V3_DECRYPT, parseNip55SignerType("nip44v3_decrypt"))
        assertEquals(SignerType.DECRYPT_ZAP_EVENT, parseNip55SignerType("decrypt_zap_event"))

        assertTrue(isNip55WebRequest(hasApplicationIdExtra = true, hasBrowsableCategory = false, referrerIsBrowser = false, typeExtra = "sign_event", dataString = null))
        assertFalse(isNip55WebRequest(hasApplicationIdExtra = false, hasBrowsableCategory = true, referrerIsBrowser = true, typeExtra = "sign_event", dataString = null))
        assertTrue(isNip55WebRequest(hasApplicationIdExtra = false, hasBrowsableCategory = false, referrerIsBrowser = false, typeExtra = null, dataString = "nostrsigner:x?type=sign_event"))
        assertFalse(isNip55WebRequest(hasApplicationIdExtra = false, hasBrowsableCategory = false, referrerIsBrowser = false, typeExtra = null, dataString = ""))
    }

    @Test
    fun `provider query options payload uri and utf8ByteLength handle edge cases`() {
        val appId = "com.greenart7c3.nostrsigner"
        val opts = parseNip55QueryOptions("content://$appId.SIGN_EVENT?payload_in_uri=1&accept_result_uri=true&return_type=event&retain_payload=1&flagonly")
        assertEquals("content://$appId.SIGN_EVENT", opts.baseUri)
        assertTrue(opts.payloadInUri)
        assertTrue(opts.acceptResultUri)
        assertEquals("event", opts.returnType)
        assertTrue(opts.retainPayload)
        assertFalse(parseNip55QueryOptions("content://$appId.PING").payloadInUri)

        val token = "0123456789abcdef0123456789abcdef"
        val uri = Nip55PayloadUri.buildPayloadUri(appId, token)
        assertEquals(token, Nip55PayloadUri.extractToken(uri, appId))
        assertNull(Nip55PayloadUri.extractToken("content://$appId.PAYLOADS/short", appId))
        assertNull(Nip55PayloadUri.extractToken("content://other.PAYLOADS/$token", appId))
        assertTrue(Nip55PayloadUri.isPayloadsCollectionUri("content://$appId.PAYLOADS", appId))
        assertTrue(Nip55PayloadUri.isPayloadsCollectionUri("content://$appId.PAYLOADS/", appId))
        assertFalse(Nip55PayloadUri.isPayloadsCollectionUri(uri, appId))

        val sample = "a\u00e9\u20ac\uD83D\uDE00"
        assertEquals(sample.toByteArray(Charsets.UTF_8).size.toLong(), utf8ByteLength(sample))
        assertEquals(3L, utf8ByteLength("\uD800"))
    }

    @Test
    fun `parseNip55Extras preserves percent escapes and plus signs in native sign_event and encryption payloads`() {
        val rawEventJson = """{"kind":1,"content":"https://example.com/my%20image.png %22quoted%22 1+1","tags":[["r","https://example.com/my%20image.png"]],"created_at":1765500000}"""
        val signExtras = mapOf("type" to "sign_event")
        val parsedSign = parseNip55Extras("nostrsigner:$rawEventJson") { signExtras[it] }

        assertEquals(SignerType.SIGN_EVENT, parsedSign.type)
        assertEquals(rawEventJson, parsedSign.data)
        val event = parseNip55EventJson(parsedSign.data)
        assertEquals(1, event.kind)
        assertEquals("https://example.com/my%20image.png %22quoted%22 1+1", event.content)
        assertArrayEquals(arrayOf("r", "https://example.com/my%20image.png"), event.tags[0])

        val payloads = listOf(
            "hello%20world",
            "quote%22here",
            "1+1",
            "1+1 %20",
        )
        listOf("nip04_encrypt", "nip44_encrypt", "nip44v3_encrypt").forEach { type ->
            val extras = mapOf("type" to type, "pubkey" to pubKey)
            payloads.forEach { payload ->
                val parsed = parseNip55Extras("nostrsigner:$payload") { extras[it] }
                assertEquals(payload, parsed.data)
            }
        }
    }

    @Test
    fun `parseNip55Extras and parseNip55Uri strip only the leading nostrsigner prefix`() {
        val extras = mapOf("type" to "nip44_encrypt", "pubkey" to pubKey)
        assertEquals(
            "see nostrsigner:abc",
            parseNip55Extras("nostrsigner:see nostrsigner:abc") { extras[it] }.data,
        )
        assertEquals(
            "nostrsigner:abc",
            parseNip55Extras("nostrsigner:nostrsigner:abc") { extras[it] }.data,
        )

        assertEquals(
            "see nostrsigner:abc",
            parseNip55Uri("nostrsigner:see%20nostrsigner%3Aabc?type=nip44_encrypt&pubkey=$pubKey")!!.data,
        )
        assertEquals(
            "nostrsigner:abc",
            parseNip55Uri("nostrsigner:nostrsigner:abc?type=nip44_encrypt&pubkey=$pubKey")!!.data,
        )
    }

    @Test
    fun `parseNip55Extras returns payloadOverride verbatim`() {
        val extras = mapOf("type" to "nip44_encrypt", "pubkey" to pubKey)
        val overridePayload = "nostrsigner:1+1 %20 %22"
        val parsed = parseNip55Extras(
            uri = "nostrsigner:ignored",
            payloadOverride = overridePayload,
        ) { extras[it] }

        assertEquals(overridePayload, parsed.data)
    }

    @Test
    fun `decodeNip55Payload decodes percent escapes while preserving plus signs and nostrsigner text`() {
        assertEquals("hello world", decodeNip55Payload("hello%20world"))
        assertEquals("foo=bar&baz=1", decodeNip55Payload("foo%3Dbar%26baz%3D1"))
        assertEquals("1+1=2", decodeNip55Payload("1+1%3D2"))
        assertEquals("nostrsigner:abc", decodeNip55Payload("nostrsigner:abc"))
        assertThrows(IllegalArgumentException::class.java) {
            decodeNip55Payload("100%ig")
        }
    }

    @Test
    fun `parseNip55EventJson parses lenient event fields and tags`() {
        val event = parseNip55EventJson("""{"kind":"1.0","content":"hi","tags":[["p",null,123],{}]}""")
        assertEquals(1, event.kind)
        assertEquals("hi", event.content)
        assertEquals("", event.id)
        assertEquals("", event.pubKey)
        assertEquals("", event.sig)
        assertArrayEquals(arrayOf("p", "", "123"), event.tags[0])
        assertEquals(0, event.tags[1].size)

        val nullContentEvent = parseNip55EventJson("""{"kind":1,"content":null}""")
        assertEquals("null", nullContentEvent.content)

        val objectContentEvent = parseNip55EventJson("""{"kind":1,"content":{"nested":true}}""")
        assertEquals("", objectContentEvent.content)
    }

    @Test
    fun `parseNip55SignerType maps unknown types to INVALID and web detection tolerates malformed percent escapes`() {
        assertEquals(SignerType.INVALID, parseNip55SignerType("not_a_real_type"))
        assertEquals(SignerType.INVALID, parseNip55SignerType(null))
        assertTrue(
            isNip55WebRequest(
                hasApplicationIdExtra = false,
                hasBrowsableCategory = false,
                referrerIsBrowser = false,
                typeExtra = null,
                dataString = "nostrsigner:%ZZ?type=sign_event",
            ),
        )
    }
}
