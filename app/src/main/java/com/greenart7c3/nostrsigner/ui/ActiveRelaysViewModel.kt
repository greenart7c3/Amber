package com.greenart7c3.nostrsigner.ui

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.service.toShortenHex
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

@Immutable
data class ActiveRelayOwner(
    val accountNpub: String,
    val accountLabel: String,
    val appKey: String?,
    val appName: String,
    val isProxy: Boolean,
)

@Immutable
data class ActiveRelayItem(
    val relay: NormalizedRelayUrl,
    val owners: List<ActiveRelayOwner>,
)

@Immutable
data class ActiveRelaysUiState(
    val defaultRelays: List<ActiveRelayItem> = emptyList(),
    val connectionRelays: List<ActiveRelayItem> = emptyList(),
    val hasMultipleAccounts: Boolean = false,
)

class ActiveRelaysViewModel(
    private val appContext: Context,
    private val accountRepository: AccountRepository,
    private val accountsProvider: suspend () -> List<Account> = { AccountStorage.all(appContext) },
) : ViewModel() {
    private val _uiState = MutableStateFlow(ActiveRelaysUiState())
    val uiState: StateFlow<ActiveRelaysUiState> = _uiState.asStateFlow()

    suspend fun load(settingsStore: SettingsStore) {
        val loaded = withContext(Dispatchers.IO) {
            buildUiState(accountsProvider(), settingsStore.settings.defaultRelays)
        }
        _uiState.value = loaded
    }

    private suspend fun buildUiState(
        accounts: List<Account>,
        defaultRelays: List<NormalizedRelayUrl>,
    ): ActiveRelaysUiState {
        val ownersByRelay = linkedMapOf<NormalizedRelayUrl, MutableSet<ActiveRelayOwner>>()

        accounts.forEach { account ->
            val accountLabel = account.name.value.ifBlank { account.npub.toShortenHex() }
            collectApplicationOwners(account, accountLabel, ownersByRelay)
            collectProxyOwners(account, accountLabel, ownersByRelay)
        }

        val distinctDefaults = defaultRelays.distinct()
        val defaultSet = distinctDefaults.toSet()
        val defaultItems = distinctDefaults.map { relay ->
            ActiveRelayItem(relay, ownersByRelay[relay]?.toList().orEmpty())
        }
        val connectionItems = ownersByRelay.entries
            .filterNot { it.key in defaultSet }
            .sortedBy { it.key.url }
            .map { (relay, owners) -> ActiveRelayItem(relay, owners.toList()) }

        return ActiveRelaysUiState(
            defaultRelays = defaultItems,
            connectionRelays = connectionItems,
            hasMultipleAccounts = accounts.size > 1,
        )
    }

    private suspend fun collectApplicationOwners(
        account: Account,
        accountLabel: String,
        ownersByRelay: MutableMap<NormalizedRelayUrl, MutableSet<ActiveRelayOwner>>,
    ) {
        val applications = accountRepository.daos(account.npub).applicationDao
            .getAll(account.hexKey)
            .filterNot { it.isExpired() }

        applications.forEach { app ->
            val appRelays = when {
                app.relays.isNotEmpty() -> app.relays
                app.localKey.isNotEmpty() -> accountRepository.getSavedRelays(account)
                else -> emptyList()
            }
            if (appRelays.isEmpty()) return@forEach
            val owner = ActiveRelayOwner(
                accountNpub = account.npub,
                accountLabel = accountLabel,
                appKey = app.key,
                appName = app.name.ifBlank { app.key.toShortenHex() },
                isProxy = false,
            )
            appRelays.forEach { relay ->
                ownersByRelay.getOrPut(relay) { linkedSetOf() }.add(owner)
            }
        }
    }

    private fun collectProxyOwners(
        account: Account,
        accountLabel: String,
        ownersByRelay: MutableMap<NormalizedRelayUrl, MutableSet<ActiveRelayOwner>>,
    ) {
        val proxy = account.proxy ?: return
        val owner = ActiveRelayOwner(
            accountNpub = account.npub,
            accountLabel = accountLabel,
            appKey = null,
            appName = proxy.bunkerName.ifBlank { accountLabel },
            isProxy = true,
        )
        proxy.relays.forEach { relay ->
            ownersByRelay.getOrPut(relay) { linkedSetOf() }.add(owner)
        }
    }

    companion object {
        fun factory(appContext: Context, accountRepository: AccountRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ActiveRelaysViewModel(appContext, accountRepository) }
        }
    }
}
