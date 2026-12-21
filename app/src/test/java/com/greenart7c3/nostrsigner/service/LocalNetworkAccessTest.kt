package com.greenart7c3.nostrsigner.service

import android.content.Context
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class LocalNetworkAccessTest {
    @After
    fun tearDown() {
        LocalNetworkAccess.clearBlockedHosts()
        LocalNetworkAccess.interactiveRequest.value?.let {
            LocalNetworkAccess.completeInteractive(it, granted = false)
        }
    }

    @Test
    fun `online manifests declare ACCESS_LOCAL_NETWORK while main and offline manifests omit it`() {
        assertTrue(parseManifest("src/free/AndroidManifest.xml").declaresPermission(ACCESS_LOCAL_NETWORK))
        assertTrue(parseManifest("src/benchmark/AndroidManifest.xml").declaresPermission(ACCESS_LOCAL_NETWORK))
        assertFalse(parseManifest("src/main/AndroidManifest.xml").declaresPermission(ACCESS_LOCAL_NETWORK))
        assertFalse(parseManifest("src/offline/AndroidManifest.xml").declaresPermission(ACCESS_LOCAL_NETWORK))
    }

    @Test
    fun `LinkPrefix matches byte-aligned, non-byte-aligned, full-width, and rejects invalid or mismatched prefixes`() {
        val slash24 = LinkPrefix(InetAddress.getByName("192.168.50.10").address, 24)
        assertTrue(slash24.contains(InetAddress.getByName("192.168.50.254").address))
        assertFalse(slash24.contains(InetAddress.getByName("192.168.51.1").address))

        val slash20 = LinkPrefix(InetAddress.getByName("198.51.16.1").address, 20)
        assertTrue(slash20.contains(InetAddress.getByName("198.51.31.254").address))
        assertFalse(slash20.contains(InetAddress.getByName("198.51.32.1").address))

        val slash32 = LinkPrefix(InetAddress.getByName("203.0.113.5").address, 32)
        assertTrue(slash32.contains(InetAddress.getByName("203.0.113.5").address))
        assertFalse(slash32.contains(InetAddress.getByName("203.0.113.6").address))

        val ipv6Prefix = LinkPrefix(InetAddress.getByName("2001:db8:abcd:12::1").address, 64)
        assertTrue(ipv6Prefix.contains(InetAddress.getByName("2001:db8:abcd:12::99").address))
        assertFalse(ipv6Prefix.contains(InetAddress.getByName("2001:db8:abcd:13::1").address))
        assertFalse(ipv6Prefix.contains(InetAddress.getByName("192.168.50.10").address))

        assertFalse(LinkPrefix(InetAddress.getByName("192.168.50.10").address, 0).contains(InetAddress.getByName("192.168.50.10").address))
        assertFalse(LinkPrefix(InetAddress.getByName("192.168.50.10").address, 33).contains(InetAddress.getByName("192.168.50.10").address))

        val copy = LinkPrefix(InetAddress.getByName("192.168.50.10").address, 24)
        assertEquals(slash24, copy)
        assertEquals(slash24.hashCode(), copy.hashCode())
    }

    @Test
    fun `isRelayOnLocalNetwork detects literal LAN, mdns local, split-horizon LAN, and on-link IPv6`() {
        val resolveCalls = AtomicInteger(0)
        val neverResolve: (String) -> List<InetAddress> = {
            resolveCalls.incrementAndGet()
            throw UnknownHostException(it)
        }

        assertTrue(
            isRelayOnLocalNetwork(
                relay = NormalizedRelayUrl("ws://192.168.1.50:7777/"),
                isProxied = false,
                resolve = neverResolve,
                linkPrefixes = { emptyList() },
            ),
        )
        assertTrue(
            isRelayOnLocalNetwork(
                relay = NormalizedRelayUrl("ws://umbrel.local:4848/"),
                isProxied = false,
                resolve = neverResolve,
                linkPrefixes = { emptyList() },
            ),
        )
        assertEquals(0, resolveCalls.get())

        assertTrue(
            isRelayOnLocalNetwork(
                relay = NormalizedRelayUrl("wss://relay.example.com/"),
                isProxied = false,
                resolve = { listOf(InetAddress.getByName("192.168.1.50")) },
                linkPrefixes = { emptyList() },
            ),
        )

        val onLinkIpv6 = LinkPrefix(InetAddress.getByName("2001:db8:1:2::10").address, 64)
        assertTrue(
            isRelayOnLocalNetwork(
                relay = NormalizedRelayUrl("wss://relay6.example.com/"),
                isProxied = false,
                resolve = { listOf(InetAddress.getByName("2001:db8:1:2::55")) },
                linkPrefixes = { listOf(onLinkIpv6) },
            ),
        )
    }

    @Test
    fun `isRelayOnLocalNetwork excludes proxied and loopback relays without resolving`() {
        val resolveCalls = AtomicInteger(0)
        val countingResolve: (String) -> List<InetAddress> = {
            resolveCalls.incrementAndGet()
            listOf(InetAddress.getByName("192.168.1.50"))
        }

        listOf(
            NormalizedRelayUrl("wss://relay.example.com/") to true,
            NormalizedRelayUrl("ws://127.0.0.1:4869/") to false,
            NormalizedRelayUrl("ws://localhost:7777/") to false,
            NormalizedRelayUrl("ws://[::1]:7777/") to false,
        ).forEach { (relay, proxied) ->
            assertFalse(
                relay.url,
                isRelayOnLocalNetwork(
                    relay = relay,
                    isProxied = proxied,
                    resolve = countingResolve,
                    linkPrefixes = { emptyList() },
                ),
            )
        }
        assertEquals(0, resolveCalls.get())
    }

    @Test
    fun `isRelayOnLocalNetwork excludes public, loopback-resolved, and unresolvable relays`() {
        assertFalse(
            isRelayOnLocalNetwork(
                relay = NormalizedRelayUrl("wss://relay.damus.io/"),
                isProxied = false,
                resolve = { listOf(InetAddress.getByName("203.0.113.10")) },
                linkPrefixes = { emptyList() },
            ),
        )
        assertFalse(
            isRelayOnLocalNetwork(
                relay = NormalizedRelayUrl("wss://loopback-alias.example.com/"),
                isProxied = false,
                resolve = { listOf(InetAddress.getByName("127.0.0.1")) },
                linkPrefixes = { emptyList() },
            ),
        )
        assertFalse(
            isRelayOnLocalNetwork(
                relay = NormalizedRelayUrl("wss://missing.example.com/"),
                isProxied = false,
                resolve = { throw UnknownHostException("NXDOMAIN") },
                linkPrefixes = { emptyList() },
            ),
        )
    }

    @Test
    fun `LocalNetworkAccess completes interactive requests, cleans up on cancel, and bounds blockedHosts`() = runBlocking {
        val grantedResult = CompletableDeferred<Boolean>()
        val job = launch(Dispatchers.IO) {
            grantedResult.complete(LocalNetworkAccess.requestInteractive("192.168.1.50"))
        }

        val pending = withTimeout(3_000) {
            while (LocalNetworkAccess.interactiveRequest.value == null) delay(5)
            LocalNetworkAccess.interactiveRequest.value!!
        }
        assertEquals("192.168.1.50", pending.host)
        LocalNetworkAccess.completeInteractive(pending, granted = true)

        assertTrue(withTimeout(3_000) { grantedResult.await() })
        job.join()
        assertNull(LocalNetworkAccess.interactiveRequest.value)

        val cancelledJob = launch(Dispatchers.IO) {
            LocalNetworkAccess.requestInteractive("umbrel.local")
        }
        withTimeout(3_000) {
            while (LocalNetworkAccess.interactiveRequest.value?.host != "umbrel.local") delay(5)
        }
        cancelledJob.cancelAndJoin()
        assertNull(LocalNetworkAccess.interactiveRequest.value)

        repeat(40) { index ->
            LocalNetworkAccess.reportBlockedHost("host-$index.local")
        }
        assertEquals(32, LocalNetworkAccess.blockedHosts.value.size)
        LocalNetworkAccess.clearBlockedHosts()
        assertTrue(LocalNetworkAccess.blockedHosts.value.isEmpty())
    }

    @Test
    fun `LocalNetworkAccess tracks passivePromptDismissed across session and resets it on clearBlockedHosts`() {
        assertFalse(LocalNetworkAccess.passivePromptDismissed.value)
        LocalNetworkAccess.reportBlockedHost("192.168.1.50")
        LocalNetworkAccess.dismissPassivePrompt()
        assertTrue(LocalNetworkAccess.passivePromptDismissed.value)

        LocalNetworkAccess.clearBlockedHosts()
        assertFalse(LocalNetworkAccess.passivePromptDismissed.value)
        assertTrue(LocalNetworkAccess.blockedHosts.value.isEmpty())
    }

    @Test
    fun `LocalNetworkRelayWatcher ignores failures when shouldIgnore is true`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val reported = CopyOnWriteArrayList<String>()
        val resolveCalls = AtomicInteger(0)
        var ignore = true
        val watcher = LocalNetworkRelayWatcher(
            appContext = context,
            scope = scope,
            isProxied = { false },
            shouldIgnore = { ignore },
            hasPermission = { false },
            resolve = {
                resolveCalls.incrementAndGet()
                listOf(InetAddress.getByName("192.168.50.197"))
            },
            linkPrefixes = { emptyList() },
            reportBlocked = { reported += it },
        )

        fun fakeRelay(url: String): IRelayClient = mockk<IRelayClient>(relaxed = true).also {
            every { it.url } returns NormalizedRelayUrl(url)
        }

        try {
            watcher.onCannotConnect(fakeRelay("ws://192.168.50.197:7777/"), "Canceled")
            watcher.onCannotConnect(fakeRelay("wss://split.example.com/"), "Canceled")
            delay(100)
            assertTrue(reported.isEmpty())
            assertEquals(0, resolveCalls.get())

            ignore = false
            watcher.onCannotConnect(fakeRelay("ws://192.168.50.197:7777/"), "timeout")
            withTimeout(3_000) {
                while (reported.isEmpty()) delay(10)
            }
            assertEquals(listOf("192.168.50.197"), reported.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `LocalNetworkRelayWatcher reports blocked LAN hosts and ignores proxied, public, loopback, and granted cases`() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val reported = CopyOnWriteArrayList<String>()
        var granted = false
        val watcher = LocalNetworkRelayWatcher(
            appContext = context,
            scope = scope,
            isProxied = { it.url.contains("proxied") },
            hasPermission = { granted },
            resolve = { host ->
                when (host) {
                    "split.example.com" -> listOf(InetAddress.getByName("192.168.50.197"))
                    "public.example.com" -> listOf(InetAddress.getByName("203.0.113.10"))
                    else -> throw UnknownHostException(host)
                }
            },
            linkPrefixes = { emptyList() },
            reportBlocked = { reported += it },
        )

        fun fakeRelay(url: String): IRelayClient = mockk<IRelayClient>(relaxed = true).also {
            every { it.url } returns NormalizedRelayUrl(url)
        }

        try {
            watcher.onCannotConnect(fakeRelay("ws://192.168.50.197:7777/"), "timeout")
            watcher.onCannotConnect(fakeRelay("ws://umbrel.local:4848/"), "unknown host")
            watcher.onCannotConnect(fakeRelay("wss://split.example.com/"), "timeout")
            watcher.onCannotConnect(fakeRelay("wss://public.example.com/"), "timeout")
            watcher.onCannotConnect(fakeRelay("wss://proxied.example.com/"), "timeout")
            watcher.onCannotConnect(fakeRelay("ws://127.0.0.1:4869/"), "refused")

            withTimeout(3_000) {
                while (reported.size < 3) delay(10)
            }
            delay(100)
            assertEquals(setOf("192.168.50.197", "umbrel.local", "split.example.com"), reported.toSet())

            granted = true
            watcher.onCannotConnect(fakeRelay("ws://10.0.0.5:7777/"), "timeout")
            delay(100)
            assertFalse("10.0.0.5" in reported)
        } finally {
            scope.cancel()
        }
    }

    private fun resolveAppFile(relativePath: String): File = listOf(File(relativePath), File("app/$relativePath")).firstOrNull { it.isFile } ?: File(relativePath)

    private fun parseManifest(relativePath: String): Element {
        val file = resolveAppFile(relativePath)
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.declaresPermission(permission: String): Boolean {
        val nodes = getElementsByTagName("uses-permission")
        return (0 until nodes.length).any { index ->
            val element = nodes.item(index) as Element
            element.getAttributeNS("http://schemas.android.com/apk/res/android", "name") == permission &&
                element.getAttributeNS("http://schemas.android.com/tools", "node") != "remove"
        }
    }

    private companion object {
        const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}
