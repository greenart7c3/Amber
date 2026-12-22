package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.models.defaultIndexerRelays
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportSenderTest {
    @Test
    fun `allows public relays and rejects local private and disallowed onion relays`() {
        assertTrue(isAllowedDeveloperRelay(NormalizedRelayUrl("wss://inbox.example.com/"), allowOnion = false))
        assertFalse(isAllowedDeveloperRelay(NormalizedRelayUrl("ws://127.0.0.1:7777/"), allowOnion = true))
        assertFalse(isAllowedDeveloperRelay(NormalizedRelayUrl("ws://192.168.1.5:7777/"), allowOnion = true))
        assertFalse(isAllowedDeveloperRelay(NormalizedRelayUrl("ws://example.onion/"), allowOnion = false))
        assertTrue(isAllowedDeveloperRelay(NormalizedRelayUrl("ws://example.onion/"), allowOnion = true))
    }

    @Test
    fun `discoveryRelaysFor drops onion relays when Tor is off while keeping local indexers`() {
        val local = NormalizedRelayUrl("ws://127.0.0.1:4869/")
        val onion = NormalizedRelayUrl("ws://indexer.onion/")
        val clearnet = NormalizedRelayUrl("wss://purplepag.es/")

        assertEquals(
            setOf(local, clearnet),
            discoveryRelaysFor(listOf(local, onion, clearnet), allowOnion = false),
        )
        assertEquals(
            setOf(local, onion, clearnet),
            discoveryRelaysFor(listOf(local, onion, clearnet), allowOnion = true),
        )
        assertEquals(
            defaultIndexerRelays.toSet(),
            discoveryRelaysFor(listOf(onion), allowOnion = false),
        )
    }
}
