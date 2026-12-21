package com.greenart7c3.nostrsigner.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivateAddressTest {
    @Test
    fun `local and private-range hosts skip Tor`() {
        for (url in listOf(
            "ws://localhost:7777",
            "ws://localhost.:7777",
            "ws://relay.localhost:7777",
            "ws://umbrel.local:4848",
            "ws://umbrel.local.:4848",
            "ws://0.0.0.0:7777",
            "ws://10.0.0.5:7777",
            "ws://10.255.255.254/",
            "ws://100.64.0.10:4848",
            "ws://100.127.255.254/",
            "ws://127.0.0.1:4869/",
            "http://127.0.0.2/avatar.png",
            "ws://169.254.10.10:7777",
            "wss://192.168.1.5/",
            "https://172.16.0.1/dav/",
            "ws://172.31.255.255",
            "ws://[::1]:7777/",
            "ws://[fd12:3456::1]:7777/",
            "fd12:3456::1",
            "ws://[fe80::1]/",
            "ws://[::ffff:10.0.0.1]/",
            "192.168.1.5:7777",
            "10.0.0.5:7777",
            "100.64.0.10:4848",
            "localhost",
        )) {
            assertTrue(url, PrivateAddress.isPrivate(url))
        }
    }

    @Test
    fun `public hosts whose url only contains a private marker still use Tor`() {
        for (url in listOf(
            "https://attacker.example/pixel.png?localhost",
            "https://attacker.example/p.png?x=127.0.0.1",
            "https://localhost.attacker.example/pixel.png",
            "https://attacker.example/192.168.1.1.png",
            "https://172.16.attacker.example/x",
            "wss://attacker.example/localhost",
            "https://attacker.example\\@192.168.0.1/p.png",
            "https://attacker.example\\@10.0.0.1/p.png",
            "https://attacker.example\\@100.64.0.1/p.png",
            "https://attacker.example\\@umbrel.local/p.png",
            "https://192.168.0.1@attacker.example/",
            "https://10.0.0.1@attacker.example/",
            "https://dav.attacker.example/remote.php/localhost/",
        )) {
            assertFalse(url, PrivateAddress.isPrivate(url))
        }
    }

    @Test
    fun `public, DNS-rebindable, onion and malformed addresses are not private`() {
        for (url in listOf(
            "wss://relay.damus.io/",
            "https://100.63.255.255/",
            "https://100.128.0.1/",
            "https://172.32.0.1/",
            "https://172.15.0.1/",
            "https://192.169.0.1/",
            "wss://[2001:db8::1]/",
            "ws://nas.lan:4848",
            "ws://relay.home.arpa",
            "ws://relay.internal",
            "ws://abcdef.onion",
            "http://999.168.0.1/",
            "",
            "not a url",
        )) {
            assertFalse(url, PrivateAddress.isPrivate(url))
        }
    }

    @Test
    fun `onion and insecure detection match host policy`() {
        assertTrue(PrivateAddress.isOnion("ws://abcdef.onion"))
        assertTrue(PrivateAddress.isOnion("ws://abcdef.onion:8080/nostr"))
        assertTrue(PrivateAddress.isOnion("abcdef.onion:8080"))
        assertFalse(PrivateAddress.isOnion("wss://relay.damus.io"))

        assertTrue(PrivateAddress.isInsecure("ws://relay.example.com"))
        assertTrue(PrivateAddress.isInsecure("WS://relay.example.com"))
        assertTrue(PrivateAddress.isInsecure("ws://nas.lan:4848"))
        assertTrue(PrivateAddress.isInsecure("ws://relay.home.arpa"))
        assertFalse(PrivateAddress.isInsecure("wss://relay.example.com"))
        assertFalse(PrivateAddress.isInsecure("ws://abcdef.onion:8080/nostr"))
        assertFalse(PrivateAddress.isInsecure("ws://10.0.0.5:7777"))
        assertFalse(PrivateAddress.isInsecure("ws://100.64.0.10:4848"))
        assertFalse(PrivateAddress.isInsecure("ws://umbrel.local:4848"))
        assertFalse(PrivateAddress.isInsecure("ws://[fd12:3456::1]:7777"))
        assertFalse(PrivateAddress.isInsecure("relay.example.com"))
    }

    @Test
    fun `isLan matches LAN addresses and excludes loopback, onion, and public hosts`() {
        for (url in listOf(
            "ws://umbrel.local:4848/",
            "ws://10.0.0.5:7777/",
            "ws://100.64.0.10:4848/",
            "ws://169.254.10.10:7777/",
            "wss://192.168.1.5/",
            "ws://172.16.0.1:7777/",
            "ws://[fd12:3456::1]:7777/",
            "ws://[fe80::1]/",
            "ws://[::ffff:192.168.1.5]/",
        )) {
            assertTrue(url, PrivateAddress.isLan(url))
        }

        for (url in listOf(
            "ws://127.0.0.1:4869/",
            "ws://localhost:7777/",
            "ws://relay.localhost:7777/",
            "ws://0.0.0.0:7777/",
            "ws://[::1]:7777/",
            "ws://[::ffff:127.0.0.1]/",
            "ws://abcdef.onion:8080/",
            "wss://relay.damus.io/",
            "",
        )) {
            assertFalse(url, PrivateAddress.isLan(url))
        }
    }
}
