package com.greenart7c3.nostrsigner

import android.content.Context
import androidx.core.content.edit
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl

internal enum class AccountPrefKeys(val key: String) {
    NOSTR_PUBKEY("nostr_pubkey"),
    ACCOUNT_NAME("account_name"),
    SIGN_POLICY("default_sign_policy"),
    PROFILE_URL("profile_url"),
    LAST_METADATA_UPDATE("last_metadata_update"),
    METADATA_CREATED_AT("metadata_created_at"),
    LAST_CHECK("last_check"),
    USER_RELAYS("user_relays"),
    USER_RELAYS_CREATED_AT("user_relays_created_at"),
    DID_BACKUP("did_backup"),
    BACKUP_APPLICATIONS("backup_applications"),
    PROXY_REMOTE_PUBKEY("proxy_remote_pubkey"),
    PROXY_REMOTE_SIGNER_PUBKEY("proxy_remote_signer_pubkey"),
    PROXY_RELAYS("proxy_relays"),
    PROXY_BUNKER_NAME("proxy_bunker_name"),
}

object AccountPreferences {
    fun getBackupApplications(context: Context, npub: String): Boolean = accountPreferences(context, npub).getBoolean(AccountPrefKeys.BACKUP_APPLICATIONS.key, false)

    fun setBackupApplications(context: Context, npub: String, enabled: Boolean) {
        accountPreferences(context, npub).edit { putBoolean(AccountPrefKeys.BACKUP_APPLICATIONS.key, enabled) }
    }

    fun getLastCheck(context: Context, npub: String): Long = accountPreferences(context, npub).getLong(AccountPrefKeys.LAST_CHECK.key, 0)

    fun setLastCheck(context: Context, npub: String, time: Long) {
        accountPreferences(context, npub).edit { putLong(AccountPrefKeys.LAST_CHECK.key, time) }
    }

    fun getUserRelays(context: Context, npub: String): List<NormalizedRelayUrl> = accountPreferences(context, npub).getStringSet(AccountPrefKeys.USER_RELAYS.key, null)?.mapNotNull {
        normalizeAsciiRelayUrlOrNull(it)
    } ?: emptyList()

    fun getUserRelaysCreatedAt(context: Context, npub: String): Long = accountPreferences(context, npub).getLong(AccountPrefKeys.USER_RELAYS_CREATED_AT.key, 0)

    fun setUserRelays(context: Context, npub: String, relays: List<NormalizedRelayUrl>, createdAt: Long) {
        accountPreferences(context, npub).edit {
            putStringSet(AccountPrefKeys.USER_RELAYS.key, relays.map { it.url }.toSet())
            putLong(AccountPrefKeys.USER_RELAYS_CREATED_AT.key, createdAt)
        }
    }

    fun getLastMetadataUpdate(context: Context, npub: String): Long = accountPreferences(context, npub).getLong(AccountPrefKeys.LAST_METADATA_UPDATE.key, 0)

    fun setLastMetadataUpdate(context: Context, npub: String, time: Long) {
        accountPreferences(context, npub).edit { putLong(AccountPrefKeys.LAST_METADATA_UPDATE.key, time) }
    }

    fun getMetadataCreatedAt(context: Context, npub: String): Long = accountPreferences(context, npub).getLong(AccountPrefKeys.METADATA_CREATED_AT.key, 0)

    fun setMetadataCreatedAt(context: Context, npub: String, createdAt: Long) {
        accountPreferences(context, npub).edit { putLong(AccountPrefKeys.METADATA_CREATED_AT.key, createdAt) }
    }
}

fun hasProxyRelays(context: Context, npub: String): Boolean {
    val prefs = accountPreferences(context, npub)
    val remotePubkey = prefs.getString(AccountPrefKeys.PROXY_REMOTE_PUBKEY.key, null)
    if (remotePubkey.isNullOrBlank()) return false
    val relayCsv = prefs.getString(AccountPrefKeys.PROXY_RELAYS.key, "") ?: ""
    return relayCsv.split(",")
        .mapNotNull { it.trim().takeIf(String::isNotEmpty) }
        .any { normalizeAsciiRelayUrlOrNull(it) != null }
}

fun anyAccountBackupEnabled(context: Context): Boolean = SavedAccounts.all(context).any { AccountPreferences.getBackupApplications(context, it.npub) }
