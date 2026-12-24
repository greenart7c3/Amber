package com.greenart7c3.nostrsigner.service

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Browser
import androidx.core.net.toUri
import com.greenart7c3.nostrsigner.common.nip55.isNip55WebRequest
import com.greenart7c3.nostrsigner.common.nip55.parseNip55PubKey

internal fun Intent.hasValidExtras(probeKey: String = "id"): Boolean = try {
    extras?.getString(probeKey)
    true
} catch (_: RuntimeException) {
    false
} catch (_: OutOfMemoryError) {
    false
}

internal fun Intent.safeBundleString(key: String): String? = try {
    extras?.getString(key)
} catch (_: RuntimeException) {
    null
}

internal fun Intent.safeStringExtra(key: String): String? = try {
    getStringExtra(key)
} catch (_: RuntimeException) {
    null
}

internal fun Intent.safeBooleanExtra(key: String, default: Boolean): Boolean = try {
    getBooleanExtra(key, default)
} catch (_: RuntimeException) {
    default
}

fun parsePubKey(key: String): String? = parseNip55PubKey(key)

fun isBrowserReferrer(context: Context, referrer: Uri?): Boolean = when (referrer?.scheme) {
    "http", "https" -> true
    "android-app" -> isBrowserPackage(context, referrer.host)
    else -> false
}

private fun isBrowserPackage(context: Context, packageName: String?): Boolean {
    if (packageName.isNullOrBlank()) return false
    val browserIntent = Intent(Intent.ACTION_VIEW, "https://example.com".toUri())
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .setPackage(packageName)
    return try {
        context.packageManager.queryIntentActivities(browserIntent, PackageManager.MATCH_ALL).isNotEmpty()
    } catch (_: Exception) {
        false
    }
}

internal fun isWebIntent(
    context: Context,
    intent: Intent,
    referrer: Uri?,
): Boolean = isWebRequest(
    hasApplicationIdExtra = intent.safeBundleString(Browser.EXTRA_APPLICATION_ID) != null,
    hasBrowsableCategory = intent.hasCategory(Intent.CATEGORY_BROWSABLE),
    referrerIsBrowser = isBrowserReferrer(context, referrer),
    typeExtra = intent.safeBundleString("type"),
    dataString = intent.dataString,
)

internal fun isWebRequest(
    hasApplicationIdExtra: Boolean,
    hasBrowsableCategory: Boolean,
    referrerIsBrowser: Boolean,
    typeExtra: String?,
    dataString: String?,
): Boolean = isNip55WebRequest(
    hasApplicationIdExtra = hasApplicationIdExtra,
    hasBrowsableCategory = hasBrowsableCategory,
    referrerIsBrowser = referrerIsBrowser,
    typeExtra = typeExtra,
    dataString = dataString,
)
