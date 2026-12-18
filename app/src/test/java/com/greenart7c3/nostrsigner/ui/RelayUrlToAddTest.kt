package com.greenart7c3.nostrsigner.ui

import com.greenart7c3.nostrsigner.ui.actions.relayUrlToAdd
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class RelayUrlToAddTest {
    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.w(any<String>(), any<String>()) } returns 0
        every { android.util.Log.w(any<String>(), any<String>(), any()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(android.util.Log::class)
    }

    private fun added(url: String): String? = relayUrlToAdd(url)?.url

    @Test
    fun anExplicitSchemeIsKept() {
        assertEquals("wss://relay.example.com/", added("wss://relay.example.com"))
        assertEquals("ws://relay.example.com/", added("ws://relay.example.com"))
        assertEquals("wss://relay.example.com/", added("WSS://relay.example.com"))
        assertEquals("ws://10.0.0.5:7777/", added("WS://10.0.0.5:7777"))
    }

    @Test
    fun aBareHostGetsTls() {
        assertEquals("wss://relay.example.com/", added("relay.example.com"))
        assertEquals("wss://nas.lan/", added("nas.lan"))
    }

    @Test
    fun onionAndPrivateHostsGetPlainWebSocket() {
        val onion = "2gzyxa5ihm7nsggfxnu52rck2vv4rvmdlkiu3zzui5du4xyclen53wid.onion"
        assertEquals("ws://$onion/", added(onion))
        assertEquals("ws://$onion/", added("$onion/"))
        assertEquals("ws://$onion:8080/", added("$onion:8080"))
        assertEquals("ws://$onion/nostr", added("$onion/nostr"))
        assertEquals("ws://192.168.1.20:7777/", added("192.168.1.20:7777"))
        assertEquals("ws://10.0.0.5:7777/", added("  10.0.0.5:7777  "))
        assertEquals("ws://100.64.0.10:4848/", added("100.64.0.10:4848"))
        assertEquals("ws://umbrel.local:4848/", added("umbrel.local:4848"))
        assertEquals("ws://relay.localhost:7777/", added("relay.localhost:7777"))
        assertEquals("ws://[::1]:7777/", added("[::1]:7777"))
        assertEquals("ws://[fd12:3456::1]/", added("fd12:3456::1"))
    }

    @Test
    fun somethingThatIsNotARelayUrlIsRefused() {
        assertNull(added("https://relay.example.com"))
        assertNull(added("https://10.0.0.1"))
        assertNull(added(""))
        assertNull(added("   "))
        assertNull(added("/"))
    }
}
