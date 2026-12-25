package com.greenart7c3.nostrsigner.service

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

data class InstalledSigners(
    val currentSigners: Set<String>,
    val historySigners: Set<String> = emptySet(),
    val hasMultipleSigners: Boolean = false,
) {
    val canonicalPin: String get() = currentSigners.sorted().joinToString(",")
}

sealed interface CertVerificationResult {
    data object NotPinned : CertVerificationResult
    data object Match : CertVerificationResult
    data class Rotated(val newPin: String) : CertVerificationResult
    data class Unpinned(val newPin: String) : CertVerificationResult
    data object Mismatch : CertVerificationResult
    data object Unverifiable : CertVerificationResult
}

interface CallerCertResolver {
    fun resolveInstalledSigners(context: Context, packageName: String): InstalledSigners?
}

object CallerCertVerifier : CallerCertResolver {
    override fun resolveInstalledSigners(context: Context, packageName: String): InstalledSigners? {
        val info = packageInfo(context.packageManager, packageName) ?: return null
        return extractInstalledSigners(info)
    }

    fun verifyPin(storedPin: String?, installed: InstalledSigners?): CertVerificationResult = when {
        storedPin == null -> CertVerificationResult.NotPinned
        installed == null || installed.currentSigners.isEmpty() -> CertVerificationResult.Unverifiable
        storedPin.isEmpty() -> CertVerificationResult.Unpinned(installed.canonicalPin)
        storedPin == installed.canonicalPin -> CertVerificationResult.Match
        isSingleSignerRotation(storedPin, installed) -> CertVerificationResult.Rotated(installed.canonicalPin)
        else -> CertVerificationResult.Mismatch
    }

    private fun isSingleSignerRotation(storedPin: String, installed: InstalledSigners): Boolean {
        if (installed.hasMultipleSigners || installed.currentSigners.size != 1) return false
        return !storedPin.contains(',') && storedPin in installed.historySigners
    }

    private fun packageInfo(pm: PackageManager, packageName: String): PackageInfo? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        }
    } catch (_: Exception) {
        null
    }

    private fun extractInstalledSigners(info: PackageInfo): InstalledSigners? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return null
            val multiple = signingInfo.hasMultipleSigners()
            val history = if (multiple) {
                emptySet()
            } else {
                signingInfo.signingCertificateHistory.orEmpty().mapTo(mutableSetOf()) { sha256Hex(it.toByteArray()) }
            }
            val current = signingInfo.apkContentsSigners.orEmpty().mapTo(mutableSetOf()) { sha256Hex(it.toByteArray()) }
            val resolvedCurrent = current.ifEmpty {
                signingInfo.signingCertificateHistory?.lastOrNull()?.let { setOf(sha256Hex(it.toByteArray())) }.orEmpty()
            }
            if (resolvedCurrent.isEmpty()) return null
            return InstalledSigners(
                currentSigners = resolvedCurrent,
                historySigners = history,
                hasMultipleSigners = multiple,
            )
        }
        @Suppress("DEPRECATION")
        val legacyCurrent = info.signatures.orEmpty().mapTo(mutableSetOf()) { sha256Hex(it.toByteArray()) }
        if (legacyCurrent.isEmpty()) return null
        return InstalledSigners(
            currentSigners = legacyCurrent,
            historySigners = emptySet(),
            hasMultipleSigners = legacyCurrent.size > 1,
        )
    }

    internal fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
