package com.greenart7c3.nostrsigner.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationPolicyTest {
    @Test
    fun `allowsQuickApprove permits low-risk operations`() {
        assertTrue(allowsQuickApprove(SignerType.SIGN_EVENT, kind = 1))
        assertTrue(allowsQuickApprove(SignerType.SIGN_EVENT, kind = 7))
        assertTrue(allowsQuickApprove(SignerType.NIP04_ENCRYPT, kind = null))
        assertTrue(allowsQuickApprove(SignerType.NIP44_ENCRYPT, kind = null))
        assertTrue(allowsQuickApprove(SignerType.NIP44_V3_ENCRYPT, kind = 4))
        assertTrue(allowsQuickApprove(SignerType.GET_PUBLIC_KEY, kind = null))
        assertTrue(allowsQuickApprove(SignerType.PING, kind = null))
    }

    @Test
    fun `allowsQuickApprove excludes sensitive event kinds and unknown kind`() {
        listOf(0, 3, 5, 13, 1059, 10000, 10002, 10050, 13194, 22242, 23194, 23195, 24133, 24242, 27235, 30078).forEach { kind ->
            assertFalse("kind $kind", allowsQuickApprove(SignerType.SIGN_EVENT, kind = kind))
        }
        assertFalse(allowsQuickApprove(SignerType.SIGN_EVENT, kind = null))
    }

    @Test
    fun `allowsQuickApprove excludes decrypts, connect, psbt and control methods`() {
        listOf(
            SignerType.NIP04_DECRYPT,
            SignerType.NIP44_DECRYPT,
            SignerType.NIP44_V3_DECRYPT,
            SignerType.DECRYPT_ZAP_EVENT,
            SignerType.SIGN_PSBT,
            SignerType.CONNECT,
            SignerType.SWITCH_RELAYS,
            SignerType.LOGOUT,
            SignerType.INVALID,
        ).forEach { type ->
            assertFalse(type.name, allowsQuickApprove(type, kind = null))
        }
    }
}
