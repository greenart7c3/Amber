package com.greenart7c3.nostrsigner.commonsui

private const val BINARY_PREVIEW_BYTES = 48

/**
 * How a NIP-44 v3 plaintext is shown to the user: the text itself when the bytes are readable
 * UTF-8, otherwise its size and the first bytes in hex, since v3 carries arbitrary binary.
 */
fun nip44v3PayloadText(plaintext: ByteArray): String = plaintext.readableTextOrNull() ?: describeBinary(plaintext)

internal fun ByteArray.readableTextOrNull(): String? {
    val text = try {
        decodeToString(throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        return null
    }
    return text.takeIf { decoded -> decoded.none { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' } }
}

private fun describeBinary(bytes: ByteArray): String {
    val hex = bytes.take(BINARY_PREVIEW_BYTES).joinToString(" ") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    val truncated = if (bytes.size > BINARY_PREVIEW_BYTES) " …" else ""
    return getStringBlocking(Res.string.nip44_v3_binary_payload, bytes.size) + "\n" + hex + truncated
}
