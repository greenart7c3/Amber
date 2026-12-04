package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl

data class Nip46Connection(
    val key: String,
    val localKey: String,
    val secret: String,
    val useSecret: Boolean,
    val isConnected: Boolean,
    val isExpired: Boolean,
)

sealed interface Nip46Admission {
    data class RefuseConnect(val message: String) : Nip46Admission

    data object Unknown : Nip46Admission

    data object Ignore : Nip46Admission

    data class AckRepeatedConnect(val connection: Nip46Connection) : Nip46Admission

    data class Admit(val stored: Nip46Connection?, val bySecret: Nip46Connection?) : Nip46Admission
}

const val NIP46_NO_PERMISSION = "no permission"

sealed interface Nip46AdmissionReply {
    data class Ack(val connection: Nip46Connection, val relays: List<NormalizedRelayUrl>) : Nip46AdmissionReply {
        val result: String get() = "ack"
        val attempts: Int get() = BUNKER_REPLY_ATTEMPTS
    }

    data class Refuse(val error: String, val relays: List<NormalizedRelayUrl>, val log: String) : Nip46AdmissionReply {
        val attempts: Int get() = UNVERIFIED_REPLY_ATTEMPTS
    }

    data class Drop(val log: String) : Nip46AdmissionReply
}

fun Nip46Admission.reply(
    senderKey: String,
    requestId: String,
    storedRelays: List<NormalizedRelayUrl>?,
    bySecretRelays: List<NormalizedRelayUrl>?,
    deliveredOn: List<NormalizedRelayUrl>,
): Nip46AdmissionReply? = when (this) {
    is Nip46Admission.AckRepeatedConnect -> Nip46AdmissionReply.Ack(connection, storedRelays.orEmpty().ifEmpty { deliveredOn })
    is Nip46Admission.RefuseConnect -> Nip46AdmissionReply.Refuse(message, bySecretRelays ?: deliveredOn, "Connection rejected: $message")
    Nip46Admission.Unknown -> Nip46AdmissionReply.Refuse(NIP46_NO_PERMISSION, deliveredOn, "No permission found for $senderKey")
    Nip46Admission.Ignore -> Nip46AdmissionReply.Drop("Request $requestId from $senderKey reached another connection's key")
    is Nip46Admission.Admit -> null
}

fun admitNip46Request(
    type: SignerType,
    stored: Nip46Connection?,
    routedPrivKey: String,
    connectSecret: String? = null,
    bySecret: Nip46Connection? = null,
): Nip46Admission {
    val live = stored?.takeUnless { it.isExpired }
    if (live != null && connectsThroughOtherKey(live.localKey, routedPrivKey, type)) return Nip46Admission.Ignore
    if (live != null && isRepeatedConnect(type, live.key, live.secret, live.useSecret, live.isConnected)) {
        return Nip46Admission.AckRepeatedConnect(live)
    }
    val liveBySecret = bySecret?.takeUnless { it.isExpired }
    if (connectSecret != null) {
        connectSecretRejection(
            connectSecret,
            appFound = liveBySecret != null,
            appConnected = liveBySecret?.isConnected == true,
            appUsesSecret = liveBySecret?.useSecret == true,
        )?.let { return Nip46Admission.RefuseConnect(it) }
    }
    if (live == null && liveBySecret == null) return Nip46Admission.Unknown
    return Nip46Admission.Admit(live, liveBySecret)
}
