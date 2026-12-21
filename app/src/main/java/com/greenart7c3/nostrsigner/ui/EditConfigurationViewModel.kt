package com.greenart7c3.nostrsigner.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.service.BunkerRequestUtils
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppConfiguration(
    val key: String,
    val name: String,
    val closeApplication: Boolean,
    val relays: List<NormalizedRelayUrl>,
    val showRelays: Boolean,
    val isConnected: Boolean = false,
    val notifyOnAutoSign: Boolean = true,
)

class EditConfigurationViewModel(
    private val appContext: Context,
    private val accountRepository: AccountRepository,
    private val relayClient: RelayClient,
) : ViewModel() {
    private var application: ApplicationWithPermissions? = null

    private val _configuration = MutableStateFlow<AppConfiguration?>(null)
    val configuration: StateFlow<AppConfiguration?> = _configuration.asStateFlow()

    suspend fun load(npub: String, key: String): AppConfiguration? {
        val loaded = withContext(Dispatchers.IO) { accountRepository.daos(npub).applicationDao.getByKey(key) }
        application = loaded
        val config = loaded?.application?.let {
            AppConfiguration(it.key, it.name, it.closeApplication, it.relays, it.shouldShowRelays(), it.isConnected, it.notifyOnAutoSign)
        }
        _configuration.value = config
        return config
    }

    fun update(
        npub: String,
        name: String,
        relays: List<NormalizedRelayUrl>,
        closeApplication: Boolean,
        notifyOnAutoSign: Boolean = true,
        onEmptyRelays: () -> Unit = {},
        onDone: () -> Unit,
    ) {
        val it = application ?: return
        if (it.application.shouldShowRelays() && relays.isEmpty()) {
            onEmptyRelays()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val localApplicationData = it.application.copy(
                name = name,
                relays = relays,
                closeApplication = closeApplication,
                notifyOnAutoSign = notifyOnAutoSign,
            )
            accountRepository.daos(npub).applicationWriteDao.delete(it.application)
            accountRepository.daos(npub).permissionWriteDao.insertApplicationWithPermissions(ApplicationWithPermissions(localApplicationData, it.permissions))
            rebuildFiltersBeforeLeavingClearsThisScope()
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    fun resetBunker(npub: String, onDone: () -> Unit) {
        val it = application ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val newSecret = UUID.randomUUID().toString()
            val resetApp = it.application.copy(
                key = newSecret,
                isConnected = false,
                secret = newSecret,
                useSecret = true,
                localKey = generateBunkerPrivKey(),
            )
            val daos = accountRepository.daos(npub)
            dropQueuedRequestsSoStaleCardsCannotResurrect(it.application.key)
            daos.permissionWriteDao.deletePermissions(it.application.key)
            daos.applicationWriteDao.delete(it.application)
            accountRepository.getHistoryDatabase(npub).dao().deleteHistory(it.application.key)
            daos.permissionWriteDao.insertApplicationWithPermissions(ApplicationWithPermissions(resetApp, it.permissions))
            rebuildFiltersBeforeLeavingClearsThisScope()
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    fun delete(npub: String, onDone: () -> Unit) {
        val it = application ?: return
        viewModelScope.launch(Dispatchers.IO) {
            dropQueuedRequestsSoStaleCardsCannotResurrect(it.application.key)
            accountRepository.daos(npub).applicationWriteDao.delete(it.application)
            accountRepository.getHistoryDatabase(npub).dao().deleteHistory(it.application.key)
            rebuildFiltersBeforeLeavingClearsThisScope()
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    private suspend fun rebuildFiltersBeforeLeavingClearsThisScope() {
        relayClient.checkForNewRelaysAndUpdateAllFilters()
    }

    private fun dropQueuedRequestsSoStaleCardsCannotResurrect(connectionKey: String) {
        BunkerRequestUtils.removeAllForClient(appContext, connectionKey)
    }

    companion object {
        fun factory(appContext: Context, accountRepository: AccountRepository, relayClient: RelayClient): ViewModelProvider.Factory = viewModelFactory {
            initializer { EditConfigurationViewModel(appContext, accountRepository, relayClient) }
        }
    }
}
