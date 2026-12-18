package com.greenart7c3.nostrsigner.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSignNotificationPolicyTest {
    @Test
    fun disabledByDefaultNotifiesNothing() {
        val config = AutoSignNotificationConfig()
        assertFalse(config.enabled)
        assertEquals(AutoSignFilterMode.ALL_EXCEPT_MUTED, config.mode)
        assertEquals(emptySet<Int>(), config.kinds)
        assertEquals(DEFAULT_AUTO_SIGN_NON_EVENT_TYPES, config.nonEventTypes)
        assertFalse(shouldNotifyAutoSign(config, SignerType.SIGN_EVENT, 1))
        assertFalse(shouldNotifyAutoSign(config, SignerType.SIGN_PSBT, null))
    }

    @Test
    fun perAppMuteSuppressesAllNotifications() {
        val config = AutoSignNotificationConfig(
            enabled = true,
            mode = AutoSignFilterMode.ALL_EXCEPT_MUTED,
            nonEventTypes = CONFIGURABLE_AUTO_SIGN_NON_EVENT_TYPES.toSet(),
        )
        assertFalse(shouldNotifyAutoSign(config, SignerType.SIGN_EVENT, 1, appNotificationsEnabled = false))
        assertFalse(shouldNotifyAutoSign(config, SignerType.SIGN_PSBT, null, appNotificationsEnabled = false))
        assertFalse(shouldNotifyAutoSign(config, SignerType.NIP44_ENCRYPT, null, appNotificationsEnabled = false))
    }

    @Test
    fun allExceptMutedNotifiesUnmutedAndSkipsMutedKinds() {
        val config = AutoSignNotificationConfig(
            enabled = true,
            mode = AutoSignFilterMode.ALL_EXCEPT_MUTED,
            kinds = setOf(7, 22242),
        )
        assertTrue(shouldNotifyAutoSign(config, SignerType.SIGN_EVENT, 1))
        assertTrue(shouldNotifyAutoSign(config, SignerType.SIGN_EVENT, null))
        assertFalse(shouldNotifyAutoSign(config, SignerType.SIGN_EVENT, 7))
        assertFalse(shouldNotifyAutoSign(config, SignerType.SIGN_EVENT, 22242))
    }

    @Test
    fun onlySelectedNotifiesOnlyMatchingKinds() {
        val emptyConfig = AutoSignNotificationConfig(
            enabled = true,
            mode = AutoSignFilterMode.ONLY_SELECTED,
            kinds = emptySet(),
        )
        assertFalse(shouldNotifyAutoSign(emptyConfig, SignerType.SIGN_EVENT, 1))
        assertFalse(shouldNotifyAutoSign(emptyConfig, SignerType.SIGN_EVENT, null))

        val selectedConfig = emptyConfig.copy(kinds = setOf(0, 3))
        assertTrue(shouldNotifyAutoSign(selectedConfig, SignerType.SIGN_EVENT, 0))
        assertTrue(shouldNotifyAutoSign(selectedConfig, SignerType.SIGN_EVENT, 3))
        assertFalse(shouldNotifyAutoSign(selectedConfig, SignerType.SIGN_EVENT, 1))
        assertFalse(shouldNotifyAutoSign(selectedConfig, SignerType.SIGN_EVENT, null))
    }

    @Test
    fun nonEventTypesFollowConfiguredSetRegardlessOfKindMode() {
        val defaultEnabled = AutoSignNotificationConfig(
            enabled = true,
            mode = AutoSignFilterMode.ONLY_SELECTED,
        )
        assertTrue(shouldNotifyAutoSign(defaultEnabled, SignerType.SIGN_PSBT, null))
        assertFalse(shouldNotifyAutoSign(defaultEnabled, SignerType.NIP04_ENCRYPT, null))
        assertFalse(shouldNotifyAutoSign(defaultEnabled, SignerType.NIP44_DECRYPT, null))
        assertFalse(shouldNotifyAutoSign(defaultEnabled, SignerType.NIP44_V3_ENCRYPT, 44))
        assertFalse(shouldNotifyAutoSign(defaultEnabled, SignerType.DECRYPT_ZAP_EVENT, null))

        val allNonEvent = defaultEnabled.copy(nonEventTypes = CONFIGURABLE_AUTO_SIGN_NON_EVENT_TYPES.toSet())
        for (type in CONFIGURABLE_AUTO_SIGN_NON_EVENT_TYPES) {
            assertTrue(shouldNotifyAutoSign(allNonEvent, type, 1))
            assertTrue(shouldNotifyAutoSign(allNonEvent, type, null))
        }
    }

    @Test
    fun getPublicKeyPingAndLifecycleTypesAreAlwaysIgnored() {
        val config = AutoSignNotificationConfig(
            enabled = true,
            mode = AutoSignFilterMode.ALL_EXCEPT_MUTED,
            nonEventTypes = SignerType.entries.toSet(),
        )
        val alwaysIgnored = listOf(
            SignerType.GET_PUBLIC_KEY,
            SignerType.PING,
            SignerType.CONNECT,
            SignerType.SWITCH_RELAYS,
            SignerType.LOGOUT,
            SignerType.INVALID,
        )
        for (type in alwaysIgnored) {
            assertFalse(shouldNotifyAutoSign(config, type, null))
            assertFalse(shouldNotifyAutoSign(config, type, 1))
        }
    }

    @Test
    fun jsonRoundTripAndFallbackDecode() {
        val original = AutoSignNotificationConfig(
            enabled = true,
            mode = AutoSignFilterMode.ONLY_SELECTED,
            kinds = setOf(0, 1, 3),
            nonEventTypes = setOf(SignerType.SIGN_PSBT, SignerType.NIP44_ENCRYPT, SignerType.NIP44_V3_DECRYPT),
        )
        val encoded = AmberJson.encode(original)
        assertEquals(original, decodeAutoSignNotificationConfigOrDefault(encoded))
        assertEquals(AutoSignNotificationConfig(), decodeAutoSignNotificationConfigOrDefault(null))
        assertEquals(AutoSignNotificationConfig(), decodeAutoSignNotificationConfigOrDefault(""))
        assertEquals(AutoSignNotificationConfig(), decodeAutoSignNotificationConfigOrDefault("{bad json"))
        assertEquals(AutoSignNotificationConfig(), decodeAutoSignNotificationConfigOrDefault("{}"))
    }
}
