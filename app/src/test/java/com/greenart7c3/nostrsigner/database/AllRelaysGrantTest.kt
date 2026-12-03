package com.greenart7c3.nostrsigner.database

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AllRelaysGrantTest {
    @Test
    fun wildcardAndBlankRelaysCoverEveryRelay() {
        assertTrue(isAllRelaysGrant("*"))
        assertTrue(isAllRelaysGrant(""))
        assertTrue(isAllRelaysGrant(null))
    }

    @Test
    fun aSpecificRelayDoesNot() {
        assertFalse(isAllRelaysGrant("relay.example.com"))
        assertFalse(isAllRelaysGrant(" "))
    }
}
