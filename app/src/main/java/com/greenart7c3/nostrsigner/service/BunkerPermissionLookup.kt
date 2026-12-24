package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.nip44v3Kind
import com.greenart7c3.nostrsigner.common.nip46SignerType
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest

fun bunkerPermission(
    application: ApplicationWithPermissions?,
    key: String,
    bunkerRequest: AmberBunkerRequest,
    relayUrl: String? = null,
): ApplicationPermissionsEntity? {
    val grants = application?.permissions?.filter { it.pkKey == key } ?: return null
    val type = nip46SignerType(bunkerRequest.request.method)
    return when (type) {
        SignerType.CONNECT, SignerType.GET_PUBLIC_KEY -> null
        SignerType.SIGN_EVENT -> bunkerRequest.signedEvent?.let { event ->
            lookupGrant(grants, SignerType.SIGN_EVENT, event.kind, null, relayUrl)
        }
        SignerType.NIP44_V3_ENCRYPT, SignerType.NIP44_V3_DECRYPT -> lookupGrant(grants, type, bunkerRequest.request.nip44v3Kind(), null, null)
        else -> lookupGrant(grants, type, null, bunkerRequest.encryptedData, null)
    }
}
