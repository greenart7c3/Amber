package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.desktop.core.LocalNameDns
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNameDnsTest {
    @Test
    fun localhostNamesAreLoopbackWithoutAnyLookup() {
        val addresses = LocalNameDns.lookup("relay.localhost")
        assertTrue(addresses.all { it.isLoopbackAddress })
        assertEquals(listOf("127.0.0.1", "0:0:0:0:0:0:0:1"), addresses.map { it.hostAddress })
    }

    @Test
    fun malformedLocalNamesThrowUnknownHostException() {
        assertThrows(UnknownHostException::class.java) { LocalNameDns.lookup(".local") }
        assertThrows(UnknownHostException::class.java) { LocalNameDns.lookup("a..local") }
        assertThrows(UnknownHostException::class.java) { LocalNameDns.lookup("${"a".repeat(64)}.local") }
    }
}
