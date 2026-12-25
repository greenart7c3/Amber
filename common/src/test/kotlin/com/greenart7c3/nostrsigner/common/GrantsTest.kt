package com.greenart7c3.nostrsigner.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GrantsTest {
    private val basic = listOf(RequestedPermission("get_public_key", null), RequestedPermission("sign_event", 1))
    private val nothingStored: (String, Int?) -> Boolean = { _, _ -> false }

    private fun forever(type: String, kind: Int?) = Grant(type, kind, acceptable = true, rememberType = REMEMBER_ALWAYS, acceptUntil = REMEMBER_FOREVER, rejectUntil = 0)

    @Test
    fun `basic actions grant the basic permissions for good`() {
        assertEquals(listOf(forever("GET_PUBLIC_KEY", null), forever("SIGN_EVENT", 1)), signPolicyGrants(0, basic, emptyList(), nothingStored))
    }

    @Test
    fun `manual approval grants only the checked permissions, a generic encrypt under both NIPs`() {
        assertEquals(
            listOf(forever("NIP04_ENCRYPT", null), forever("NIP44_ENCRYPT", null)),
            signPolicyGrants(1, basic, listOf(RequestedPermission("encrypt", null)), nothingStored),
        )
    }

    @Test
    fun `full trust grants nothing and an unknown policy is not applied`() {
        assertEquals(emptyList<Grant>(), signPolicyGrants(SIGN_POLICY_FULLY_TRUST, basic, basic, nothingStored))
        assertNull(signPolicyGrants(9, basic, basic, nothingStored))
    }

    @Test
    fun `a permission already stored, or asked twice, is granted once`() {
        val stored: (String, Int?) -> Boolean = { type, kind -> type == "SIGN_EVENT" && kind == 1 }
        assertEquals(listOf(forever("GET_PUBLIC_KEY", null)), signPolicyGrants(0, basic + basic, emptyList(), stored))
    }

    @Test
    fun `relay auth sign_event grants store explicit wildcard relay`() {
        val relayAuth = listOf(RequestedPermission("sign_event", RELAY_AUTH_KIND), RequestedPermission("sign_event", 1))
        val expected = listOf(
            Grant("SIGN_EVENT", RELAY_AUTH_KIND, acceptable = true, rememberType = REMEMBER_ALWAYS, acceptUntil = REMEMBER_FOREVER, rejectUntil = 0, relay = "*"),
            forever("SIGN_EVENT", 1),
        )
        assertEquals(expected, signPolicyGrants(0, relayAuth, emptyList(), nothingStored))
        assertEquals(expected, signPolicyGrants(1, emptyList(), relayAuth, nothingStored))
    }

    @Test
    fun `a NIP-44 decrypt remembered for the whole NIP replaces the content-type grant`() {
        val remembered = rememberedGrant(SignerType.NIP44_DECRYPT, "DECRYPT_CLEAR_TEXT", wholeNip = true, kind = null, accepted = true, rememberType = REMEMBER_ALWAYS, relay = "", now = 100)

        assertEquals(Grant("NIP44_DECRYPT", null, true, REMEMBER_ALWAYS, REMEMBER_FOREVER, 0), remembered.grant)
        assertTrue(remembered.replaces("DECRYPT_CLEAR_TEXT", null, ""))
        assertTrue(remembered.replaces("NIP44_DECRYPT", null, ""))
        assertFalse(remembered.replaces("NIP04_DECRYPT", null, ""))
    }

    @Test
    fun `a NIP-44 decrypt remembered for its content type replaces the whole-NIP grant`() {
        val remembered = rememberedGrant(SignerType.NIP44_DECRYPT, "DECRYPT_TAG_ARRAY", wholeNip = false, kind = null, accepted = false, rememberType = 5, relay = "", now = 100)

        assertEquals(Grant("DECRYPT_TAG_ARRAY", null, false, 5, 0, 100 + 60 * 60), remembered.grant)
        assertTrue(remembered.replaces("NIP44_DECRYPT", null, ""))
        assertFalse(remembered.replaces("DECRYPT_CLEAR_TEXT", null, ""))
    }

    @Test
    fun `taking back a content-type approval restores the whole-NIP grant it replaced`() {
        val wholeNip = forever("NIP44_DECRYPT", null)
        val ping = forever("PING", null)
        val before = listOf(ping, wholeNip)
        val remembered = rememberedGrant(SignerType.NIP44_DECRYPT, "DECRYPT_CLEAR_TEXT", wholeNip = false, kind = null, accepted = true, rememberType = REMEMBER_ALWAYS, relay = "", now = 0)
        val after = before.filterNot { remembered.replaces(it.type, it.kind, it.relay) } + remembered.grant

        assertEquals(listOf(ping, wholeNip), revertedGrants(after, before, after))
    }

    @Test
    fun `taking back a first approval leaves the grants from before untouched`() {
        val ping = forever("PING", null)
        val added = forever("SIGN_EVENT", 30024)

        assertEquals(listOf(ping), revertedGrants(listOf(ping, added), listOf(ping), listOf(ping, added)))
    }

    @Test
    fun `a grant changed while the reply was retried survives taking the approval back`() {
        val ping = forever("PING", null)
        val added = forever("SIGN_EVENT", 30024)
        val editedMeanwhile = forever("SIGN_EVENT", 1)

        assertEquals(listOf(ping, editedMeanwhile), revertedGrants(listOf(ping, added, editedMeanwhile), listOf(ping), listOf(ping, added)))
    }

    @Test
    fun `a taken-back bunker connect waits again under its secret, a nostrconnect one is dropped`() {
        assertEquals("secret-1", revertedConnectKey(isNostrConnectUri = false, secret = "secret-1"))
        assertNull(revertedConnectKey(isNostrConnectUri = true, secret = "secret-1"))
        assertNull(revertedConnectKey(isNostrConnectUri = false, secret = " "))
    }

    @Test
    fun `other types are stored under their own name, narrowed by kind and relay`() {
        val sign = rememberedGrant(SignerType.SIGN_EVENT, "SIGN_EVENT", wholeNip = false, kind = 22242, accepted = true, rememberType = REMEMBER_ALWAYS, relay = "relay.example", now = 0)
        assertEquals(Grant("SIGN_EVENT", 22242, true, REMEMBER_ALWAYS, REMEMBER_FOREVER, 0, "relay.example"), sign.grant)
        assertTrue(sign.replaces("SIGN_EVENT", 22242, "relay.example"))
        assertFalse(sign.replaces("SIGN_EVENT", 22242, "other.example"))
        assertFalse(sign.replaces("SIGN_EVENT", 1, "relay.example"))
    }

    @Test
    fun `a NIP-44 v3 grant is keyed by its context kind whatever the scope argument says`() {
        assertEquals("NIP44_V3_ENCRYPT", rememberedGrant(SignerType.NIP44_V3_ENCRYPT, "NIP44_V3_ENCRYPT", wholeNip = false, kind = 7, accepted = true, rememberType = REMEMBER_ALWAYS, relay = "", now = 0).grant.type)
    }

    @Test
    fun `signPolicyForFullTrust toggles between full trust and manual policy`() {
        assertEquals(SIGN_POLICY_FULLY_TRUST, signPolicyForFullTrust(true))
        assertEquals(SIGN_POLICY_MANUAL, signPolicyForFullTrust(false))
        assertEquals(true, rememberedDecision(signPolicyForFullTrust(true), null))
        assertEquals(false, rememberedDecision(signPolicyForFullTrust(true), false))
        assertNull(rememberedDecision(signPolicyForFullTrust(false), null))
    }
}
