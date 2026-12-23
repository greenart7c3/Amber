package com.greenart7c3.nostrsigner.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionDecisionTest {
    @Test
    fun `activeDecision distinguishes active acceptance, active rejection, and expired grants`() {
        assertEquals(true, activeDecision(acceptable = true, acceptUntil = 200L, rejectUntil = 0L, now = 100L))
        assertEquals(false, activeDecision(acceptable = false, acceptUntil = 0L, rejectUntil = 200L, now = 100L))
        assertNull(activeDecision(acceptable = true, acceptUntil = 100L, rejectUntil = 0L, now = 100L))
        assertNull(activeDecision(acceptable = false, acceptUntil = 0L, rejectUntil = 100L, now = 100L))
        assertNull(activeDecision(acceptable = true, acceptUntil = 0L, rejectUntil = 500L, now = 100L))
        assertNull(activeDecision(acceptable = false, acceptUntil = 500L, rejectUntil = 0L, now = 100L))
    }

    @Test
    fun `rememberedDecision enforces explicit rejection even under full trust`() {
        assertEquals(false, rememberedDecision(signPolicy = SIGN_POLICY_FULLY_TRUST, decision = false))
        assertEquals(false, rememberedDecision(signPolicy = 0, decision = false))
        assertEquals(false, rememberedDecision(signPolicy = null, decision = false))
    }

    @Test
    fun `rememberedDecision approves under full trust when not explicitly rejected`() {
        assertEquals(true, rememberedDecision(signPolicy = SIGN_POLICY_FULLY_TRUST, decision = null))
        assertEquals(true, rememberedDecision(signPolicy = SIGN_POLICY_FULLY_TRUST, decision = true))
    }

    @Test
    fun `rememberedDecision returns stored decision when not full trust`() {
        assertEquals(true, rememberedDecision(signPolicy = 0, decision = true))
        assertEquals(true, rememberedDecision(signPolicy = 1, decision = true))
        assertNull(rememberedDecision(signPolicy = 1, decision = null))
        assertNull(rememberedDecision(signPolicy = null, decision = null))
    }

    @Test
    fun `replacesGrant covers exact relay, wildcard, empty relay, and other scope types`() {
        assertTrue(replacesGrant("SIGN_EVENT", 1, "*", null, "SIGN_EVENT", 1, "wss://a/"))
        assertTrue(replacesGrant("SIGN_EVENT", 1, "", null, "SIGN_EVENT", 1, ""))
        assertFalse(replacesGrant("SIGN_EVENT", 1, "", null, "SIGN_EVENT", 1, "wss://a/"))
        assertTrue(replacesGrant("SIGN_EVENT", 1, "wss://a/", null, "SIGN_EVENT", 1, "wss://a/"))
        assertFalse(replacesGrant("SIGN_EVENT", 1, "wss://a/", null, "SIGN_EVENT", 1, "wss://b/"))
        assertFalse(replacesGrant("SIGN_EVENT", null, "", null, "SIGN_EVENT", 1, ""))
        assertTrue(replacesGrant("NIP44_ENCRYPT", null, "", "ENCRYPT_CLEAR_TEXT", "NIP44_ENCRYPT", null, ""))
        assertTrue(replacesGrant("NIP44_ENCRYPT", null, "", "ENCRYPT_CLEAR_TEXT", "ENCRYPT_CLEAR_TEXT", null, ""))
        assertFalse(replacesGrant("NIP44_ENCRYPT", null, "", null, "GET_PUBLIC_KEY", null, ""))
    }
}
