package com.greenart7c3.nostrsigner.common.backup

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.activeDecision
import com.greenart7c3.nostrsigner.common.localPubKeyFromPrivKey
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.common.sanitizeAppUrl

private val SENSITIVE_AUTO_APPROVE_TYPES = setOf(
    SignerType.SIGN_PSBT.name,
    SignerType.NIP04_DECRYPT.name,
    SignerType.NIP44_DECRYPT.name,
    SignerType.NIP44_V3_DECRYPT.name,
    SignerType.DECRYPT_ZAP_EVENT.name,
)

data class DesktopAppPartition(
    val compatible: List<BackupApplication>,
    val skippedAndroidNip55: List<BackupApplication>,
    val skippedLegacyNip46: List<BackupApplication>,
    val skippedExpired: Int,
    val skippedInvalid: Int = 0,
) {
    val skippedTotal: Int get() = skippedAndroidNip55.size + skippedLegacyNip46.size + skippedExpired + skippedInvalid
}

fun isBackupApplicationExpired(app: BackupApplication, now: Long): Boolean = app.deleteAfter in 1..<now

fun sanitizeBackupAppForRestore(
    app: BackupApplication,
    ownerHexKey: String,
    normalizedRelays: List<String> = app.relays.mapNotNull { normalizeAsciiRelayUrlOrNull(it)?.url }.distinct(),
): BackupApplication = app.copy(
    name = sanitizeAppName(app.name),
    relays = normalizedRelays,
    url = sanitizeAppUrl(app.url),
    pubKey = ownerHexKey,
    signPolicy = normalizeSignPolicy(app.signPolicy),
    permissions = app.permissions.filter { it.type.isNotBlank() },
)

fun partitionDesktopCompatibleApps(
    apps: List<BackupApplication>,
    ownerHexKey: String,
    now: Long,
): DesktopAppPartition {
    val compatible = mutableListOf<BackupApplication>()
    val skippedAndroidNip55 = mutableListOf<BackupApplication>()
    val skippedLegacyNip46 = mutableListOf<BackupApplication>()
    var skippedExpired = 0
    var skippedInvalid = 0

    apps.forEach { app ->
        if (app.key.isBlank()) {
            skippedInvalid++
            return@forEach
        }
        if (isBackupApplicationExpired(app, now)) {
            skippedExpired++
            return@forEach
        }
        val validRelays = app.relays.mapNotNull { normalizeAsciiRelayUrlOrNull(it)?.url }.distinct()
        when {
            validRelays.isEmpty() -> skippedAndroidNip55.add(app)
            app.localKey.isBlank() || localPubKeyFromPrivKey(app.localKey).isEmpty() -> skippedLegacyNip46.add(app)
            else -> compatible.add(sanitizeBackupAppForRestore(app, ownerHexKey, validRelays))
        }
    }

    return DesktopAppPartition(
        compatible = compatible,
        skippedAndroidNip55 = skippedAndroidNip55,
        skippedLegacyNip46 = skippedLegacyNip46,
        skippedExpired = skippedExpired,
        skippedInvalid = skippedInvalid,
    )
}

fun hasSensitivePermissions(app: BackupApplication, now: Long): Boolean {
    if (app.signPolicy == SIGN_POLICY_FULL_TRUST) return true
    return app.permissions.any { permission ->
        permission.type in SENSITIVE_AUTO_APPROVE_TYPES &&
            activeDecision(permission.acceptable, permission.acceptUntil, permission.rejectUntil, now) == true
    }
}
