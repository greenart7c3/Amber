package com.greenart7c3.nostrsigner.ui.components

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.connect
import com.greenart7c3.nostrsigner.commonsui.decrypt_zap_event
import com.greenart7c3.nostrsigner.commonsui.encrypt_this_list_of_tags_with
import com.greenart7c3.nostrsigner.commonsui.encrypt_this_text_with
import com.greenart7c3.nostrsigner.commonsui.encrypt_with
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.commonsui.read_from_encrypted_content
import com.greenart7c3.nostrsigner.commonsui.read_this_list_of_tags_from_encrypted_content
import com.greenart7c3.nostrsigner.commonsui.read_this_text_from_encrypted_content
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.greenart7c3.nostrsigner.models.EventEncryptedDataKind
import com.greenart7c3.nostrsigner.models.PrivateZapEncryptedDataKind
import com.greenart7c3.nostrsigner.models.TagArrayEncryptedDataKind
import com.greenart7c3.nostrsigner.models.encryptDecryptSignerTypes

enum class RequestPayloadShape {
    EVENT,
    TAG_ARRAY,
    CLEAR_TEXT,
    PRIVATE_ZAP,
}

data class RequestGroupKey(
    val type: SignerType,
    val kind: Int?,
    val payload: RequestPayloadShape?,
)

fun requestGroupKey(
    type: SignerType,
    eventKind: Int?,
    encryptedData: EncryptedDataKind?,
    nip44v3Kind: Int?,
): RequestGroupKey = when (type) {
    SignerType.SIGN_EVENT -> RequestGroupKey(type, eventKind, null)
    SignerType.NIP44_V3_ENCRYPT, SignerType.NIP44_V3_DECRYPT -> RequestGroupKey(type, nip44v3Kind, null)
    in encryptDecryptSignerTypes -> when (encryptedData) {
        is EventEncryptedDataKind -> RequestGroupKey(type, encryptedData.event.kind, RequestPayloadShape.EVENT)
        is TagArrayEncryptedDataKind -> RequestGroupKey(type, null, RequestPayloadShape.TAG_ARRAY)
        is ClearTextEncryptedDataKind -> RequestGroupKey(type, null, RequestPayloadShape.CLEAR_TEXT)
        is PrivateZapEncryptedDataKind -> RequestGroupKey(type, null, RequestPayloadShape.PRIVATE_ZAP)
        else -> RequestGroupKey(type, null, null)
    }
    else -> RequestGroupKey(type, null, null)
}

fun <T> groupRequests(
    items: List<T>,
    keyOf: (T) -> RequestGroupKey,
): List<Pair<RequestGroupKey, List<T>>> = items.groupBy(keyOf).toList()
    .sortedWith(
        compareBy(
            { it.first.type.ordinal },
            { it.first.payload?.ordinal ?: -1 },
            { it.first.kind ?: -1 },
        ),
    )

fun RequestGroupKey.toLabel(): String {
    val isEncrypt = type.name.contains("ENCRYPT")
    val nip = type.name.split("_").first()
    return when {
        type == SignerType.CONNECT -> getStringBlocking(Res.string.connect)
        type == SignerType.SIGN_EVENT -> Permission("sign_event", kind).localizedBlocking()
        payload == RequestPayloadShape.EVENT -> {
            val kindLabel = Permission("sign_event", kind).localizedBlocking()
            if (isEncrypt) {
                getStringBlocking(Res.string.encrypt_with, kindLabel, nip)
            } else {
                getStringBlocking(Res.string.read_from_encrypted_content, kindLabel, nip)
            }
        }
        payload == RequestPayloadShape.TAG_ARRAY -> if (isEncrypt) {
            getStringBlocking(Res.string.encrypt_this_list_of_tags_with, nip)
        } else {
            getStringBlocking(Res.string.read_this_list_of_tags_from_encrypted_content, nip)
        }
        payload == RequestPayloadShape.CLEAR_TEXT -> if (isEncrypt) {
            getStringBlocking(Res.string.encrypt_this_text_with, nip)
        } else {
            getStringBlocking(Res.string.read_this_text_from_encrypted_content, nip)
        }
        payload == RequestPayloadShape.PRIVATE_ZAP -> getStringBlocking(Res.string.decrypt_zap_event).replaceFirstChar { it.uppercase() }
        (type == SignerType.NIP44_V3_ENCRYPT || type == SignerType.NIP44_V3_DECRYPT) && kind != null -> {
            val kindLabel = Permission("sign_event", kind).localizedBlocking()
            if (isEncrypt) {
                getStringBlocking(Res.string.encrypt_with, kindLabel, nip)
            } else {
                getStringBlocking(Res.string.read_from_encrypted_content, kindLabel, nip)
            }
        }
        else -> Permission(type.name.lowercase(), null).localizedBlocking()
    }
}

enum class RequestGroupScopeKind {
    NONE,
    RELAY_AUTH,
    ENCRYPTION_METHOD,
    NIP44_V3_KIND,
}

fun RequestGroupKey.scopeKind(): RequestGroupScopeKind = when (type) {
    SignerType.SIGN_EVENT if kind == 22242 -> RequestGroupScopeKind.RELAY_AUTH
    SignerType.NIP44_V3_ENCRYPT, SignerType.NIP44_V3_DECRYPT -> RequestGroupScopeKind.NIP44_V3_KIND
    SignerType.DECRYPT_ZAP_EVENT -> RequestGroupScopeKind.NONE
    in encryptDecryptSignerTypes -> RequestGroupScopeKind.ENCRYPTION_METHOD
    else -> RequestGroupScopeKind.NONE
}

fun defaultDecryptTypeScope(type: SignerType): DecryptTypeScope = if (type == SignerType.NIP44_V3_ENCRYPT || type == SignerType.NIP44_V3_DECRYPT) {
    DecryptTypeScope.SPECIFIC
} else {
    DecryptTypeScope.ALL
}

fun RequestGroupKey.hasGroupOptions(): Boolean = type != SignerType.CONNECT && type != SignerType.GET_PUBLIC_KEY
