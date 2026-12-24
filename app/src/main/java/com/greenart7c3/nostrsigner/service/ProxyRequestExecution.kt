package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.PrivateZapEncryptedDataKind
import com.greenart7c3.nostrsigner.models.encryptSignerTypes
import com.vitorpamplona.quartz.nip01Core.core.Event

fun signEventIfNeeded(
    account: Account,
    event: Event,
): Event {
    if (!account.isProxy || event.sig.isNotEmpty()) return event
    return account.signSync(
        createdAt = event.createdAt,
        kind = event.kind,
        tags = event.tags,
        content = event.content,
    )
}

suspend fun encryptOrDecryptIfNeeded(
    account: Account,
    intentData: IntentData,
): IntentData {
    if (!account.isProxy || !intentData.encryptedData?.result.isNullOrEmpty()) return intentData
    val result = AmberUtils.encryptOrDecryptData(
        data = intentData.data,
        type = intentData.type,
        account = account,
        pubKey = intentData.pubKey,
        nip44v3Kind = intentData.nip44v3Kind,
        nip44v3Scope = intentData.nip44v3Scope,
    ) ?: throw RemoteBunkerException("Could not decrypt the message")
    return intentData.copy(encryptedData = resolvedEncryptedDataKind(intentData, result))
}

private fun resolvedEncryptedDataKind(
    intentData: IntentData,
    result: String,
): EncryptedDataKind = when (intentData.type) {
    SignerType.DECRYPT_ZAP_EVENT -> PrivateZapEncryptedDataKind(result)
    in encryptSignerTypes -> localPreviewOf(intentData.data, intentData.data, result) {
        AmberLog.e("ProxyRequestExecution", it)
    }
    else -> localPreviewOf(result, intentData.data, result) {
        AmberLog.e("ProxyRequestExecution", it)
    }
}
