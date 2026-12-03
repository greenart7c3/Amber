package com.greenart7c3.nostrsigner

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.edit

object WebDavSettings {
    private const val URL = "webdav_url"
    private const val USERNAME = "webdav_username"
    private const val PASSWORD_ENCRYPTED = "webdav_password_encrypted"
    private const val FILENAME = "webdav_filename"

    fun url(context: Context): String = appPreferences(context).getString(URL, "") ?: ""

    fun username(context: Context): String = appPreferences(context).getString(USERNAME, "") ?: ""

    suspend fun password(context: Context): String {
        val encrypted = encryptedPassword(context)
        return if (encrypted.isBlank()) {
            ""
        } else {
            try {
                SecureCryptoHelper.decrypt(encrypted)
            } catch (_: Exception) {
                ""
            }
        }
    }

    fun encryptedPassword(context: Context): String = appPreferences(context).getString(PASSWORD_ENCRYPTED, "") ?: ""

    @Synchronized
    @SuppressLint("UseKtx")
    fun replaceEncryptedPassword(context: Context, expected: String, encryptedPassword: String): Boolean = encryptedPassword(context) == expected &&
        appPreferences(context).edit().putString(PASSWORD_ENCRYPTED, encryptedPassword).commit()

    suspend fun save(
        context: Context,
        url: String,
        username: String,
        password: String,
        fileName: String,
    ) {
        val encryptedPassword = if (password.isBlank()) "" else SecureCryptoHelper.encrypt(password)
        appPreferences(context).edit {
            putString(URL, url)
            putString(USERNAME, username)
            putString(PASSWORD_ENCRYPTED, encryptedPassword)
            putString(FILENAME, fileName)
        }
    }
}
