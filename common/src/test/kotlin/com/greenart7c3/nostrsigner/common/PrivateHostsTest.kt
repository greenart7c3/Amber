package com.greenart7c3.nostrsigner.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateHostsTest {
    @Test
    fun `ipv4 private, cgnat, link-local, loopback and unspecified ranges are classified as local`() {
        listOf(
            "0.0.0.0",
            "10.0.0.0",
            "10.0.0.5",
            "10.255.255.255",
            "100.64.0.0",
            "100.101.102.103",
            "100.127.255.255",
            "127.0.0.1",
            "127.255.255.254",
            "169.254.0.1",
            "169.254.255.254",
            "172.16.0.0",
            "172.20.0.3",
            "172.31.255.255",
            "192.168.0.0",
            "192.168.1.5",
            "192.168.255.255",
        ).forEach { host ->
            assertTrue(host, PrivateHosts.isLocalOrPrivateHost(host))
        }
    }

    @Test
    fun `public and malformed ipv4 addresses are rejected`() {
        listOf(
            "0.0.0.1",
            "1.1.1.1",
            "8.8.8.8",
            "9.255.255.255",
            "11.0.0.0",
            "100.63.255.255",
            "100.128.0.0",
            "169.253.255.255",
            "169.255.0.0",
            "172.15.255.255",
            "172.32.0.0",
            "192.167.255.255",
            "192.169.0.0",
            "999.168.0.1",
            "010.0.0.1",
            "10.0.0",
            "10.0.0.1.2",
            "10.0.0.a",
            "10.0..1",
        ).forEach { host ->
            assertFalse(host, PrivateHosts.isLocalOrPrivateHost(host))
        }
    }

    @Test
    fun `ipv6 local, unique-local, link-local, site-local and ipv4-mapped private addresses are local`() {
        listOf(
            "::",
            "::1",
            "0:0:0:0:0:0:0:0",
            "0:0:0:0:0:0:0:1",
            "fc00::1",
            "fd00::1",
            "fd7a:115c:a1e0::1",
            "fe80::1",
            "febf::1",
            "fec0::1",
            "feff::1",
            "::ffff:10.0.0.1",
            "::ffff:100.64.0.1",
            "::ffff:127.0.0.1",
            "::ffff:192.168.1.5",
            "::ffff:a00:1",
            "0:0:0:0:0:ffff:10.0.0.1",
            "FD12:3456::1",
        ).forEach { host ->
            assertTrue(host, PrivateHosts.isLocalOrPrivateHost(host))
        }
    }

    @Test
    fun `public and malformed ipv6 addresses are rejected`() {
        listOf(
            "::2",
            "2001:db8::1",
            "2606:4700:4700::1111",
            "fbff::1",
            "fe00::1",
            "fe7f::1",
            "ff02::1",
            "::ffff:8.8.8.8",
            "::ffff:100.128.0.1",
            "::fffe:10.0.0.1",
            "fd00::1::1",
            "1:2:3:4:5:6:7::8",
            "1:2:3:4:5:6:7",
            ":::1",
            "1:::",
            "fd00::gggg",
            "fd00::12345",
            "::ffff:999.0.0.1",
            "10.0.0.1::1",
        ).forEach { host ->
            assertFalse(host, PrivateHosts.isLocalOrPrivateHost(host))
        }
    }

    @Test
    fun `localhost and mdns local hostnames are local while rebindable suffixes and onion are not`() {
        listOf(
            "localhost",
            "localhost.",
            "LocalHost",
            "relay.localhost",
            "relay.localhost.",
            "umbrel.local",
            "umbrel.local.",
            "my-node.local",
        ).forEach { host ->
            assertTrue(host, PrivateHosts.isLocalOrPrivateHost(host))
        }

        listOf(
            "",
            "...",
            ".local",
            "..local",
            "a..local",
            ".localhost",
            "..localhost",
            "relay.damus.io",
            "localhost.example.com",
            "local.example.com",
            "nas.lan",
            "relay.home",
            "relay.home.arpa",
            "relay.internal",
            "abcdef.onion",
        ).forEach { host ->
            assertFalse(host, PrivateHosts.isLocalOrPrivateHost(host))
        }
    }

    @Test
    fun `onion host and insecure url classification handle trailing dots and uppercase schemes`() {
        assertTrue(PrivateHosts.isOnionHost("abcdef.onion"))
        assertTrue(PrivateHosts.isOnionHost("ABCDEF.ONION."))
        assertFalse(PrivateHosts.isOnionHost(".onion"))
        assertFalse(PrivateHosts.isOnionHost("..onion"))
        assertFalse(PrivateHosts.isOnionHost("a..onion"))
        assertFalse(PrivateHosts.isOnionHost("onion.example.com"))
        assertFalse(PrivateHosts.isOnionHost(""))

        assertTrue(PrivateHosts.isInsecureRelayUrl("ws://relay.example.com", "relay.example.com"))
        assertTrue(PrivateHosts.isInsecureRelayUrl("  WS://relay.example.com  ", "relay.example.com"))
        assertTrue(PrivateHosts.isInsecureRelayUrl("ws://nas.lan:4848", "nas.lan"))
        assertTrue(PrivateHosts.isInsecureRelayUrl("ws://", null))
        assertFalse(PrivateHosts.isInsecureRelayUrl("wss://relay.example.com", "relay.example.com"))
        assertFalse(PrivateHosts.isInsecureRelayUrl("ws://abcdef.onion:8080/nostr", "abcdef.onion"))
        assertFalse(PrivateHosts.isInsecureRelayUrl("ws://10.0.0.5:7777", "10.0.0.5"))
        assertFalse(PrivateHosts.isInsecureRelayUrl("ws://100.64.0.10:4848", "100.64.0.10"))
        assertFalse(PrivateHosts.isInsecureRelayUrl("ws://umbrel.local:4848", "umbrel.local"))
        assertFalse(PrivateHosts.isInsecureRelayUrl("relay.example.com", "relay.example.com"))
    }

    @Test
    fun `httpFormForHostLookup handles schemes, bare hosts and unbracketed ipv6`() {
        assertEquals("https://relay.example.com/path", PrivateHosts.httpFormForHostLookup("WSS://relay.example.com/path"))
        assertEquals("http://10.0.0.5:7777", PrivateHosts.httpFormForHostLookup("  ws://10.0.0.5:7777  "))
        assertEquals("https://attacker.example/p", PrivateHosts.httpFormForHostLookup("https://attacker.example/p"))
        assertEquals("http://[fd12:3456::1]", PrivateHosts.httpFormForHostLookup("fd12:3456::1"))
        assertEquals("http://[fd12:3456::1]/nostr", PrivateHosts.httpFormForHostLookup("fd12:3456::1/nostr"))
        assertEquals("http://[::1]:7777", PrivateHosts.httpFormForHostLookup("[::1]:7777"))
        assertEquals("http://10.0.0.5:7777", PrivateHosts.httpFormForHostLookup("10.0.0.5:7777"))
        assertTrue(PrivateHosts.isUnbracketedIpv6("fd12:3456::1"))
        assertFalse(PrivateHosts.isUnbracketedIpv6("[fd12:3456::1]"))
        assertFalse(PrivateHosts.isUnbracketedIpv6("10.0.0.5:7777"))
    }

    @Test
    fun `normalizeUserRelayUrl assigns ws to local and onion hosts, wss to public hosts, and rejects invalid inputs`() {
        val hostOf: (String) -> String? = { raw ->
            val http = PrivateHosts.httpFormForHostLookup(raw)
            val afterScheme = http.substringAfter("://", "")
            val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            when {
                authority.startsWith("[") -> authority.substringAfter('[').substringBefore(']')
                else -> authority.substringBefore(':')
            }.let(PrivateHosts::normalizeHost)
        }

        assertEquals("ws://10.0.0.5:7777/", PrivateHosts.normalizeUserRelayUrl("  10.0.0.5:7777  ", hostOf)?.url)
        assertEquals("ws://100.64.0.10:4848/", PrivateHosts.normalizeUserRelayUrl("100.64.0.10:4848", hostOf)?.url)
        assertEquals("ws://umbrel.local:4848/", PrivateHosts.normalizeUserRelayUrl("umbrel.local:4848", hostOf)?.url)
        assertEquals("ws://relay.localhost:7777/", PrivateHosts.normalizeUserRelayUrl("relay.localhost:7777", hostOf)?.url)
        assertEquals("ws://abcdef.onion:8080/", PrivateHosts.normalizeUserRelayUrl("abcdef.onion:8080", hostOf)?.url)
        assertEquals("ws://abcdef.onion/nostr", PrivateHosts.normalizeUserRelayUrl("abcdef.onion/nostr", hostOf)?.url)
        assertEquals("ws://[::1]:7777/", PrivateHosts.normalizeUserRelayUrl("[::1]:7777", hostOf)?.url)
        assertEquals("ws://[fd12:3456::1]/", PrivateHosts.normalizeUserRelayUrl("fd12:3456::1", hostOf)?.url)
        assertEquals("ws://10.0.0.5:7777/", PrivateHosts.normalizeUserRelayUrl("WS://10.0.0.5:7777", hostOf)?.url)
        assertEquals("wss://relay.example.com/", PrivateHosts.normalizeUserRelayUrl("WSS://relay.example.com", hostOf)?.url)
        assertEquals("wss://nas.lan/", PrivateHosts.normalizeUserRelayUrl("nas.lan", hostOf)?.url)

        assertNull(PrivateHosts.normalizeUserRelayUrl("", hostOf))
        assertNull(PrivateHosts.normalizeUserRelayUrl("   ", hostOf))
        assertNull(PrivateHosts.normalizeUserRelayUrl("/", hostOf))
        assertNull(PrivateHosts.normalizeUserRelayUrl("https://10.0.0.1", hostOf))
        assertNull(PrivateHosts.normalizeUserRelayUrl("http://10.0.0.1:7777", hostOf))
    }

    @Test
    fun `isLanHost and isLanIpBytes include LAN ranges and mdns local while excluding loopback and public`() {
        listOf(
            "umbrel.local",
            "umbrel.local.",
            "my-node.local",
            "10.0.0.5",
            "100.64.0.1",
            "100.127.255.254",
            "169.254.1.1",
            "172.16.0.1",
            "172.31.255.255",
            "192.168.1.5",
            "fc00::1",
            "fd12:3456::1",
            "fe80::1",
            "fec0::1",
            "::ffff:10.0.0.1",
            "::ffff:100.64.0.1",
            "::ffff:169.254.1.1",
            "::ffff:192.168.1.5",
        ).forEach { host ->
            assertTrue(host, PrivateHosts.isLanHost(host))
        }

        listOf(
            "",
            ".local",
            "..local",
            "a..local",
            "localhost",
            "localhost.",
            "relay.localhost",
            "0.0.0.0",
            "127.0.0.1",
            "127.255.255.254",
            "::",
            "::1",
            "::ffff:127.0.0.1",
            "::ffff:0.0.0.0",
            "::ffff:8.8.8.8",
            "8.8.8.8",
            "2001:db8::1",
            "abcdef.onion",
            "relay.damus.io",
            "nas.lan",
        ).forEach { host ->
            assertFalse(host, PrivateHosts.isLanHost(host))
        }

        assertTrue(PrivateHosts.isLanIpBytes(byteArrayOf(192.toByte(), 168.toByte(), 1, 5)))
        assertTrue(PrivateHosts.isLanIpBytes(PrivateHosts.parseIpv6Bytes("fd12:3456::1")!!))
        assertTrue(PrivateHosts.isLanIpBytes(PrivateHosts.parseIpv6Bytes("::ffff:10.0.0.1")!!))
        assertFalse(PrivateHosts.isLanIpBytes(byteArrayOf(127, 0, 0, 1)))
        assertFalse(PrivateHosts.isLanIpBytes(byteArrayOf(0, 0, 0, 0)))
        assertFalse(PrivateHosts.isLanIpBytes(byteArrayOf(8, 8, 8, 8)))
        assertFalse(PrivateHosts.isLanIpBytes(PrivateHosts.parseIpv6Bytes("::1")!!))
        assertFalse(PrivateHosts.isLanIpBytes(PrivateHosts.parseIpv6Bytes("::ffff:127.0.0.1")!!))
        assertFalse(PrivateHosts.isLanIpBytes(byteArrayOf(10, 0, 0)))
    }
}
