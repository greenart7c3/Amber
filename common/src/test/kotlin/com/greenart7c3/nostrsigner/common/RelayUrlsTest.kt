package com.greenart7c3.nostrsigner.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayUrlsTest {
    @Test(timeout = 5_000)
    fun `a non-ASCII host that hangs the Quartz normalizer is refused at once`() {
        assertNull(normalizeAsciiRelayUrlOrNull("ws://rñ:"))
        assertNull(normalizeAsciiRelayUrlOrNull("wss://aÉ:80"))
    }

    @Test
    fun `an ASCII relay URL is normalized as Quartz does`() {
        assertEquals("wss://relay.example.com/", normalizeAsciiRelayUrlOrNull("wss://Relay.Example.com")?.url)
        assertEquals("wss://xn--caf-dma.example/", normalizeAsciiRelayUrlOrNull("wss://xn--caf-dma.example")?.url)
    }

    @Test
    fun `only text below U+0080 counts as ASCII`() {
        assertTrue(isAsciiOnly("wss://relay.example.com:443/path?x=1"))
        assertFalse(isAsciiOnly("wss://café.example"))
        assertFalse(isAsciiOnly("wss://\u0000\u0080"))
    }

    @Test(timeout = 5_000)
    fun `a nostrconnect URI with such a relay still parses without it`() {
        val uri = NostrConnectUri.parse("nostrconnect://${"a".repeat(64)}?relay=wss://r%C3%B1:&relay=wss://relay.example.com&name=x") { true }
        assertEquals(listOf("wss://relay.example.com/"), uri.relays.map { it.url })
    }

    @Test
    fun `a bunker URI is flagged when a relay param is non-ASCII raw or once decoded`() {
        assertTrue(hasNonAsciiRelayParam("bunker://${"a".repeat(64)}?relay=wss://r\u00f1:&secret=s"))
        assertTrue(hasNonAsciiRelayParam("bunker://${"a".repeat(64)}?relay=wss%3A%2F%2Fr%C3%B1%3A&secret=s"))
        assertFalse(hasNonAsciiRelayParam("bunker://${"a".repeat(64)}?relay=wss%3A%2F%2Frelay.example.com&secret=\u00f1"))
    }
}
