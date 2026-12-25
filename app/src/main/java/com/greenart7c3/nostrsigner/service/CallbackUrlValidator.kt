package com.greenart7c3.nostrsigner.service

import android.net.Uri
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

sealed interface CallbackDestination {
    data object Clipboard : CallbackDestination

    data class WebUrl(
        val rawUrl: String,
        val origin: String,
        val host: String,
        val displayUrl: String,
        val isCleartext: Boolean,
    ) : CallbackDestination

    data class Invalid(val reason: String) : CallbackDestination
}

fun parseCallbackDestination(rawUrl: String?): CallbackDestination {
    if (rawUrl.isNullOrBlank()) return CallbackDestination.Clipboard
    val trimmed = rawUrl.trim()
    if (trimmed.any { it.isISOControl() || it.isWhitespace() }) {
        return CallbackDestination.Invalid("Callback URL contains invalid characters")
    }
    val beforeQueryOrFragment = trimmed.substringBefore('?').substringBefore('#')
    if ('\\' in beforeQueryOrFragment) {
        return CallbackDestination.Invalid("Callback URL must not contain backslashes in the authority or path")
    }
    val url = trimmed.toHttpUrlOrNull()
        ?: return CallbackDestination.Invalid("Callback URL must use http:// or https://")
    if (hasEmbeddedUserinfo(beforeQueryOrFragment, url)) {
        return CallbackDestination.Invalid("Callback URL must not include embedded credentials")
    }
    if (url.host.isBlank()) {
        return CallbackDestination.Invalid("Callback URL is missing a host")
    }
    val origin = formatOrigin(url)
    return CallbackDestination.WebUrl(
        rawUrl = trimmed,
        origin = origin,
        host = url.host,
        displayUrl = formatDisplayUrl(origin, url),
        isCleartext = url.scheme == "http" && !isLoopbackHost(url.host),
    )
}

fun parseWebOrigin(referrer: Uri?): String? = parseWebOrigin(referrer?.toString())

fun parseWebOrigin(rawReferrer: String?): String? {
    val trimmed = rawReferrer?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val beforeQueryOrFragment = trimmed.substringBefore('?').substringBefore('#')
    if ('\\' in beforeQueryOrFragment) return null
    val url = trimmed.toHttpUrlOrNull() ?: return null
    if (url.host.isBlank() || hasEmbeddedUserinfo(beforeQueryOrFragment, url)) return null
    return formatOrigin(url)
}

fun isOriginMismatch(
    referrerOrigin: String?,
    destination: CallbackDestination,
): Boolean {
    if (referrerOrigin.isNullOrBlank()) return false
    if (destination !is CallbackDestination.WebUrl) return false
    return !referrerOrigin.equals(destination.origin, ignoreCase = true)
}

private fun hasEmbeddedUserinfo(beforeQueryOrFragment: String, url: HttpUrl): Boolean {
    val authority = beforeQueryOrFragment.substringAfter("://", "").substringBefore('/')
    return '@' in authority || url.username.isNotEmpty() || url.password.isNotEmpty()
}

private fun isLoopbackHost(host: String): Boolean {
    val normalized = host.removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)
    return normalized == "localhost" || normalized == "127.0.0.1" || normalized == "::1"
}

private fun formatOrigin(url: HttpUrl): String {
    val formattedHost = if (':' in url.host) "[${url.host}]" else url.host
    val portSuffix = if (url.port != HttpUrl.defaultPort(url.scheme)) ":${url.port}" else ""
    return "${url.scheme}://$formattedHost$portSuffix"
}

private fun formatDisplayUrl(origin: String, url: HttpUrl): String {
    val pathSuffix = if (url.encodedPath == "/" && url.encodedQuery == null && url.encodedFragment == null) {
        ""
    } else {
        url.encodedPath
    }
    val querySuffix = url.encodedQuery?.let { "?$it" }.orEmpty()
    val fragmentSuffix = url.encodedFragment?.let { "#$it" }.orEmpty()
    return "$origin$pathSuffix$querySuffix$fragmentSuffix"
}
