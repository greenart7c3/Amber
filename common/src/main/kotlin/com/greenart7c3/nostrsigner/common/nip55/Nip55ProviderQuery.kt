package com.greenart7c3.nostrsigner.common.nip55

import com.greenart7c3.nostrsigner.common.decodeQueryParamValue

const val NIP55_PAYLOADS_AUTHORITY_SUFFIX = "PAYLOADS"
const val NIP55_QUERY_PARAM_PAYLOAD_IN_URI = "payload_in_uri"
const val NIP55_QUERY_PARAM_ACCEPT_RESULT_URI = "accept_result_uri"
const val NIP55_QUERY_PARAM_RETURN_TYPE = "return_type"
const val NIP55_QUERY_PARAM_RETAIN_PAYLOAD = "retain_payload"

private val NIP55_TOKEN_REGEX = Regex("^[0-9a-f]{32}$")

data class Nip55QueryOptions(
    val baseUri: String,
    val payloadInUri: Boolean,
    val acceptResultUri: Boolean,
    val returnType: String?,
    val retainPayload: Boolean = false,
)

fun parseNip55QueryOptions(uriString: String): Nip55QueryOptions {
    val baseUri = uriString.substringBefore('?')
    val query = uriString.substringAfter('?', "")
    if (query.isEmpty()) {
        return Nip55QueryOptions(baseUri, payloadInUri = false, acceptResultUri = false, returnType = null)
    }
    val params = HashMap<String, String>()
    for (pair in query.split('&')) {
        val idx = pair.indexOf('=')
        if (idx <= 0) continue
        val key = decodeQueryParamValue(pair.substring(0, idx))
        val value = decodeQueryParamValue(pair.substring(idx + 1))
        params[key] = value
    }
    return Nip55QueryOptions(
        baseUri = baseUri,
        payloadInUri = params[NIP55_QUERY_PARAM_PAYLOAD_IN_URI].isTruthyParam(),
        acceptResultUri = params[NIP55_QUERY_PARAM_ACCEPT_RESULT_URI].isTruthyParam(),
        returnType = params[NIP55_QUERY_PARAM_RETURN_TYPE],
        retainPayload = params[NIP55_QUERY_PARAM_RETAIN_PAYLOAD].isTruthyParam(),
    )
}

fun utf8ByteLength(text: String): Long {
    var bytes = 0L
    var i = 0
    val len = text.length
    while (i < len) {
        val code = text[i].code
        when {
            code < 0x80 -> bytes += 1L
            code < 0x800 -> bytes += 2L
            code in 0xD800..0xDBFF && i + 1 < len && text[i + 1].code in 0xDC00..0xDFFF -> {
                bytes += 4L
                i++
            }
            else -> bytes += 3L
        }
        i++
    }
    return bytes
}

object Nip55PayloadUri {
    fun buildPayloadUri(appId: String, token: String): String = "content://$appId.$NIP55_PAYLOADS_AUTHORITY_SUFFIX/$token"

    fun isPayloadsCollectionUri(uriString: String, appId: String): Boolean = uriString == "content://$appId.$NIP55_PAYLOADS_AUTHORITY_SUFFIX" ||
        uriString == "content://$appId.$NIP55_PAYLOADS_AUTHORITY_SUFFIX/"

    fun extractToken(uriString: String, appId: String): String? {
        val prefix = "content://$appId.$NIP55_PAYLOADS_AUTHORITY_SUFFIX/"
        if (!uriString.startsWith(prefix)) return null
        val candidate = uriString.removePrefix(prefix)
        return candidate.takeIf { NIP55_TOKEN_REGEX.matches(it) }
    }
}

private fun String?.isTruthyParam(): Boolean = this == "1" || equals("true", ignoreCase = true)
