package com.greenart7c3.nostrsigner.common.backup

import com.greenart7c3.nostrsigner.common.SignerType
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupAppCompatibilityTest {
    private val ownerHex = "1".repeat(64)
    private val validLocalKey = KeyPair().privKey!!.toHexKey()

    private fun sampleApp(
        key: String,
        name: String = "App",
        relays: List<String> = listOf("wss://relay.example.com/"),
        localKey: String = validLocalKey,
        signPolicy: Int = 1,
        deleteAfter: Long = 0L,
        permissions: List<BackupPermission> = emptyList(),
    ) = BackupApplication(
        key = key,
        name = name,
        relays = relays,
        url = "https://example.com\npath",
        icon = "",
        description = "",
        pubKey = "stale-owner",
        isConnected = true,
        secret = "sec",
        useSecret = true,
        signPolicy = signPolicy,
        deleteAfter = deleteAfter,
        lastUsed = 1_000L,
        localKey = localKey,
        permissions = permissions,
    )

    @Test
    fun partitionsCompatibleNip46AndroidNip55LegacyNip46AndExpiredApps() {
        val now = 2_000L
        val compatible = sampleApp(
            key = "a".repeat(64),
            name = "My\u0000App\nName",
            relays = listOf("wss://relay.example.com", "wss://relay.example.com/", "ws://rñ:"),
            signPolicy = 99,
            permissions = listOf(
                BackupPermission("SIGN_EVENT", 1, true, 4, 10_000L, 0L),
                BackupPermission("  ", null, true, 4, 10_000L, 0L),
            ),
        )
        val androidNip55 = sampleApp(key = "com.example.androidapp", relays = emptyList(), localKey = "")
        val legacyNip46 = sampleApp(key = "b".repeat(64), relays = listOf("wss://relay.example.com/"), localKey = "")
        val badLocalKey = sampleApp(key = "c".repeat(64), relays = listOf("wss://relay.example.com/"), localKey = "not-hex")
        val expired = sampleApp(key = "d".repeat(64), deleteAfter = 1_500L)
        val blankKey = sampleApp(key = "   ")

        val partition = partitionDesktopCompatibleApps(
            apps = listOf(compatible, androidNip55, legacyNip46, badLocalKey, expired, blankKey),
            ownerHexKey = ownerHex,
            now = now,
        )

        assertEquals(1, partition.compatible.size)
        val kept = partition.compatible.single()
        assertEquals(ownerHex, kept.pubKey)
        assertEquals("MyApp Name", kept.name)
        assertEquals("https://example.com path", kept.url)
        assertEquals(listOf("wss://relay.example.com/"), kept.relays)
        assertEquals(SIGN_POLICY_MANUAL, kept.signPolicy)
        assertEquals(1, kept.permissions.size)

        assertEquals(listOf("com.example.androidapp"), partition.skippedAndroidNip55.map { it.key })
        assertEquals(listOf("b".repeat(64), "c".repeat(64)), partition.skippedLegacyNip46.map { it.key })
        assertEquals(1, partition.skippedExpired)
        assertEquals(1, partition.skippedInvalid)
        assertEquals(5, partition.skippedTotal)
    }

    @Test
    fun normalizeSignPolicyFailsClosedToManualForOutOfRangeValues() {
        assertEquals(0, normalizeSignPolicy(0))
        assertEquals(1, normalizeSignPolicy(1))
        assertEquals(2, normalizeSignPolicy(2))
        assertEquals(SIGN_POLICY_MANUAL, normalizeSignPolicy(-1))
        assertEquals(SIGN_POLICY_MANUAL, normalizeSignPolicy(3))
        assertEquals(SIGN_POLICY_MANUAL, normalizeSignPolicy(99))
    }

    @Test
    fun detectsSensitivePermissionsAndFullTrust() {
        val now = 5_000L
        val fullTrust = sampleApp(key = "a".repeat(64), signPolicy = SIGN_POLICY_FULL_TRUST)
        assertTrue(hasSensitivePermissions(fullTrust, now))

        val normalSignEvent = sampleApp(
            key = "b".repeat(64),
            permissions = listOf(BackupPermission(SignerType.SIGN_EVENT.name, 1, true, 4, 10_000L, 0L)),
        )
        assertFalse(hasSensitivePermissions(normalSignEvent, now))

        val activePsbt = sampleApp(
            key = "c".repeat(64),
            permissions = listOf(BackupPermission(SignerType.SIGN_PSBT.name, null, true, 4, 10_000L, 0L)),
        )
        assertTrue(hasSensitivePermissions(activePsbt, now))

        val expiredDecrypt = sampleApp(
            key = "d".repeat(64),
            permissions = listOf(BackupPermission(SignerType.NIP44_DECRYPT.name, null, true, 1, 1_000L, 0L)),
        )
        assertFalse(hasSensitivePermissions(expiredDecrypt, now))

        val rejectedDecrypt = sampleApp(
            key = "e".repeat(64),
            permissions = listOf(BackupPermission(SignerType.NIP44_DECRYPT.name, null, false, 4, 0L, 10_000L)),
        )
        assertFalse(hasSensitivePermissions(rejectedDecrypt, now))
    }

    @Test
    fun sanitizeBackupAppForRestoreNormalizesRelaysByDefault() {
        val owner = "f".repeat(64)
        val app = sampleApp(
            key = "a".repeat(64),
            relays = listOf("wss://relay.example.com", "wss://relay.example.com/", "wss://rñ:"),
        )
        val sanitized = sanitizeBackupAppForRestore(app, owner)
        assertEquals(owner, sanitized.pubKey)
        assertEquals(listOf("wss://relay.example.com/"), sanitized.relays)
    }
}
