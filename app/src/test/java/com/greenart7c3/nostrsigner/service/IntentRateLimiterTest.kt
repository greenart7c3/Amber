package com.greenart7c3.nostrsigner.service

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.greenart7c3.nostrsigner.common.SignerType
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntentRateLimiterTest {
    private var now = 0L
    private var config = IntentRateLimiter.Config(enabled = true, maxPerWindow = 3, windowSeconds = 10)
    private val limiter = IntentRateLimiter(config = { config }, clock = { now })

    private fun key(pkg: String = "com.example.app", type: String = SignerType.SIGN_EVENT.name, kind: Int? = null) = IntentRateLimiter.BucketKey(pkg, type, kind)

    @Test
    fun `allows requests up to the limit and blocks after`() {
        val k = key()
        repeat(3) { assertTrue(limiter.checkAndRecord(k)) }
        assertFalse(limiter.checkAndRecord(k))
        assertFalse(limiter.checkAndRecord(k))
    }

    @Test
    fun `sliding window drops expired timestamps`() {
        val k = key()
        repeat(3) { assertTrue(limiter.checkAndRecord(k)) }
        assertFalse(limiter.checkAndRecord(k))

        now += 10_000L
        assertTrue(limiter.checkAndRecord(k))
    }

    @Test
    fun `different types use separate buckets`() {
        val signEvent = key(type = SignerType.SIGN_EVENT.name)
        val getPubKey = key(type = SignerType.GET_PUBLIC_KEY.name)

        repeat(3) { assertTrue(limiter.checkAndRecord(signEvent)) }
        assertFalse(limiter.checkAndRecord(signEvent))

        assertTrue(limiter.checkAndRecord(getPubKey))
    }

    @Test
    fun `different event kinds use separate buckets for SIGN_EVENT`() {
        val kind1 = key(kind = 1)
        val kind22242 = key(kind = 22242)

        repeat(3) { assertTrue(limiter.checkAndRecord(kind1)) }
        assertFalse(limiter.checkAndRecord(kind1))

        repeat(3) { assertTrue(limiter.checkAndRecord(kind22242)) }
        assertFalse(limiter.checkAndRecord(kind22242))
    }

    @Test
    fun `different callers use separate buckets`() {
        val appA = key(pkg = "com.a")
        val appB = key(pkg = "com.b")

        repeat(3) { assertTrue(limiter.checkAndRecord(appA)) }
        assertFalse(limiter.checkAndRecord(appA))
        assertTrue(limiter.checkAndRecord(appB))
    }

    @Test
    fun `unknown package bucket has a tighter limit`() {
        val unknown = key(pkg = IntentRateLimiter.UNKNOWN_PACKAGE)
        repeat(3) { assertTrue(limiter.checkAndRecord(unknown)) }
        assertFalse(limiter.checkAndRecord(unknown))
    }

    @Test
    fun `disabled flag short-circuits to allow everything`() {
        config = IntentRateLimiter.Config(enabled = false, maxPerWindow = 1, windowSeconds = 10)
        val k = key()
        repeat(100) { assertTrue(limiter.checkAndRecord(k)) }
    }

    @Test
    fun `toast shown at most once per window per key`() {
        val k = key()
        assertTrue(limiter.shouldShowToast(k))
        assertFalse(limiter.shouldShowToast(k))

        now += 10_000L
        assertTrue(limiter.shouldShowToast(k))
    }

    @Test
    fun `toast throttling is per key`() {
        val a = key(pkg = "com.a")
        val b = key(pkg = "com.b")
        assertTrue(limiter.shouldShowToast(a))
        assertTrue(limiter.shouldShowToast(b))
        assertFalse(limiter.shouldShowToast(a))
        assertFalse(limiter.shouldShowToast(b))
    }

    @Test
    fun `bucket key equality ignores reference identity`() {
        val a = IntentRateLimiter.BucketKey("pkg", SignerType.SIGN_EVENT.name, 1)
        val b = IntentRateLimiter.BucketKey("pkg", SignerType.SIGN_EVENT.name, 1)
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }

    private fun intentOfType(type: String): Intent {
        val extras = mockk<Bundle>()
        every { extras.getString(any()) } returns null
        every { extras.getString("type") } returns type
        return mockk<Intent>(relaxed = true).also { every { it.extras } returns extras }
    }

    @Test
    fun `every NIP-55 request type gets a bucket`() {
        val types = mapOf(
            "sign_event" to SignerType.SIGN_EVENT,
            "get_public_key" to SignerType.GET_PUBLIC_KEY,
            "nip04_encrypt" to SignerType.NIP04_ENCRYPT,
            "nip04_decrypt" to SignerType.NIP04_DECRYPT,
            "nip44_encrypt" to SignerType.NIP44_ENCRYPT,
            "nip44_decrypt" to SignerType.NIP44_DECRYPT,
            "nip44v3_encrypt" to SignerType.NIP44_V3_ENCRYPT,
            "nip44v3_decrypt" to SignerType.NIP44_V3_DECRYPT,
            "decrypt_zap_event" to SignerType.DECRYPT_ZAP_EVENT,
            "sign_psbt" to SignerType.SIGN_PSBT,
        )
        types.forEach { (name, type) ->
            assertEquals(name, IntentRateLimiter.BucketKey("com.app", type.name, null), IntentRateLimitInspector.inspect(intentOfType(name), "com.app"))
        }
    }

    @Test
    fun `an unknown request type gets no bucket`() {
        assertNull(IntentRateLimitInspector.inspect(intentOfType("nope"), "com.app"))
    }

    @Test
    fun `large inline sign_event skips JSON parsing on UI thread and still extracts bucket`() {
        val largeUri = mockk<Uri>()
        val hugeContent = "a".repeat(IntentRateLimitInspector.MAX_INSPECT_CHARS + 1_024)
        every { largeUri.toString() } returns """nostrsigner:{"kind":1,"content":"$hugeContent"}"""
        val intent = intentOfType("sign_event").also {
            every { it.data } returns largeUri
        }

        val bucket = IntentRateLimitInspector.inspect(intent, "com.app")
        assertEquals(IntentRateLimiter.BucketKey("com.app", SignerType.SIGN_EVENT.name, null), bucket)
    }

    @Test
    fun `large web URI extracts type from trailing query without decoding the body`() {
        val largeUri = mockk<Uri>()
        val hugeBody = "x".repeat(IntentRateLimitInspector.MAX_INSPECT_CHARS + 1_024)
        every { largeUri.toString() } returns "nostrsigner:$hugeBody?type=nip44_encrypt&pubkey=abc"
        val intent = mockk<Intent>(relaxed = true).also {
            every { it.extras } returns null
            every { it.data } returns largeUri
        }

        val bucket = IntentRateLimitInspector.inspect(intent, "com.browser")
        assertEquals(IntentRateLimiter.BucketKey("com.browser", SignerType.NIP44_ENCRYPT.name, null), bucket)
    }

    @Test
    fun `web sign_event URI with percent-encoded question mark still resolves type and event kind`() {
        val uri = mockk<Uri>()
        every { uri.toString() } returns "nostrsigner:%7B%22kind%22%3A1%2C%22content%22%3A%22Is%20this%20working%3F%22%2C%22tags%22%3A%5B%5D%2C%22created_at%22%3A1765500000%7D?type=sign_event&returnType=signature"
        val intent = mockk<Intent>(relaxed = true).also {
            every { it.extras } returns null
            every { it.data } returns uri
        }

        val bucket = IntentRateLimitInspector.inspect(intent, null)
        assertEquals(IntentRateLimiter.BucketKey(IntentRateLimiter.UNKNOWN_PACKAGE, SignerType.SIGN_EVENT.name, 1), bucket)
    }

    @Test
    fun `native sign_event intent with unencoded question mark still resolves event kind`() {
        val uri = mockk<Uri>()
        every { uri.toString() } returns """nostrsigner:{"kind":1,"content":"Is this working?"}"""
        val intent = intentOfType("sign_event").also {
            every { it.data } returns uri
        }

        val bucket = IntentRateLimitInspector.inspect(intent, "com.app")
        assertEquals(IntentRateLimiter.BucketKey("com.app", SignerType.SIGN_EVENT.name, 1), bucket)
    }

    @Test
    fun `native sign_event intent with percent escapes in content still resolves event kind`() {
        val uri = mockk<Uri>()
        every { uri.toString() } returns """nostrsigner:{"kind":1,"content":"https://example.com/my%20image.png %22quoted%22"}"""
        val intent = intentOfType("sign_event").also {
            every { it.data } returns uri
        }

        val bucket = IntentRateLimitInspector.inspect(intent, "com.app")
        assertEquals(IntentRateLimiter.BucketKey("com.app", SignerType.SIGN_EVENT.name, 1), bucket)
    }

    @Test
    fun `web nip04_decrypt URIs with unencoded iv resolve type`() {
        listOf(
            "nostrsigner:cipher?iv=abc&type=nip04_decrypt&pubkey=abc",
            "nostrsigner:cipher?iv=abc?type=nip04_decrypt&pubkey=abc",
        ).forEach { raw ->
            val uri = mockk<Uri>()
            every { uri.toString() } returns raw
            val intent = mockk<Intent>(relaxed = true).also {
                every { it.extras } returns null
                every { it.data } returns uri
            }

            val bucket = IntentRateLimitInspector.inspect(intent, "com.browser")
            assertEquals(raw, IntentRateLimiter.BucketKey("com.browser", SignerType.NIP04_DECRYPT.name, null), bucket)
        }
    }

    @Test
    fun `corrupt intent extras are ignored safely`() {
        val intent = mockk<Intent>(relaxed = true).also {
            every { it.extras } throws RuntimeException("BadParcelableException")
            every { it.data } returns null
        }
        assertNull(IntentRateLimitInspector.inspect(intent, "com.app"))
    }
}
