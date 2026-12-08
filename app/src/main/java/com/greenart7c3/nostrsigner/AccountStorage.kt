package com.greenart7c3.nostrsigner

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.edit
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.AppDatabase
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.utils.cache.LargeCache
import java.io.File
import java.security.InvalidKeyException
import java.security.KeyStoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

object AccountStorage {
    private val accountCache = LargeCache<String, Account>()

    private lateinit var accountRepository: AccountRepository
    private lateinit var appScope: CoroutineScope

    fun install(accountRepository: AccountRepository, appScope: CoroutineScope) {
        this.accountRepository = accountRepository
        this.appScope = appScope
    }

    suspend fun save(
        context: Context,
        account: Account,
        pubKey: String?,
        privKey: String?,
        seedWords: String?,
    ) {
        privKey?.let {
            DataStoreAccess.saveEncryptedKey(context, account.npub, DataStoreAccess.NOSTR_PRIVKEY, it)
        }
        seedWords?.let {
            DataStoreAccess.saveEncryptedKey(context, account.npub, DataStoreAccess.SEED_WORDS, it)
        }
        accountPreferences(context, account.npub).edit {
            pubKey?.let { putString(AccountPrefKeys.NOSTR_PUBKEY.key, it) }
            putString(AccountPrefKeys.ACCOUNT_NAME.key, account.name.value)
            putString(AccountPrefKeys.PROFILE_URL.key, account.picture.value)
            putInt(AccountPrefKeys.SIGN_POLICY.key, account.signPolicy)
            putBoolean(AccountPrefKeys.DID_BACKUP.key, account.didBackup)
            account.proxy?.let { proxy ->
                putString(AccountPrefKeys.PROXY_REMOTE_PUBKEY.key, proxy.remotePubkey)
                putString(AccountPrefKeys.PROXY_REMOTE_SIGNER_PUBKEY.key, proxy.remoteSignerPubkey)
                putString(AccountPrefKeys.PROXY_RELAYS.key, proxy.relays.joinToString(separator = ",") { it.url })
                putString(AccountPrefKeys.PROXY_BUNKER_NAME.key, proxy.bunkerName)
            } ?: run {
                remove(AccountPrefKeys.PROXY_REMOTE_PUBKEY.key)
                remove(AccountPrefKeys.PROXY_REMOTE_SIGNER_PUBKEY.key)
                remove(AccountPrefKeys.PROXY_RELAYS.key)
                remove(AccountPrefKeys.PROXY_BUNKER_NAME.key)
            }
        }
        accountCache.put(account.npub, account)
    }

    suspend fun login(
        context: Context,
        account: Account,
        pubKey: String?,
        privKey: String?,
        seedWords: String?,
    ) {
        save(context, account, pubKey, privKey, seedWords)
        SavedAccounts.select(context, account.npub)
    }

    @SuppressLint("ApplySharedPref")
    suspend fun logout(npub: String, context: Context): Boolean {
        accountCache.get(npub)?.signer?.keyPair?.privKey?.fill(0)
        accountCache.remove(npub)
        accountRepository.closeDatabasesFor(npub)
        deleteAccountDatabases(context, npub)
        accountPreferences(context, npub).edit(commit = true) { clear() }
        SavedAccounts.remove(context, npub)
        SavedAccounts.setFavorite(context, npub, false)
        deleteUserPreferenceFile(context, npub)
        deleteUserDataStoreFile(context, npub)

        if (SavedAccounts.list(context).isEmpty()) {
            appPreferences(context).edit(commit = true) { clear() }
            return true
        } else if (SavedAccounts.current(context) == npub) {
            SavedAccounts.switchTo(context, SavedAccounts.list(context).elementAt(0))
        }
        return false
    }

    private fun deleteAccountDatabases(context: Context, npub: String) {
        listOf(AppDatabase.fileName(npub), LogDatabase.fileName(npub), HistoryDatabase.fileName(npub)).forEach { name ->
            if (!context.deleteDatabase(name) && context.getDatabasePath(name).exists()) {
                AmberLog.e(Amber.TAG, "Could not delete database $name at logout")
            }
        }
    }

    private fun deleteUserPreferenceFile(context: Context, npub: String) {
        val prefsDir = File("${context.filesDir.parent}/shared_prefs/")
        prefsDir.list()?.forEach {
            if (it.contains(npub)) {
                try {
                    val result = File(prefsDir, it).delete()
                    AmberLog.d(Amber.TAG, "deleted $it: $result")
                } catch (e: Exception) {
                    AmberLog.d(Amber.TAG, "failed to delete $it", e)
                }
            }
        }
    }

    private suspend fun deleteUserDataStoreFile(context: Context, npub: String) {
        DataStoreAccess.clearCacheForNpub(context, npub)
    }

    fun cached(): List<Account> = accountCache.values().toList()

    suspend fun all(context: Context): List<Account> = SavedAccounts.all(context).mapNotNull { load(context, it.npub) }

    @Suppress("RunBlocking")
    fun loadSync(context: Context, npub: String? = null): Account? {
        val targetNpub = npub ?: SavedAccounts.current(context) ?: return null
        accountCache.get(targetNpub)?.let { return it }
        if (!SavedAccounts.contains(context, targetNpub)) return null
        return runBlocking { load(context, targetNpub) }
    }

    fun setName(
        context: Context,
        npub: String,
        value: String,
    ) {
        accountPreferences(context, npub).edit { putString(AccountPrefKeys.ACCOUNT_NAME.key, value) }
        accountCache.get(npub)?.name?.tryEmit(value)
    }

    fun getName(context: Context, npub: String): String = accountPreferences(context, npub).getString(AccountPrefKeys.ACCOUNT_NAME.key, "") ?: ""

    internal fun invalidateCaches() {
        SavedAccounts.invalidate()
        accountCache.clear()
    }

    suspend fun load(context: Context, npub: String? = null): Account? {
        val target = npub ?: SavedAccounts.current(context) ?: return null
        accountCache.get(target)?.let { return it }
        if (!SavedAccounts.contains(context, target)) return null
        return decrypt(context, target)?.also { account ->
            accountCache.put(target, account)
            if (target in accountRepository.keystoreFailedAccounts.value) {
                accountRepository.keystoreFailedAccounts.value -= target
            }
        }
    }

    private suspend fun decrypt(context: Context, npub: String): Account? {
        val privKey = decryptPrivateKey(context, npub) ?: return null
        val prefs = accountPreferences(context, npub)
        val saveIsIncomplete = prefs.getString(AccountPrefKeys.NOSTR_PUBKEY.key, null) == null
        if (saveIsIncomplete) return null
        val proxyRemote = prefs.getString(AccountPrefKeys.PROXY_REMOTE_PUBKEY.key, null)
        val proxy = if (!proxyRemote.isNullOrBlank()) {
            val relayCsv = prefs.getString(AccountPrefKeys.PROXY_RELAYS.key, "") ?: ""
            val relays = relayCsv.split(",")
                .mapNotNull { it.trim().takeIf(String::isNotEmpty) }
                .mapNotNull { normalizeAsciiRelayUrlOrNull(it) }
            ProxyAccountMetadata(
                remotePubkey = proxyRemote,
                relays = relays,
                bunkerName = prefs.getString(AccountPrefKeys.PROXY_BUNKER_NAME.key, "") ?: "",
                remoteSignerPubkey = prefs.getString(AccountPrefKeys.PROXY_REMOTE_SIGNER_PUBKEY.key, null)
                    ?.takeIf { it.isNotBlank() } ?: proxyRemote,
            )
        } else {
            null
        }
        return Account(
            signer = NostrSignerInternal(KeyPair(privKey.hexToByteArray())),
            name = MutableStateFlow(prefs.getString(AccountPrefKeys.ACCOUNT_NAME.key, "") ?: ""),
            picture = MutableStateFlow(prefs.getString(AccountPrefKeys.PROFILE_URL.key, "") ?: ""),
            signPolicy = prefs.getInt(AccountPrefKeys.SIGN_POLICY.key, 1),
            didBackup = prefs.getBoolean(AccountPrefKeys.DID_BACKUP.key, true),
            scope = appScope,
            appContext = context.applicationContext,
            proxy = proxy,
        )
    }

    private suspend fun decryptPrivateKey(context: Context, npub: String): String? = try {
        DataStoreAccess.getEncryptedKey(context, npub, DataStoreAccess.NOSTR_PRIVKEY)
    } catch (e: InvalidKeyException) {
        keyFailure(context, npub, "AndroidKeyStore key for $npub is broken (device KeyMint may not support key upgrade). Account skipped.", e)
    } catch (e: KeyStoreException) {
        keyFailure(context, npub, "KeyStore operation failed for $npub. Account skipped.", e)
    }

    private fun keyFailure(context: Context, npub: String, message: String, e: Exception): String? {
        if (KeystorePolicy.isLockedOut(context)) {
            AmberLog.d(Amber.TAG, "Device locked: account $npub loads after unlock")
            return null
        }
        AmberLog.e(Amber.TAG, message, e)
        accountRepository.keystoreFailedAccounts.value = (accountRepository.keystoreFailedAccounts.value + npub).distinct()
        return null
    }
}
