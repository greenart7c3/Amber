package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.RelayChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayCheckerTest {
    @Test
    fun bareHostsGetWss() {
        assertEquals("wss://relay.example.com/", RelayChecker.normalizeUserInput("relay.example.com")?.url)
    }

    @Test
    fun onionAndPrivateAddressesGetPlainWs() {
        assertEquals("ws://abcdef.onion/", RelayChecker.normalizeUserInput("abcdef.onion")?.url)
        assertEquals("ws://abcdef.onion:8080/", RelayChecker.normalizeUserInput("abcdef.onion:8080")?.url)
        assertTrue(RelayChecker.normalizeUserInput("192.168.1.5:4869")!!.url.startsWith("ws://"))
        assertTrue(RelayChecker.normalizeUserInput("10.0.0.5:7777")!!.url.startsWith("ws://"))
        assertTrue(RelayChecker.normalizeUserInput("100.64.0.10:4848")!!.url.startsWith("ws://"))
        assertTrue(RelayChecker.normalizeUserInput("umbrel.local:4848")!!.url.startsWith("ws://"))
        assertTrue(RelayChecker.normalizeUserInput("localhost:8080")!!.url.startsWith("ws://"))
        assertEquals("ws://[fd12:3456::1]/", RelayChecker.normalizeUserInput("fd12:3456::1")?.url)
    }

    @Test
    fun explicitSchemesAreKept() {
        assertEquals("wss://relay.example.com/", RelayChecker.normalizeUserInput("wss://relay.example.com")?.url)
        assertEquals("ws://relay.example.com/", RelayChecker.normalizeUserInput("ws://relay.example.com")?.url)
        assertEquals("wss://relay.example.com/", RelayChecker.normalizeUserInput("WSS://relay.example.com")?.url)
        assertEquals("ws://10.0.0.5:7777/", RelayChecker.normalizeUserInput("WS://10.0.0.5:7777")?.url)
    }

    @Test
    fun blankSlashAndNonWebsocketSchemesAreRejected() {
        assertNull(RelayChecker.normalizeUserInput(""))
        assertNull(RelayChecker.normalizeUserInput("   "))
        assertNull(RelayChecker.normalizeUserInput("/"))
        assertNull(RelayChecker.normalizeUserInput("https://10.0.0.1"))
    }

    @Test
    fun privateIpDetectionMatchesMobile() {
        assertTrue(RelayChecker.isPrivateIp("127.0.0.1:7777"))
        assertTrue(RelayChecker.isPrivateIp("172.20.0.3"))
        assertFalse(RelayChecker.isPrivateIp("relay.example.com"))
    }
}
