package com.greenart7c3.nostrsigner

import com.greenart7c3.nostrsigner.common.nip55.parseNip55QueryOptions
import com.greenart7c3.nostrsigner.common.nip55.utf8ByteLength as commonUtf8ByteLength
import com.greenart7c3.nostrsigner.service.EphemeralPayloadStore

internal const val MAX_INLINE_CURSOR_BYTES = 1_536 * 1024
private const val CURSOR_FIELD_SLOT_OVERHEAD_BYTES = 16L
private const val CURSOR_DEFAULT_FIELD_BYTES = 32L

internal data class SignerQueryOptions(
    val baseUri: String,
    val payloadInUri: Boolean,
    val acceptResultUri: Boolean,
    val returnType: String?,
    val retainPayload: Boolean = false,
)

internal class SignerCursorPayload(
    val columns: Array<String>,
    val values: Array<Any>,
)

internal fun utf8ByteLength(text: String): Long = commonUtf8ByteLength(text)

internal fun SignerCursorPayload.estimatedRowBytes(): Long = values.sumOf { value ->
    when (value) {
        is String -> utf8ByteLength(value) + CURSOR_FIELD_SLOT_OVERHEAD_BYTES
        is ByteArray -> value.size.toLong() + CURSOR_FIELD_SLOT_OVERHEAD_BYTES
        else -> CURSOR_DEFAULT_FIELD_BYTES
    }
}

internal fun SignerCursorPayload.fitsInCursorWindow(maxBytes: Int = MAX_INLINE_CURSOR_BYTES): Boolean = estimatedRowBytes() <= maxBytes.toLong()

internal fun parseSignerQueryOptions(uriString: String): SignerQueryOptions = parseNip55QueryOptions(uriString).let {
    SignerQueryOptions(
        baseUri = it.baseUri,
        payloadInUri = it.payloadInUri,
        acceptResultUri = it.acceptResultUri,
        returnType = it.returnType,
        retainPayload = it.retainPayload,
    )
}

internal fun buildSignEventCursorPayload(
    result: String,
    signedEventJson: String,
    isAnonymousZap: Boolean,
    acceptResultUri: Boolean,
    returnType: String?,
    inlineThresholdBytes: Int,
    spillResponse: ((ByteArray) -> String)?,
): SignerCursorPayload {
    val omitEvent = returnType.equals("signature", ignoreCase = true) && !isAnonymousZap
    val columns = ArrayList<String>(4)
    val values = ArrayList<Any>(4)
    appendPrimaryResult(columns, values, result, acceptResultUri, inlineThresholdBytes, spillResponse)
    if (!omitEvent) {
        appendEventResult(columns, values, signedEventJson, acceptResultUri, inlineThresholdBytes, spillResponse)
    }
    return SignerCursorPayload(columns.toTypedArray(), values.toTypedArray())
}

internal fun buildSingleValueCursorPayload(
    result: String,
    acceptResultUri: Boolean,
    inlineThresholdBytes: Int,
    spillResponse: ((ByteArray) -> String)?,
): SignerCursorPayload {
    val bytes = result.toByteArray(Charsets.UTF_8)
    if (acceptResultUri && spillResponse != null && bytes.size > inlineThresholdBytes) {
        return SignerCursorPayload(
            columns = arrayOf(EphemeralPayloadStore.EXTRA_RESULT_URI),
            values = arrayOf(spillResponse(bytes)),
        )
    }
    return SignerCursorPayload(
        columns = arrayOf("signature", "result"),
        values = arrayOf(result, result),
    )
}

private fun appendPrimaryResult(
    columns: MutableList<String>,
    values: MutableList<Any>,
    result: String,
    acceptResultUri: Boolean,
    inlineThresholdBytes: Int,
    spillResponse: ((ByteArray) -> String)?,
) {
    val bytes = result.toByteArray(Charsets.UTF_8)
    if (acceptResultUri && spillResponse != null && bytes.size > inlineThresholdBytes) {
        columns += EphemeralPayloadStore.EXTRA_RESULT_URI
        values += spillResponse(bytes)
    } else {
        columns += "signature"
        values += result
        columns += "result"
        values += result
    }
}

private fun appendEventResult(
    columns: MutableList<String>,
    values: MutableList<Any>,
    signedEventJson: String,
    acceptResultUri: Boolean,
    inlineThresholdBytes: Int,
    spillResponse: ((ByteArray) -> String)?,
) {
    val bytes = signedEventJson.toByteArray(Charsets.UTF_8)
    if (acceptResultUri && spillResponse != null && bytes.size > inlineThresholdBytes) {
        columns += EphemeralPayloadStore.EXTRA_EVENT_URI
        values += spillResponse(bytes)
    } else {
        columns += "event"
        values += signedEventJson
    }
}
