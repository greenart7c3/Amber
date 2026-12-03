package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestSign

private val nip46Methods = mapOf(
    "connect" to SignerType.CONNECT,
    "sign_event" to SignerType.SIGN_EVENT,
    "get_public_key" to SignerType.GET_PUBLIC_KEY,
    "nip04_encrypt" to SignerType.NIP04_ENCRYPT,
    "nip04_decrypt" to SignerType.NIP04_DECRYPT,
    "nip44_encrypt" to SignerType.NIP44_ENCRYPT,
    "nip44_decrypt" to SignerType.NIP44_DECRYPT,
    "nip44v3_encrypt" to SignerType.NIP44_V3_ENCRYPT,
    "nip44v3_decrypt" to SignerType.NIP44_V3_DECRYPT,
    "decrypt_zap_event" to SignerType.DECRYPT_ZAP_EVENT,
    "ping" to SignerType.PING,
    "switch_relays" to SignerType.SWITCH_RELAYS,
    "sign_psbt" to SignerType.SIGN_PSBT,
    "logout" to SignerType.LOGOUT,
)

fun nip46SignerType(method: String): SignerType = nip46Methods[method] ?: SignerType.INVALID

fun expandPermissionTypes(type: String): List<String> = when (val method = type.lowercase()) {
    "encrypt" -> listOf(SignerType.NIP04_ENCRYPT.toString(), SignerType.NIP44_ENCRYPT.toString())
    "decrypt" -> listOf(SignerType.NIP04_DECRYPT.toString(), SignerType.NIP44_DECRYPT.toString())
    else -> listOf(nip46SignerType(method).takeUnless { it == SignerType.INVALID }?.toString() ?: type.uppercase())
}

val nip44v3SignerTypes = setOf(SignerType.NIP44_V3_ENCRYPT, SignerType.NIP44_V3_DECRYPT)

const val NIP44V3_KIND_REQUIRED = "kind is required for nip44v3"

const val NIP44V3_DECRYPT_FAILED = "could not decrypt the message"

fun BunkerRequest.nip44v3Kind(): Int? = params.getOrNull(1)?.toIntOrNull()

fun BunkerRequest.nip44v3Scope(): String = params.getOrElse(2) { "" }

fun BunkerRequest.nip44v3Payload(): String = params.getOrElse(3) { "" }

fun BunkerRequest.zapRequestParam(): String? = params.getOrNull(1)

fun BunkerRequest.peerPubKeyParam(): String? = params.firstOrNull()

fun BunkerRequest.encryptionTextParam(): String = params.getOrElse(1) { "" }

fun BunkerRequest.eventParam(): String? = params.firstOrNull()

fun BunkerRequest.psbtParam(): String? = params.firstOrNull()

const val NIP46_INVALID_PARAMS = "invalid params"

fun BunkerRequest.hasRequiredParams(): Boolean = when (nip46SignerType(method)) {
    SignerType.SIGN_EVENT -> this is BunkerRequestSign
    SignerType.NIP04_ENCRYPT, SignerType.NIP04_DECRYPT, SignerType.NIP44_ENCRYPT, SignerType.NIP44_DECRYPT,
    SignerType.NIP44_V3_ENCRYPT, SignerType.NIP44_V3_DECRYPT,
    -> peerPubKeyParam() != null
    SignerType.SIGN_PSBT -> psbtParam() != null
    SignerType.DECRYPT_ZAP_EVENT -> zapRequestParam() != null
    else -> true
}

fun isRepeatedConnect(
    type: SignerType,
    appKey: String,
    appSecret: String,
    appUsesSecret: Boolean,
    appConnected: Boolean,
): Boolean {
    val usesBunkerSecret = appSecret != appKey && appUsesSecret
    return type == SignerType.CONNECT && (usesBunkerSecret || appConnected)
}

fun connectSecretRejection(
    secret: String,
    appFound: Boolean,
    appConnected: Boolean,
    appUsesSecret: Boolean,
): String? = when {
    !appFound -> "invalid secret"
    secret.isBlank() -> "no secret"
    appConnected -> "already connected"
    !appUsesSecret -> "secret not in use"
    else -> null
}
