package com.greenart7c3.nostrsigner.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbiguousRelayTagsTest {
    @Test
    fun `a single relay tag is unambiguous`() {
        assertFalse(
            hasAmbiguousRelayTags(
                22242,
                arrayOf(arrayOf("relay", "wss://granted.example"), arrayOf("challenge", "c")),
            ),
        )
    }

    @Test
    fun `a second relay tag is ambiguous`() {
        assertTrue(
            hasAmbiguousRelayTags(
                22242,
                arrayOf(
                    arrayOf("relay", "wss://granted.example"),
                    arrayOf("relay", "wss://other.example"),
                    arrayOf("challenge", "c"),
                ),
            ),
        )
    }

    @Test
    fun `tag order does not matter for the second relay tag`() {
        assertTrue(
            hasAmbiguousRelayTags(
                22242,
                arrayOf(
                    arrayOf("relay", "wss://other.example"),
                    arrayOf("relay", "wss://granted.example"),
                ),
            ),
        )
    }

    @Test
    fun `other kinds are never ambiguous`() {
        assertFalse(
            hasAmbiguousRelayTags(
                1,
                arrayOf(arrayOf("relay", "a"), arrayOf("relay", "b")),
            ),
        )
    }

    @Test
    fun `malformed relay tags are ignored`() {
        assertFalse(
            hasAmbiguousRelayTags(
                22242,
                arrayOf(arrayOf("relay"), arrayOf("relay", "wss://one.example"), arrayOf("relay")),
            ),
        )
    }
}
