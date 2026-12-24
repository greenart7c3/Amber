package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.contentScopedSignerTypes
import com.greenart7c3.nostrsigner.common.permissionLookupOrder
import com.greenart7c3.nostrsigner.common.rememberedDecision
import com.greenart7c3.nostrsigner.commonsui.kindToNip
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.isAllRelaysGrant
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.toPermissionTypeString
import com.vitorpamplona.quartz.utils.TimeUtils

fun intentPermission(
    application: ApplicationWithPermissions?,
    key: String,
    intentData: IntentData,
    relayUrl: String? = null,
): ApplicationPermissionsEntity? {
    val grants = application?.permissions?.filter { it.pkKey == key } ?: return null
    return when (intentData.type) {
        SignerType.GET_PUBLIC_KEY, SignerType.CONNECT, SignerType.PING -> null
        SignerType.SIGN_EVENT -> intentData.event?.let { event ->
            lookupGrant(grants, SignerType.SIGN_EVENT, event.kind, null, relayUrl)
        }
        SignerType.NIP44_V3_ENCRYPT, SignerType.NIP44_V3_DECRYPT -> lookupGrant(grants, intentData.type, intentData.nip44v3Kind, null, null)
        else -> lookupGrant(grants, intentData.type, null, intentData.encryptedData, null)
    }
}

internal fun lookupGrant(
    grants: List<ApplicationPermissionsEntity>,
    type: SignerType,
    kind: Int?,
    encryptedData: EncryptedDataKind?,
    relayUrl: String?,
): ApplicationPermissionsEntity? {
    if (type == SignerType.SIGN_EVENT && kind == RELAY_AUTH_KIND) {
        return relayAuthGrant(grants, type.name, relayUrl)
    }
    val contentType = if (type in contentScopedSignerTypes && encryptedData != null) {
        type.toPermissionTypeString(encryptedData)
    } else {
        null
    }
    val signNip = if (type == SignerType.SIGN_EVENT) kind?.kindToNip()?.toIntOrNull() else null
    return permissionLookupOrder(type, kind, contentType, signNip).firstNotNullOfOrNull { key ->
        grants.selectGrant { it.type == key.type && it.kind == key.kind }
    }
}

private fun relayAuthGrant(
    grants: List<ApplicationPermissionsEntity>,
    type: String,
    relayUrl: String?,
): ApplicationPermissionsEntity? {
    val exact = relayUrl?.takeIf { it.isNotEmpty() }?.let { host ->
        grants.selectGrant { it.type == type && it.kind == RELAY_AUTH_KIND && it.relay == host }
    }
    return exact ?: grants.selectGrant { it.type == type && it.kind == RELAY_AUTH_KIND && isAllRelaysGrant(it.relay) }
}

private val grantPreferenceOrder = compareBy<ApplicationPermissionsEntity> { it.acceptable }.thenByDescending { it.id }

private fun List<ApplicationPermissionsEntity>.selectGrant(
    predicate: (ApplicationPermissionsEntity) -> Boolean,
): ApplicationPermissionsEntity? = filter(predicate).minWithOrNull(grantPreferenceOrder)

internal const val RELAY_AUTH_KIND = 22242

fun isRemembered(signPolicy: Int?, permission: ApplicationPermissionsEntity?): Boolean? = rememberedDecision(signPolicy, permission?.activeDecision(TimeUtils.now()))
