package com.greenart7c3.nostrsigner.database

import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.SecureCryptoHelper

private data class DecryptedField(val value: String, val decrypted: Boolean)

internal data class DecryptedApplicationWithPermissions(
    val value: ApplicationWithPermissions,
    val complete: Boolean,
)

private fun String.encryptField(): String = if (this.isEmpty()) this else SecureCryptoHelper.encryptBlocking(this)

private fun String.decryptFieldTracked(): DecryptedField {
    if (this.isEmpty()) return DecryptedField(this, decrypted = true)
    return try {
        DecryptedField(SecureCryptoHelper.decryptBlocking(this), decrypted = true)
    } catch (e: Exception) {
        AmberLog.w(Amber.TAG, "ApplicationEntityCrypto: failed to decrypt field", e)
        DecryptedField(this, decrypted = false)
    }
}

fun ApplicationEntity.encryptForStorage(): ApplicationEntity = copy(
    secret = secret.encryptField(),
    localKey = localKey.encryptField(),
)

fun ApplicationEntity.decryptFromStorage(): ApplicationEntity = copy(
    secret = secret.decryptFieldTracked().value,
    localKey = localKey.decryptFieldTracked().value,
)

fun ApplicationWithPermissions.decryptFromStorage(): ApplicationWithPermissions = decryptFromStorageTracked().value

internal fun ApplicationWithPermissions.decryptFromStorageTracked(): DecryptedApplicationWithPermissions {
    val secret = application.secret.decryptFieldTracked()
    val localKey = application.localKey.decryptFieldTracked()
    return DecryptedApplicationWithPermissions(
        value = copy(application = application.copy(secret = secret.value, localKey = localKey.value)),
        complete = secret.decrypted && localKey.decrypted,
    )
}
