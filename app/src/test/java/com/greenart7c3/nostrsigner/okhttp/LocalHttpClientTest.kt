package com.greenart7c3.nostrsigner.okhttp

import com.greenart7c3.nostrsigner.AmberLog
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.net.UnknownHostException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LocalHttpClientTest {
    @Before
    fun setUp() {
        mockkObject(AmberLog)
        every { AmberLog.d(any(), any<String>()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkObject(AmberLog)
    }

    @Test
    fun localClientNeverFollowsRedirectsAndUsesLocalNameDns() {
        val local = HttpClientManager.getLocalHttpClient()
        assertFalse(local.followRedirects)
        assertFalse(local.followSslRedirects)
        assertSame(LocalNameDns, local.dns)
    }

    @Test
    fun localClientIsRebuiltWithoutRedirectsAfterSettingsChange() {
        HttpClientManager.getLocalHttpClient()
        HttpClientManager.setDefaultUserAgent("Amber-test-${System.nanoTime()}")
        val rebuilt = HttpClientManager.getLocalHttpClient()
        assertFalse(rebuilt.followRedirects)
        assertSame(LocalNameDns, rebuilt.dns)
    }

    @Test
    fun publicClientsKeepFollowingRedirects() {
        val direct = HttpClientManager.getHttpClient(useProxy = false)
        assertTrue(direct.followRedirects)
        assertSame(LocalNameDns, direct.dns)
        assertTrue(HttpClientManager.getHttpClient(useProxy = true).followRedirects)
    }

    @Test
    fun localNameDnsResolvesLocalhostSubdomainsToLoopbackWithoutNetwork() {
        val addresses = LocalNameDns.lookup("relay.localhost")
        assertTrue(addresses.all { it.isLoopbackAddress })
        assertEquals(listOf("127.0.0.1", "0:0:0:0:0:0:0:1"), addresses.map { it.hostAddress })
    }

    @Test
    fun localNameDnsThrowsUnknownHostExceptionForMalformedLocalNames() {
        assertThrows(UnknownHostException::class.java) { LocalNameDns.lookup(".local") }
        assertThrows(UnknownHostException::class.java) { LocalNameDns.lookup("a..local") }
        assertThrows(UnknownHostException::class.java) { LocalNameDns.lookup("${"a".repeat(64)}.local") }
    }
}
