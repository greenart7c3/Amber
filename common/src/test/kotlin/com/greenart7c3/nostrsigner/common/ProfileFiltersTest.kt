package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileFiltersTest {
    private val indexer1 = NormalizedRelayUrl("wss://indexer1.example.com/")
    private val indexer2 = NormalizedRelayUrl("wss://indexer2.example.com/")
    private val relayOfA = NormalizedRelayUrl("wss://a.example.com/")
    private val relayOfB = NormalizedRelayUrl("wss://b.example.com/")

    @Test
    fun `every indexer gets one filter with every author`() {
        val authors = (1..30).associate { "k$it" to emptySet<NormalizedRelayUrl>() }

        val filters = profileFetchFilters(authors, setOf(indexer1, indexer2), listOf(0, 10002))

        assertEquals(setOf(indexer1, indexer2), filters.keys)
        filters.values.forEach { relayFilters ->
            val filter = relayFilters.single()
            assertEquals(authors.keys.toList(), filter.authors)
            assertEquals(listOf(0, 10002), filter.kinds)
            assertNull(filter.limit)
        }
    }

    @Test
    fun `an account's own relay is asked only about that account`() {
        val filters = profileFetchFilters(mapOf("a" to setOf(relayOfA), "b" to setOf(relayOfB)), setOf(indexer1), listOf(0))

        assertEquals(listOf("a", "b"), filters.getValue(indexer1).single().authors)
        assertEquals(listOf("a"), filters.getValue(relayOfA).single().authors)
        assertEquals(listOf("b"), filters.getValue(relayOfB).single().authors)
        assertFalse("b" in filters.getValue(relayOfA).flatMap { it.authors.orEmpty() })
    }

    @Test
    fun `a relay two accounts share is asked about both in one filter`() {
        val filters = profileFetchFilters(mapOf("a" to setOf(relayOfA), "b" to setOf(relayOfA)), emptySet(), listOf(0))

        assertEquals(listOf("a", "b"), filters.getValue(relayOfA).single().authors)
    }

    @Test
    fun `many authors are split into several filters of one REQ`() {
        val authors = (1..250).associate { "k$it" to emptySet<NormalizedRelayUrl>() }

        val filters = profileFetchFilters(authors, setOf(indexer1), listOf(0)).getValue(indexer1)

        assertEquals(listOf(100, 100, 50), filters.map { it.authors?.size })
    }

    @Test
    fun `no authors means no subscription`() {
        assertEquals(emptyMap<NormalizedRelayUrl, Any>(), profileFetchFilters(emptyMap(), setOf(indexer1), listOf(0)))
    }
}
