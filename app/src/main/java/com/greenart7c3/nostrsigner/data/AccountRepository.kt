package com.greenart7c3.nostrsigner.data

import com.greenart7c3.nostrsigner.database.AppDatabase
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.models.Account
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import kotlinx.coroutines.flow.MutableStateFlow

interface AccountRepository {
    fun getDatabase(npub: String): AppDatabase

    fun daos(npub: String): ApplicationDaos

    fun getLogDatabase(npub: String): LogDatabase

    fun getHistoryDatabase(npub: String): HistoryDatabase

    fun closeDatabasesFor(npub: String)

    fun getSavedRelays(account: Account): Set<NormalizedRelayUrl>

    fun clearMemoryCaches() = Unit

    val keystoreFailedAccounts: MutableStateFlow<List<String>>
}
