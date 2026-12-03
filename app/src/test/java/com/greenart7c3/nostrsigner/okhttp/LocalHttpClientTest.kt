package com.greenart7c3.nostrsigner.okhttp

import com.greenart7c3.nostrsigner.AmberLog
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertFalse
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
    fun localClientNeverFollowsRedirects() {
        val local = HttpClientManager.getLocalHttpClient()
        assertFalse(local.followRedirects)
        assertFalse(local.followSslRedirects)
    }

    @Test
    fun localClientIsRebuiltWithoutRedirectsAfterSettingsChange() {
        HttpClientManager.getLocalHttpClient()
        HttpClientManager.setDefaultUserAgent("Amber-test-${System.nanoTime()}")
        assertFalse(HttpClientManager.getLocalHttpClient().followRedirects)
    }

    @Test
    fun publicClientsKeepFollowingRedirects() {
        assertTrue(HttpClientManager.getHttpClient(useProxy = false).followRedirects)
        assertTrue(HttpClientManager.getHttpClient(useProxy = true).followRedirects)
    }
}
