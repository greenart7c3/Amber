package com.greenart7c3.nostrsigner.models

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.service.model.AmberEvent

interface EncryptedDataKind {
    val result: String
}

class ClearTextEncryptedDataKind(val text: String, override val result: String) : EncryptedDataKind

class TagArrayEncryptedDataKind(val tagArray: Array<Array<String>>, override val result: String) : EncryptedDataKind

class EventEncryptedDataKind(val event: AmberEvent, val sealEncryptedDataKind: EncryptedDataKind?, override val result: String) : EncryptedDataKind

class PrivateZapEncryptedDataKind(override val result: String) : EncryptedDataKind {
    val message: String by lazy { runCatching { AmberEvent.fromJson(result).content }.getOrDefault(result) }
}

fun EncryptedDataKind?.toPermissionType(isEncrypt: Boolean): String = when (this) {
    is ClearTextEncryptedDataKind -> if (isEncrypt) "ENCRYPT_CLEAR_TEXT" else "DECRYPT_CLEAR_TEXT"
    is TagArrayEncryptedDataKind -> if (isEncrypt) "ENCRYPT_TAG_ARRAY" else "DECRYPT_TAG_ARRAY"
    is EventEncryptedDataKind -> if (isEncrypt) "ENCRYPT_EVENT" else "DECRYPT_EVENT"
    is PrivateZapEncryptedDataKind -> "DECRYPT_ZAP_EVENT"
    null -> if (isEncrypt) "ENCRYPT_CLEAR_TEXT" else "DECRYPT_CLEAR_TEXT"
    else -> if (isEncrypt) "ENCRYPT_CLEAR_TEXT" else "DECRYPT_CLEAR_TEXT"
}

fun SignerType.toPermissionTypeString(encryptedData: EncryptedDataKind?): String = when (this) {
    SignerType.NIP04_ENCRYPT, SignerType.NIP44_ENCRYPT -> encryptedData.toPermissionType(isEncrypt = true)
    SignerType.NIP04_DECRYPT, SignerType.NIP44_DECRYPT -> encryptedData.toPermissionType(isEncrypt = false)
    SignerType.NIP44_V3_ENCRYPT, SignerType.NIP44_V3_DECRYPT -> this.toString()
    SignerType.DECRYPT_ZAP_EVENT -> "DECRYPT_ZAP_EVENT"
    else -> this.toString()
}

fun EncryptedDataKind?.nip44v3Plaintext(): String = (this as? ClearTextEncryptedDataKind)?.text ?: this?.result ?: ""

val encryptDecryptSignerTypes = setOf(
    SignerType.NIP04_ENCRYPT,
    SignerType.NIP44_ENCRYPT,
    SignerType.NIP04_DECRYPT,
    SignerType.NIP44_DECRYPT,
    SignerType.NIP44_V3_ENCRYPT,
    SignerType.NIP44_V3_DECRYPT,
    SignerType.DECRYPT_ZAP_EVENT,
)

val encryptSignerTypes = setOf(
    SignerType.NIP04_ENCRYPT,
    SignerType.NIP44_ENCRYPT,
    SignerType.NIP44_V3_ENCRYPT,
)

val decryptSignerTypes = encryptDecryptSignerTypes - encryptSignerTypes

val encryptDecryptHistoryTypeNames: Set<String> = encryptDecryptSignerTypes.mapTo(mutableSetOf()) { it.name }

fun permissionTypeFromContent(content: String, isEncrypt: Boolean, signerType: SignerType): String = when {
    signerType == SignerType.DECRYPT_ZAP_EVENT -> "DECRYPT_ZAP_EVENT"
    content.startsWith("{") -> if (isEncrypt) "ENCRYPT_EVENT" else "DECRYPT_EVENT"
    content.startsWith("[") -> if (isEncrypt) "ENCRYPT_TAG_ARRAY" else "DECRYPT_TAG_ARRAY"
    else -> if (isEncrypt) "ENCRYPT_CLEAR_TEXT" else "DECRYPT_CLEAR_TEXT"
}
