package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestSign

const val NIP46_MULTI_RELAY_AUTH = "refusing a multi-relay auth event"

const val NIP46_USER_REJECTED = "user rejected"

sealed interface Nip46Step {
    data class SwitchRelays(val result: String?) : Nip46Step

    data object Logout : Nip46Step {
        const val RESULT = "ack"
    }

    data class Refuse(val error: String, val log: String, val recordRejected: Boolean = false) : Nip46Step

    data object Decide : Nip46Step
}

fun nip46Step(
    request: BunkerRequest,
    type: SignerType,
    authWhitelist: List<String>,
    defaultRelays: List<String>,
): Nip46Step {
    val authEvent = (request as? BunkerRequestSign)?.event?.takeIf { it.kind == RELAY_AUTH_KIND }
    val relayHost = authEvent?.let { relayAuthHost(it.tags) }.orEmpty()
    return when {
        type == SignerType.SWITCH_RELAYS -> Nip46Step.SwitchRelays(switchRelaysResult(defaultRelays))
        type == SignerType.LOGOUT -> Nip46Step.Logout
        authEvent != null && hasAmbiguousRelayTags(authEvent.kind, authEvent.tags) ->
            Nip46Step.Refuse(NIP46_MULTI_RELAY_AUTH, "Refusing a multi-relay auth event ${request.id}")
        authEvent != null && isBlockedByAuthWhitelist(authEvent.kind, relayHost, authWhitelist) ->
            Nip46Step.Refuse(NIP46_USER_REJECTED, "Relay auth for $relayHost is not in the auth whitelist", recordRejected = true)
        type in nip44v3SignerTypes && request.nip44v3Kind() == null ->
            Nip46Step.Refuse(NIP44V3_KIND_REQUIRED, "Rejecting invalid NIP-44 v3 request: $NIP44V3_KIND_REQUIRED")
        else -> Nip46Step.Decide
    }
}
