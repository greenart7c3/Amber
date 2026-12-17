package com.greenart7c3.nostrsigner.database

import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.Nip01Crypto
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApplicationEntityTest {

    @Test
    fun `localPubKey returns empty string for empty localKey`() {
        val app = ApplicationEntity.empty().copy(localKey = "")
        assertEquals("", app.localPubKey)
    }

    @Test
    fun `localPubKey returns empty string for a localKey that is neither hex nor 32 bytes`() {
        val app = ApplicationEntity.empty().copy(localKey = "invalid-key")
        assertEquals("", app.localPubKey)
    }

    @Test
    fun `localPubKey returns empty string for wrong sized hex localKey`() {
        val thirtyOneBytesOfHex = "00".repeat(31)
        val app = ApplicationEntity.empty().copy(localKey = thirtyOneBytesOfHex)
        assertEquals("", app.localPubKey)
    }

    @Test
    fun `localPubKey returns valid pubkey for valid 32 byte hex localKey`() {
        val privKey = Nip01Crypto.privKeyCreate()
        val privKeyHex = privKey.toHexKey()
        val app = ApplicationEntity.empty().copy(localKey = privKeyHex)

        val expectedPubKey = KeyPair(privKey = privKey).pubKey.toHexKey()
        assertEquals(expectedPubKey, app.localPubKey)
    }

    @Test
    fun `shouldShowRelays is true for connected and disconnected nip46 apps and false for nip55 apps`() {
        val relay = NormalizedRelayUrl("wss://relay.example.com")
        val connectedWithRelays = ApplicationEntity.empty().copy(relays = listOf(relay), isConnected = true)
        val disconnectedWithSecret = ApplicationEntity.empty().copy(secret = "sec", isConnected = false)
        val connectedWithSecret = ApplicationEntity.empty().copy(secret = "sec", isConnected = true)
        val nip55App = ApplicationEntity.empty().copy(secret = "", relays = emptyList(), isConnected = true)

        assertTrue(connectedWithRelays.shouldShowRelays())
        assertTrue(disconnectedWithSecret.shouldShowRelays())
        assertTrue(connectedWithSecret.shouldShowRelays())
        assertFalse(nip55App.shouldShowRelays())
    }
}
