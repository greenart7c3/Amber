package com.greenart7c3.nostrsigner.database

import android.app.Application
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.service.ApplicationNameCache
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

class AccountDatabases(
    private val application: Application,
    private val settingsStore: SettingsStore,
    private val scope: CoroutineScope,
) : AccountRepository {
    private val databases = ConcurrentHashMap<String, AppDatabase>()
    private val logDatabases = ConcurrentHashMap<String, LogDatabase>()
    private val historyDatabases = ConcurrentHashMap<String, HistoryDatabase>()
    private val cachingDaos = ConcurrentHashMap<String, ApplicationDaos>()

    override val keystoreFailedAccounts = MutableStateFlow<List<String>>(emptyList())

    override fun getDatabase(npub: String): AppDatabase = databases.computeIfAbsent(npub) {
        AppDatabase.getDatabase(application.applicationContext, npub)
    }

    override fun daos(npub: String): ApplicationDaos {
        cachingDaos[npub]?.let { return it }
        return cachingDaos.computeIfAbsent(npub) {
            ApplicationDaos.cached(ApplicationDaos.of(getDatabase(npub)))
        }
    }

    override fun getLogDatabase(npub: String): LogDatabase = logDatabases.computeIfAbsent(npub) {
        LogDatabase.getDatabase(application.applicationContext, npub, settingsStore).also { LogRetentionManager.watch(application, scope, npub, it) }
    }

    override fun getHistoryDatabase(npub: String): HistoryDatabase = historyDatabases.computeIfAbsent(npub) {
        HistoryDatabase.getDatabase(application.applicationContext, npub, settingsStore, this).also { LogRetentionManager.watch(application, scope, npub, it) }
    }

    override fun closeDatabasesFor(npub: String) {
        databases.remove(npub)?.runCatching { close() }
        logDatabases.remove(npub)?.runCatching { close() }
        historyDatabases.remove(npub)?.runCatching { close() }
        cachingDaos.remove(npub)
        ApplicationNameCache.clearForAccount(npub)
    }

    override fun getSavedRelays(account: Account): Set<NormalizedRelayUrl> = buildSet {
        getDatabase(account.npub).applicationListDao().getAllRelayLists().forEach { addAll(it.relays) }
    }

    override fun clearMemoryCaches() {
        cachingDaos.values.forEach { it.clearMemoryCaches() }
    }
}
