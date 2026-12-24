package com.greenart7c3.nostrsigner.common

fun activeDecision(acceptable: Boolean, acceptUntil: Long, rejectUntil: Long, now: Long): Boolean? = when {
    !acceptable && rejectUntil > now -> false
    acceptable && acceptUntil > now -> true
    else -> null
}

const val REMEMBER_FOREVER = Long.MAX_VALUE / 1000

fun rememberUntil(screenCode: Int, now: Long): Long = when (screenCode) {
    1 -> now + 60
    2 -> now + 5 * 60
    3 -> now + 10 * 60
    4 -> REMEMBER_FOREVER
    5 -> now + 60 * 60
    6 -> now + 24 * 60 * 60
    7 -> now + 7 * 24 * 60 * 60
    else -> 0L
}

fun replacesGrant(
    type: String,
    kind: Int?,
    relay: String,
    otherScopeType: String?,
    existingType: String,
    existingKind: Int?,
    existingRelay: String,
): Boolean = when {
    kind != null ->
        existingType == type &&
            existingKind == kind &&
            when (relay) {
                "*" -> true
                "" -> existingRelay.isEmpty()
                else -> existingRelay == relay
            }
    existingType == type -> type != "SIGN_EVENT"
    else -> existingType == otherScopeType
}

const val SIGN_POLICY_MANUAL = 1
const val SIGN_POLICY_FULLY_TRUST = 2

fun signPolicyForFullTrust(fullyTrusted: Boolean): Int = if (fullyTrusted) SIGN_POLICY_FULLY_TRUST else SIGN_POLICY_MANUAL

fun rememberedDecision(signPolicy: Int?, decision: Boolean?): Boolean? {
    if (decision == false) {
        return false
    }
    if (signPolicy == SIGN_POLICY_FULLY_TRUST) {
        return true
    }
    return decision
}

data class PermissionKey(val type: String, val kind: Int? = null)

fun permissionLookupOrder(type: SignerType, kind: Int?, contentType: String? = null, signNip: Int? = null): List<PermissionKey> = when (type) {
    SignerType.SIGN_EVENT -> listOfNotNull(PermissionKey(type.name, kind), signNip?.let { PermissionKey("NIP", it) })
    SignerType.NIP44_V3_ENCRYPT, SignerType.NIP44_V3_DECRYPT -> listOf(PermissionKey(type.name, kind), PermissionKey(type.name)).distinct()
    SignerType.NIP04_ENCRYPT, SignerType.NIP04_DECRYPT -> contentScopedLookup(type, contentType, nip = 4)
    SignerType.NIP44_ENCRYPT, SignerType.NIP44_DECRYPT -> contentScopedLookup(type, contentType, nip = 44)
    else -> listOf(PermissionKey(type.name))
}

private fun contentScopedLookup(type: SignerType, contentType: String?, nip: Int) = listOfNotNull(contentType?.let { PermissionKey(it) }, PermissionKey(type.name), PermissionKey("NIP", nip)).distinct()
