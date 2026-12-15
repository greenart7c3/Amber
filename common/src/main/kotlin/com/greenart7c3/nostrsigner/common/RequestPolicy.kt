package com.greenart7c3.nostrsigner.common

import java.net.URLDecoder

fun connectsThroughOtherKey(appLocalKey: String, routedPrivKey: String, type: SignerType): Boolean = routedPrivKey.isNotEmpty() && type != SignerType.CONNECT && appLocalKey != routedPrivKey

fun hasAmbiguousRelayTags(kind: Int, tags: Array<Array<String>>): Boolean = kind == 22242 && tags.count { it.size > 1 && it[0] == "relay" } > 1

const val APP_NAME_MAX = 64

const val APP_URL_MAX = 256

private val HEX_PUBKEY = Regex("[0-9a-f]{64}")

fun isHexPubKey(value: String): Boolean = HEX_PUBKEY.matches(value)

fun sanitizeSingleLine(text: String, max: Int): String {
    val cleaned = buildString {
        text.codePoints().forEach { cp ->
            when (Character.getType(cp).toByte()) {
                Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE, Character.UNASSIGNED, Character.SURROGATE -> {
                    if (Character.isWhitespace(cp)) append(' ')
                }
                Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> append(' ')
                else -> appendCodePoint(cp)
            }
        }
    }.replace(Regex("\\s+"), " ").trim()
    if (cleaned.codePointCount(0, cleaned.length) <= max) return cleaned
    return cleaned.substring(0, cleaned.offsetByCodePoints(0, max - 1)).trimEnd() + "…"
}

fun sanitizeAppName(name: String, max: Int = APP_NAME_MAX): String = sanitizeSingleLine(name, max)

fun sanitizeAppUrl(url: String, max: Int = APP_URL_MAX): String = sanitizeAppName(url, max)

fun decodeQueryParamValue(value: String): String = try {
    URLDecoder.decode(value, "utf-8")
} catch (_: Exception) {
    value
}
