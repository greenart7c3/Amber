package com.greenart7c3.nostrsigner.database

import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.SecureCryptoHelper

private fun String.encryptField(): String = if (this.isEmpty()) this else SecureCryptoHelper.encryptBlocking(this)

private fun String.decryptFieldOrKeepCiphertext(): String {
    if (this.isEmpty()) return this
    return try {
        SecureCryptoHelper.decryptBlocking(this)
    } catch (e: Exception) {
        AmberLog.w(Amber.TAG, "ApplicationEntityCrypto: failed to decrypt field", e)
        this
    }
}

fun ApplicationEntity.encryptForStorage(): ApplicationEntity = copy(
    secret = secret.encryptField(),
    localKey = localKey.encryptField(),
)

fun ApplicationEntity.decryptFromStorage(): ApplicationEntity = copy(
    secret = secret.decryptFieldOrKeepCiphertext(),
    localKey = localKey.decryptFieldOrKeepCiphertext(),
)

fun ApplicationWithPermissions.decryptFromStorage(): ApplicationWithPermissions = copy(application = application.decryptFromStorage())
