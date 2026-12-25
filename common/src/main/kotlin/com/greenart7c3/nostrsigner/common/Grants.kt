package com.greenart7c3.nostrsigner.common

val contentScopedSignerTypes = setOf(
    SignerType.NIP04_ENCRYPT,
    SignerType.NIP44_ENCRYPT,
    SignerType.NIP04_DECRYPT,
    SignerType.NIP44_DECRYPT,
)

data class Grant(
    val type: String,
    val kind: Int?,
    val acceptable: Boolean,
    val rememberType: Int,
    val acceptUntil: Long,
    val rejectUntil: Long,
    val relay: String = "",
)

const val REMEMBER_ALWAYS = 4

fun signPolicyGrants(
    signPolicy: Int,
    basic: List<RequestedPermission>,
    checked: List<RequestedPermission>,
    isStored: (type: String, kind: Int?) -> Boolean,
): List<Grant>? {
    val granted = when (signPolicy) {
        0 -> basic
        1 -> checked
        SIGN_POLICY_FULLY_TRUST -> emptyList()
        else -> return null
    }
    val grants = mutableListOf<Grant>()
    granted.forEach { perm ->
        expandPermissionTypes(perm.type).forEach { type ->
            if (!isStored(type, perm.kind) && grants.none { it.type == type && it.kind == perm.kind }) {
                val relay = if (type == "SIGN_EVENT" && perm.kind == RELAY_AUTH_KIND) "*" else ""
                grants += Grant(type, perm.kind, acceptable = true, rememberType = REMEMBER_ALWAYS, acceptUntil = REMEMBER_FOREVER, rejectUntil = 0, relay = relay)
            }
        }
    }
    return grants
}

data class RememberedGrant(val grant: Grant, private val otherScopeType: String?) {
    fun replaces(type: String, kind: Int?, relay: String): Boolean = replacesGrant(grant.type, grant.kind, grant.relay, otherScopeType, type, kind, relay)
}

fun <G> revertedGrants(current: List<G>, before: List<G>, after: List<G>): List<G> {
    val added = (after - before.toSet()).toSet()
    val replaced = before - after.toSet()
    val restored = current.filterNot { it in added }
    return restored + replaced.filterNot { it in restored }
}

fun revertedConnectKey(isNostrConnectUri: Boolean, secret: String): String? = secret.takeIf { !isNostrConnectUri && it.isNotBlank() }

fun rememberedGrant(
    type: SignerType,
    contentType: String,
    wholeNip: Boolean,
    kind: Int?,
    accepted: Boolean,
    rememberType: Int,
    relay: String,
    now: Long,
): RememberedGrant {
    val contentScoped = type in contentScopedSignerTypes
    val typeName = if (contentScoped && !wholeNip) contentType else type.toString()
    val otherScopeType = when {
        !contentScoped -> null
        wholeNip -> contentType
        else -> type.toString()
    }
    val until = rememberUntil(rememberType, now)
    val grant = Grant(typeName, kind, accepted, rememberType, if (accepted) until else 0, if (accepted) 0 else until, relay)
    return RememberedGrant(grant, otherScopeType)
}
