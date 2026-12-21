package com.greenart7c3.nostrsigner.ui

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.service.ApplicationBackup
import com.greenart7c3.nostrsigner.service.ApplicationBackupPayloads
import com.greenart7c3.nostrsigner.service.ApplicationBackupRestore
import com.greenart7c3.nostrsigner.service.RestoreResult
import com.greenart7c3.nostrsigner.service.TorManager
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip06KeyDerivation.Nip06
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PendingAccountRoute(
    val accountNpub: String,
    val route: String,
)

sealed interface RestorePromptState {
    data object Loading : RestorePromptState
    data class Found(val account: Account, val payload: BackupPayload, val createdAt: Long) : RestorePromptState
}

@Stable
class AccountStateViewModel(
    npub: String?,
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val accountRepository: AccountRepository,
    private val relayClient: RelayClient,
    private val appScope: CoroutineScope,
) : ViewModel() {
    private val _accountContent = MutableStateFlow<AccountState>(AccountState.Loading)
    val accountContent = _accountContent.asStateFlow()
    private val _pendingRoute = MutableStateFlow<PendingAccountRoute?>(null)
    val pendingRoute = _pendingRoute.asStateFlow()
    private var observerJob: Job? = null

    val restorePrompt: MutableStateFlow<RestorePromptState?> = MutableStateFlow(null)

    init {
        tryLoginExistingAccount(null, npub)
    }

    private fun tryLoginExistingAccount(
        route: String?,
        npub: String?,
        forceLogout: Boolean = false,
    ) {
        appScope.launch {
            var currentUser = npub ?: SavedAccounts.current(appContext)
            val allAccounts = SavedAccounts.all(appContext)
            if (currentUser != null && !SavedAccounts.contains(appContext, currentUser) && allAccounts.any { it.npub == currentUser }) {
                currentUser = SavedAccounts.current(appContext)
            }
            if (forceLogout) {
                currentUser = null
            }
            warmAccountCacheBeforeAnyUiState()
            AccountStorage.load(appContext, currentUser)?.let {
                startUI(it, route)
            }
            if (currentUser == null) {
                _accountContent.update { AccountState.LoggedOff }
            }
        }
    }

    private suspend fun warmAccountCacheBeforeAnyUiState() {
        AccountStorage.all(appContext)
    }

    private fun prepareLogoutOrSwitch() {
        observerJob?.cancel()
        _pendingRoute.value = null
        showLoadingSoTheLoginPageDoesNotFlash()
    }

    fun consumeRoute(accountNpub: String) {
        _pendingRoute.update { current ->
            if (current?.accountNpub == accountNpub) null else current
        }
    }

    private fun showLoadingSoTheLoginPageDoesNotFlash() {
        _accountContent.update { AccountState.Loading }
    }

    private suspend fun stopListeningForLoggedOutKey() {
        relayClient.checkForNewRelaysAndUpdateAllFilters()
    }

    fun logOff(npub: String) {
        prepareLogoutOrSwitch()
        appScope.launch {
            val shouldLogout = AccountStorage.logout(npub, appContext)
            stopListeningForLoggedOutKey()
            tryLoginExistingAccount(null, null, forceLogout = shouldLogout)
        }
    }

    fun switchUser(
        npub: String,
        route: String?,
    ) {
        prepareLogoutOrSwitch()
        SavedAccounts.switchTo(appContext, npub)
        tryLoginExistingAccount(route, npub)
    }

    suspend fun openFirstImportedAccount(restoredAppsNpubs: Set<String> = emptySet()) {
        val first = AccountStorage.all(appContext).firstOrNull() ?: return
        val account = AccountStorage.load(appContext, first.npub) ?: return
        startUI(account, null)
        if (first.npub !in restoredAppsNpubs) {
            maybeOfferRestore(account)
        }
    }

    suspend fun startUI(
        keyPair: KeyPair,
        route: String?,
        torMode: TorMode,
        proxyPort: Int,
        signPolicy: Int,
    ) {
        val account = Account(
            name = MutableStateFlow(""),
            picture = MutableStateFlow(""),
            signPolicy = signPolicy,
            didBackup = true,
            signer = NostrSignerInternal(keyPair),
            scope = appScope,
            appContext = appContext,
        )

        if (SavedAccounts.all(appContext).isEmpty()) {
            settingsStore.settings = settingsStore.settings.copy(
                torMode = torMode,
                proxyPort = proxyPort,
            )
            LocalPreferences.saveSettingsToEncryptedStorage(
                appContext,
                settingsStore.settings,
            )
            if (torMode == TorMode.BUILTIN) {
                TorManager.start(appContext, appScope)
            }
        }
        AccountStorage.login(appContext, account, keyPair.pubKey.toHexKey(), keyPair.privKey!!.toHexKey(), null)
        startUI(account, route)
        maybeOfferRestore(account)
    }

    suspend fun newKey(
        torMode: TorMode,
        proxyPort: Int,
        signPolicy: Int,
        seedWords: Set<String>,
        name: String,
    ) {
        val key = seedWords.joinToString(separator = " ") { it }
        val keyPair = KeyPair(privKey = Nip06().privateKeyFromMnemonic(key))
        val hexKey = keyPair.pubKey.toHexKey()
        val privKey = keyPair.privKey!!.toHexKey()
        val account = Account(
            name = MutableStateFlow(name),
            picture = MutableStateFlow(""),
            signPolicy = signPolicy,
            didBackup = false,
            signer = NostrSignerInternal(keyPair),
            scope = appScope,
            appContext = appContext,
        )
        if (SavedAccounts.all(appContext).isEmpty()) {
            settingsStore.settings = settingsStore.settings.copy(
                torMode = torMode,
                proxyPort = proxyPort,
            )
            LocalPreferences.saveSettingsToEncryptedStorage(
                appContext,
                settingsStore.settings,
            )
            if (torMode == TorMode.BUILTIN) {
                TorManager.start(appContext, appScope)
            }
            appScope.launch {
                relayClient.reconnect()
            }
        }
        AccountStorage.login(appContext, account, hexKey, privKey, key)
        startUI(account, null)
    }

    suspend fun startProxyUI(
        localKeyPair: KeyPair,
        remotePubkeyHex: String,
        remoteSignerPubkeyHex: String,
        relays: List<NormalizedRelayUrl>,
        bunkerName: String,
    ) {
        val targetNpub = remotePubkeyHex.hexToByteArray().toNpub()
        if (SavedAccounts.contains(appContext, targetNpub)) {
            val existing = AccountStorage.load(appContext, targetNpub)
            check(existing?.isProxy == true) { "An account with this key already exists locally" }
        }
        val proxyMetadata = ProxyAccountMetadata(
            remotePubkey = remotePubkeyHex,
            relays = relays,
            bunkerName = bunkerName,
            remoteSignerPubkey = remoteSignerPubkeyHex,
        )
        val account = Account(
            signer = NostrSignerInternal(localKeyPair),
            name = MutableStateFlow(bunkerName),
            picture = MutableStateFlow(""),
            signPolicy = 2,
            didBackup = true,
            scope = appScope,
            appContext = appContext,
            proxy = proxyMetadata,
        )
        AccountStorage.login(
            appContext,
            account,
            remotePubkeyHex,
            localKeyPair.privKey!!.toHexKey(),
            null,
        )
        startUI(account, null)
        appScope.launch {
            relayClient.checkForNewRelaysAndUpdateAllFilters()
        }
    }

    fun startUI(
        account: Account,
        route: String?,
    ) {
        _pendingRoute.value = route?.let { PendingAccountRoute(account.npub, it) }
        _accountContent.update { AccountState.LoggedIn(account) }

        observerJob?.cancel()
        observerJob = appScope.launch(Dispatchers.IO) {
            account.saveable.collect {
                AmberLog.d(Amber.TAG, "Account saved")
                AccountStorage.save(appContext, it.account, null, null, null)
            }
        }
    }

    fun maybeOfferRestore(account: Account) {
        if (BuildFlavorChecker.isOfflineFlavor() || account.isProxy) return

        appScope.launch {
            try {
                val dao = accountRepository.daos(account.npub).applicationDao
                if (dao.getAll(account.hexKey).isNotEmpty()) return@launch

                restorePrompt.value = RestorePromptState.Loading

                val relays = ApplicationBackup.resolveReadRelays(account, relayClient.client, settingsStore)
                val event = ApplicationBackup.fetchLatestBackupEvent(account, relays, relayClient.client)
                if (event == null) {
                    restorePrompt.value = null
                    return@launch
                }
                val payload = ApplicationBackupPayloads.decryptPayload(event, account)
                if (payload == null || payload.applications.isEmpty()) {
                    restorePrompt.value = null
                    return@launch
                }
                restorePrompt.value = RestorePromptState.Found(account, payload, event.createdAt)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                AmberLog.e(Amber.TAG, "maybeOfferRestore: failed", e)
                restorePrompt.value = null
            }
        }
    }

    fun acceptRestore(applications: List<BackupApplication>, onResult: (RestoreResult) -> Unit) {
        val current = restorePrompt.value as? RestorePromptState.Found ?: return
        appScope.launch {
            val result = ApplicationBackupRestore.restoreFromPayload(current.account.npub, current.payload.copy(applications = applications), accountRepository, relayClient)
            restorePrompt.value = null
            launch(Dispatchers.Main) { onResult(result) }
        }
    }

    fun dismissRestore() {
        restorePrompt.value = null
    }

    companion object {
        fun factory(
            npub: () -> String?,
            appContext: Context,
            settingsStore: SettingsStore,
            accountRepository: AccountRepository,
            relayClient: RelayClient,
            appScope: CoroutineScope,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { AccountStateViewModel(npub(), appContext, settingsStore, accountRepository, relayClient, appScope) }
        }
    }
}
