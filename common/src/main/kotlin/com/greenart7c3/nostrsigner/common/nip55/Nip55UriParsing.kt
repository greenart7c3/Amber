package com.greenart7c3.nostrsigner.common.nip55

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.decodeQueryParamValue
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.utils.Hex
import java.net.URLDecoder

private val URL_ENCODED_REGEX = Regex("%[0-9a-fA-F]{2}")

data class Nip55ParsedRequest(
    val type: SignerType,
    val rawType: String?,
    val data: String,
    val pubKey: String,
    val callbackUrl: String?,
    val appName: String,
    val gzipCompression: Boolean,
    val returnEvent: Boolean,
    val currentUser: String?,
    val nip44v3Kind: Int?,
    val nip44v3Scope: String,
    val fromUri: Boolean,
    val explicitSignatureOnly: Boolean = false,
)

fun parseNip55SignerType(type: String?): SignerType = when (type) {
    "sign_event" -> SignerType.SIGN_EVENT
    "get_public_key" -> SignerType.GET_PUBLIC_KEY
    "nip04_encrypt" -> SignerType.NIP04_ENCRYPT
    "nip04_decrypt" -> SignerType.NIP04_DECRYPT
    "nip44_encrypt" -> SignerType.NIP44_ENCRYPT
    "nip44_decrypt" -> SignerType.NIP44_DECRYPT
    "nip44v3_encrypt" -> SignerType.NIP44_V3_ENCRYPT
    "nip44v3_decrypt" -> SignerType.NIP44_V3_DECRYPT
    "decrypt_zap_event" -> SignerType.DECRYPT_ZAP_EVENT
    "sign_psbt" -> SignerType.SIGN_PSBT
    else -> SignerType.INVALID
}

fun nip55RequestRejection(
    type: SignerType,
    rawType: String?,
    fromUri: Boolean,
): String? = when {
    type == SignerType.INVALID -> "Unknown signer type: $rawType"
    fromUri && type == SignerType.DECRYPT_ZAP_EVENT -> "decrypt_zap_event is not supported in a URL request"
    else -> null
}

fun decodeNip55Data(
    data: String,
    replacePlus: Boolean = true,
    decode: Boolean = true,
): String {
    val stripped = data.replace("nostrsigner:", "")
    val raw = if (replacePlus) stripped.replace("+", "%2b") else stripped
    if (!decode) return raw
    return URLDecoder.decode(raw, "utf-8")
}

fun isNip55UrlEncoded(input: String): Boolean = URL_ENCODED_REGEX.containsMatchIn(input)

fun parseNip55PubKey(key: String): String? {
    if (key.startsWith("npub1")) {
        return key
    }
    return try {
        Hex.decode(key).toNpub()
    } catch (_: Exception) {
        null
    }
}

fun isNip55WebRequest(
    hasApplicationIdExtra: Boolean,
    hasBrowsableCategory: Boolean,
    referrerIsBrowser: Boolean,
    typeExtra: String?,
    dataString: String?,
): Boolean {
    if (hasApplicationIdExtra) return true
    if (!typeExtra.isNullOrBlank()) return false
    return hasBrowsableCategory || referrerIsBrowser || hasNip55TypeQueryParameter(dataString)
}

private fun hasNip55TypeQueryParameter(dataString: String?): Boolean {
    if (dataString.isNullOrBlank()) return false
    val decoded = try {
        URLDecoder.decode(dataString.replace("+", "%2b"), "utf-8")
    } catch (_: Exception) {
        dataString
    }
    return listOf(dataString, decoded).any { data ->
        data.substringAfter('?', "")
            .split('?', '&')
            .any { it.startsWith("type=") }
    }
}

data class Nip55UriParts(
    val rawPayload: String,
    val rawQuery: String,
)

fun splitNip55Uri(uri: String): Nip55UriParts {
    val stripped = uri.removePrefix("nostrsigner:")
    val questionIndex = stripped.indexOf('?')
    if (questionIndex < 0) {
        return Nip55UriParts(rawPayload = stripped, rawQuery = "")
    }
    val before = stripped.substring(0, questionIndex)
    val after = stripped.substring(questionIndex + 1)
    if (before.isNotEmpty() && after.startsWith("iv=")) {
        val ivEnd = after.indexOfAny(charArrayOf('&', '?'))
        return if (ivEnd < 0) {
            Nip55UriParts(rawPayload = stripped, rawQuery = "")
        } else {
            Nip55UriParts(
                rawPayload = "$before?${after.substring(0, ivEnd)}",
                rawQuery = after.substring(ivEnd + 1),
            )
        }
    }
    return Nip55UriParts(rawPayload = before, rawQuery = after)
}

fun parseNip55Uri(uri: String): Nip55ParsedRequest? {
    val parts = splitNip55Uri(uri)
    val parameters = parts.rawQuery.split('&').filter { it.isNotBlank() }
    if (parameters.isEmpty()) return null
    val data = decodeNip55Data(parts.rawPayload)

    val values = mutableMapOf<String, String>()
    parameters.forEach {
        val name = it.substringBefore("=")
        val key = if (name.lowercase() == "pubkey") "pubkey" else name
        values[key] = decodeQueryParamValue(it.substringAfter("=", ""))
    }
    return Nip55ParsedRequest(
        type = parseNip55SignerType(values["type"]),
        rawType = values["type"],
        data = data,
        pubKey = values["pubkey"] ?: "",
        callbackUrl = values["callbackUrl"],
        appName = sanitizeAppName(values["appName"] ?: ""),
        gzipCompression = values["compressionType"] == "gzip",
        returnEvent = values["returnType"] == "event",
        currentUser = null,
        nip44v3Kind = values["kind"]?.toIntOrNull(),
        nip44v3Scope = values["scope"] ?: "",
        fromUri = true,
    )
}

fun parseNip55Extras(
    uri: String,
    replacePlus: Boolean,
    payloadOverride: String? = null,
    extra: (String) -> String?,
): Nip55ParsedRequest {
    val data = payloadOverride ?: try {
        decodeNip55Data(uri, replacePlus, isNip55UrlEncoded(uri))
    } catch (_: Exception) {
        uri.replace("nostrsigner:", "")
    }
    val type = extra("type")
    val rawReturnType = extra("returnType")
    return Nip55ParsedRequest(
        type = parseNip55SignerType(type),
        rawType = type,
        data = data,
        pubKey = extra("pubKey") ?: extra("pubkey") ?: "",
        callbackUrl = extra("callbackUrl"),
        appName = sanitizeAppName(extra("appName") ?: ""),
        gzipCompression = extra("compression") == "gzip",
        returnEvent = rawReturnType == "event",
        currentUser = extra("current_user")?.let(::parseNip55PubKey),
        nip44v3Kind = extra("kind")?.toIntOrNull(),
        nip44v3Scope = extra("scope") ?: "",
        fromUri = false,
        explicitSignatureOnly = rawReturnType?.equals("signature", ignoreCase = true) == true,
    )
}
