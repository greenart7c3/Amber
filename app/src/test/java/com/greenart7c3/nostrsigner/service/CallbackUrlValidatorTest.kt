package com.greenart7c3.nostrsigner.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallbackUrlValidatorTest {
    @Test
    fun `null or blank callback resolves to Clipboard`() {
        assertEquals(CallbackDestination.Clipboard, parseCallbackDestination(null))
        assertEquals(CallbackDestination.Clipboard, parseCallbackDestination(""))
        assertEquals(CallbackDestination.Clipboard, parseCallbackDestination("   \t\n "))
    }

    @Test
    fun `valid https callback extracts origin host displayUrl and non-cleartext`() {
        val standard = parseCallbackDestination("https://client.example.com/cb?sig=") as CallbackDestination.WebUrl
        assertEquals("https://client.example.com/cb?sig=", standard.rawUrl)
        assertEquals("https://client.example.com", standard.origin)
        assertEquals("client.example.com", standard.host)
        assertEquals("https://client.example.com/cb?sig=", standard.displayUrl)
        assertFalse(standard.isCleartext)

        val customPort = parseCallbackDestination("https://client.example.com:8443/cb#event=") as CallbackDestination.WebUrl
        assertEquals("https://client.example.com:8443", customPort.origin)
        assertEquals("https://client.example.com:8443/cb#event=", customPort.displayUrl)
        assertFalse(customPort.isCleartext)
    }

    @Test
    fun `http loopback callbacks are not flagged cleartext while remote http callbacks are`() {
        val localhost = parseCallbackDestination("http://localhost:3000/cb?sig=") as CallbackDestination.WebUrl
        assertEquals("http://localhost:3000", localhost.origin)
        assertFalse(localhost.isCleartext)

        val ipv4Loopback = parseCallbackDestination("http://127.0.0.1:8080/cb") as CallbackDestination.WebUrl
        assertFalse(ipv4Loopback.isCleartext)

        val ipv6Loopback = parseCallbackDestination("http://[::1]:3000/cb") as CallbackDestination.WebUrl
        assertEquals("http://[::1]:3000", ipv6Loopback.origin)
        assertFalse(ipv6Loopback.isCleartext)

        val remoteHttp = parseCallbackDestination("http://insecure.invalid/cb?sig=") as CallbackDestination.WebUrl
        assertEquals("http://insecure.invalid", remoteHttp.origin)
        assertTrue(remoteHttp.isCleartext)
    }

    @Test
    fun `disallowed schemes backslash tricks and embedded userinfo are rejected`() {
        val rejected = listOf(
            "javascript:alert(1)",
            "intent://evil#Intent;scheme=https;end",
            "file:///etc/hosts",
            "content://com.example.provider/secret",
            "tel:+15551234567",
            "sms:+15551234567",
            "nostrsigner:?type=get_public_key",
            "myapp://callback?sig=",
            "https://trusted.com\\@evil.invalid/cb",
            "https://trusted.com@evil.invalid/cb",
            "https://user:pass@evil.invalid/cb",
            "https://@evil.invalid/cb",
            "https://evil.invalid/cb\nheader",
            "https://evil.invalid/cb with spaces",
        )
        rejected.forEach { raw ->
            val result = parseCallbackDestination(raw)
            assertTrue("Expected $raw to be rejected, got $result", result is CallbackDestination.Invalid)
        }
    }

    @Test
    fun `parseWebOrigin extracts http and https origins and ignores android-app referrers`() {
        assertEquals("https://site-a.invalid", parseWebOrigin("https://site-a.invalid/app?foo=bar"))
        assertEquals("https://site-a.invalid:8443", parseWebOrigin("https://site-a.invalid:8443/app"))
        assertEquals("http://localhost:3000", parseWebOrigin("http://localhost:3000/"))
        assertNull(parseWebOrigin("android-app://com.android.chrome"))
        assertNull(parseWebOrigin("javascript:alert(1)"))
        assertNull(parseWebOrigin("https://user@site-a.invalid/"))
        assertNull(parseWebOrigin(null as String?))
    }

    @Test
    fun `isOriginMismatch detects host port and scheme mismatches`() {
        val dest = parseCallbackDestination("https://site-a.invalid/cb?sig=")
        assertFalse(isOriginMismatch(null, dest))
        assertFalse(isOriginMismatch("https://site-a.invalid", CallbackDestination.Clipboard))
        assertFalse(isOriginMismatch("https://SITE-A.invalid", dest))
        assertTrue(isOriginMismatch("https://site-b.invalid", dest))
        assertTrue(isOriginMismatch("https://site-a.invalid:8443", dest))
        assertTrue(isOriginMismatch("http://site-a.invalid", dest))
    }
}
