package com.greenart7c3.nostrsigner

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.first

object DataStoreAccess {
    private val storeCache = ConcurrentHashMap<String, DataStore<Preferences>>()

    private fun getDataStore(context: Context, npub: String): DataStore<Preferences> = storeCache.computeIfAbsent(npub) {
        AmberLog.d(Amber.TAG, "Creating new DataStore for $npub on ${Thread.currentThread().name}")

        PreferenceDataStoreFactory.create(
            produceFile = {
                context.applicationContext
                    .preferencesDataStoreFile("secure_datastore_$npub")
            },
        )
    }

    @Volatile
    private var appDataStore: DataStore<Preferences>? = null

    private fun getAppDataStore(context: Context): DataStore<Preferences> = appDataStore ?: synchronized(this) {
        appDataStore ?: PreferenceDataStoreFactory.create(
            produceFile = {
                context.applicationContext.preferencesDataStoreFile("app_datastore")
            },
        ).also { appDataStore = it }
    }

    val NOSTR_PRIVKEY = stringPreferencesKey("nostr_privkey")
    val SEED_WORDS = stringPreferencesKey("seed_words")
    val PIN = stringPreferencesKey("pin")

    suspend fun saveEncryptedKey(context: Context, npub: String, key: Preferences.Key<String>, value: String) {
        val encrypted = SecureCryptoHelper.encrypt(value)
        getDataStore(context, npub).edit { prefs ->
            prefs[key] = encrypted
        }
    }

    suspend fun getEncryptedKey(context: Context, npub: String, key: Preferences.Key<String>): String {
        val prefs = getDataStore(context, npub).data
            .first()
        if (prefs.asMap().keys.isEmpty()) {
            throw FailedMigrationException("Datastore is empty")
        }

        val encrypted = prefs[key] ?: throw FailedMigrationException("Private key not found in Datastore")
        return SecureCryptoHelper.decrypt(encrypted)
    }

    suspend fun getEncryptedRaw(context: Context, npub: String, key: Preferences.Key<String>): String? {
        val prefs = getDataStore(context, npub).data.first()
        if (prefs.asMap().keys.isEmpty()) return null
        return prefs[key]
    }

    suspend fun replaceEncryptedRaw(context: Context, npub: String, key: Preferences.Key<String>, expected: String, encryptedValue: String): Boolean {
        var replaced = false
        getDataStore(context, npub).edit { prefs ->
            replaced = prefs[key] == expected
            if (replaced) prefs[key] = encryptedValue
        }
        return replaced
    }

    suspend fun clearCacheForNpub(context: Context, npub: String) {
        getDataStore(context, npub).edit { prefs ->
            prefs.clear()
        }
    }

    suspend fun savePin(context: Context, pin: String?) {
        getAppDataStore(context).edit { prefs ->
            if (pin == null) {
                prefs.remove(PIN)
            } else {
                prefs[PIN] = SecureCryptoHelper.encrypt(pin)
            }
        }
    }

    suspend fun loadPin(context: Context): String? {
        val prefs = getAppDataStore(context).data.first()
        val encrypted = prefs[PIN] ?: return null
        return SecureCryptoHelper.decrypt(encrypted)
    }

    suspend fun getPinRaw(context: Context): String? {
        val prefs = getAppDataStore(context).data.first()
        return prefs[PIN]
    }

    suspend fun replacePinRaw(context: Context, expected: String, encryptedValue: String): Boolean {
        var replaced = false
        getAppDataStore(context).edit { prefs ->
            replaced = prefs[PIN] == expected
            if (replaced) prefs[PIN] = encryptedValue
        }
        return replaced
    }
}
