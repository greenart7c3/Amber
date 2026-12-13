package com.greenart7c3.nostrsigner.common.nip55

import com.greenart7c3.nostrsigner.common.SignerType
import java.net.URLEncoder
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
    fun `parseNip55Uri preserves question marks in event content and tag URLs`() {
        val event = """{"kind":1,"created_at":1700000000,"content":"Is this working?","tags":[["r","https://example.com/post?id=42"]]}"""
        val encoded = URLEncoder.encode(event, "utf-8").replace("+", "%20")
        val request = parseNip55Uri("nostrsigner:$encoded?type=sign_event&callbackUrl=https%3A%2F%2Fexample.com%2Fcallback%3Fid%3D7")!!

        assertEquals(event, request.data)
        assertEquals(SignerType.SIGN_EVENT, request.type)
        assertEquals("https://example.com/callback?id=7", request.callbackUrl)
    }

    @Test
    fun `parseNip55Uri preserves encoded question marks in nip44 plaintext`() {
        val request = parseNip55Uri("nostrsigner:hi%3F%20there?type=nip44_encrypt&pubkey=$pubKey")!!

        assertEquals("hi? there", request.data)
    }

    @Test
    fun `parseNip55Uri preserves encoded question marks in nip04 plaintext`() {
        val request = parseNip55Uri("nostrsigner:hi%3F%20there?type=nip04_encrypt&pubkey=$pubKey")!!

        assertEquals("hi? there", request.data)
    }

    @Test
    fun `parseNip55Uri preserves the encoded nip04 iv separator`() {
        val request = parseNip55Uri("nostrsigner:YWJj%2Bx%3D%3D%3Fiv%3DZGVm?type=nip04_decrypt&pubkey=$pubKey")!!

        assertEquals("YWJj+x==?iv=ZGVm", request.data)
    }

    @Test
    fun `parseNip55Uri rejects malformed percent escapes while parseNip55Extras falls back`() {
        assertThrows(IllegalArgumentException::class.java) {
            parseNip55Uri("nostrsigner:100%ig?type=nip44_encrypt&pubkey=$pubKey")
        }

        val extras = mapOf("type" to "nip44_encrypt", "pubkey" to pubKey)
        val parsed = parseNip55Extras("nostrsigner:100%20%ig", replacePlus = true) { extras[it] }
        assertEquals(SignerType.NIP44_ENCRYPT, parsed.type)
        assertEquals("100%20%ig", parsed.data)
    }

    @Test
    fun `parseNip55Uri reads query params and nip04 iv`() {
        val request = parseNip55Uri("nostrsigner:cipher?iv=abc&type=nip04_decrypt&PubKey=$pubKey&compressionType=gzip&returnType=event&kind=7&scope=s")!!

        assertEquals(SignerType.NIP04_DECRYPT, request.type)
        assertTrue(request.data.startsWith("cipher?iv=abc"))
        assertEquals(pubKey, request.pubKey)
        assertTrue(request.gzipCompression)
        assertTrue(request.returnEvent)
        assertEquals(7, request.nip44v3Kind)
        assertEquals("s", request.nip44v3Scope)
        assertNull(nip55RequestRejection(request.type, request.rawType, request.fromUri))
        assertNull(parseNip55Uri("nostrsigner:plain"))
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
        val parsed = parseNip55Extras("nostrsigner:hello%20world", replacePlus = true) { extras[it] }

        assertEquals(SignerType.SIGN_PSBT, parsed.type)
        assertEquals("hello world", parsed.data)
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
    fun `parseNip55EventJson parses lenient event fields and tags`() {
        val event = parseNip55EventJson("""{"kind":"1.0","content":"hi","tags":[["p",null,123],{}]}""")
        assertEquals(1, event.kind)
        assertEquals("hi", event.content)
        assertEquals("", event.id)
        assertEquals("", event.pubKey)
        assertEquals("", event.sig)
        assertArrayEquals(arrayOf("p", "", "123"), event.tags[0])
        assertEquals(0, event.tags[1].size)
    }
}
