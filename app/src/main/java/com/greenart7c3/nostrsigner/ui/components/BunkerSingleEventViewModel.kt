package com.greenart7c3.nostrsigner.ui.components

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.nip46SignerType
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.service.BunkerResponder
import com.greenart7c3.nostrsigner.service.bunkerPermission
import com.greenart7c3.nostrsigner.service.isRemembered
import com.greenart7c3.nostrsigner.service.toShortenHex
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class BunkerSingleRequest(
    val bunkerRequest: AmberBunkerRequest,
    val account: Account,
    val application: ApplicationWithPermissions?,
) {
    val key: String get() = bunkerRequest.localKey
    val type: SignerType get() = nip46SignerType(bunkerRequest.request.method)

    val appName: String get() = sanitizeAppName(application?.application?.name ?: bunkerRequest.name).ifBlank { key.toShortenHex() }

    val appIcon: String get() = (application?.application?.icon ?: "").ifBlank { bunkerRequest.clientMetadata?.image ?: "" }

    val closeApplication: Boolean get() = application?.application?.closeApplication ?: bunkerRequest.closeApplication

    fun decision(relayUrl: String? = null): Boolean? = bunkerPermission(application, key, bunkerRequest, relayUrl)?.activeDecision(TimeUtils.now())

    fun nip44v3Decision(): Boolean? = isRemembered(application?.application?.signPolicy, bunkerPermission(application, key, bunkerRequest))
}

data class LoadedApplication(val request: AmberBunkerRequest, val application: ApplicationWithPermissions?)

data class ConnectApproval(
    val permissions: List<Permission>?,
    val signPolicy: Int,
    val closeApplication: Boolean?,
    val rememberType: RememberType,
    val deleteAfter: Long?,
    val account: Account,
)

data class ReplaceConnectionPrompt(
    val request: BunkerSingleRequest,
    val approval: ConnectApproval,
    val existingKey: String,
    val existingName: String,
    val canCreateNew: Boolean,
)

class BunkerSingleEventViewModel(
    private val accountRepository: AccountRepository,
    private val bunkerResponder: BunkerResponder,
    private val appScope: CoroutineScope,
) : ViewModel() {
    private val _loaded = MutableStateFlow<LoadedApplication?>(null)
    val loaded: StateFlow<LoadedApplication?> = _loaded.asStateFlow()

    private val _replacePrompt = MutableStateFlow<ReplaceConnectionPrompt?>(null)
    val replacePrompt: StateFlow<ReplaceConnectionPrompt?> = _replacePrompt.asStateFlow()

    fun load(bunkerRequest: AmberBunkerRequest, npub: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val dao = accountRepository.daos(npub).applicationDao
            val secret = (bunkerRequest.request as? BunkerRequestConnect)?.secret
            val application = if (!secret.isNullOrBlank()) dao.getBySecret(secret) else dao.getByKey(bunkerRequest.localKey)
            _loaded.value = LoadedApplication(bunkerRequest, application)
        }
    }

    suspend fun connectionName(npub: String, secret: String): String? = withContext(Dispatchers.IO) {
        accountRepository.daos(npub).applicationDao.getBySecret(secret)?.application?.name
    }

    fun approveConnect(request: BunkerSingleRequest, approval: ConnectApproval, onLoading: (Boolean) -> Unit) {
        appScope.launch {
            val existing = connectionToReplace(accountRepository.daos(approval.account.npub).applicationDao, request.bunkerRequest, request.key)
            if (existing == null) {
                sendConnect(request, approval, oldKey = "", onLoading)
            } else {
                val app = existing.app.application
                _replacePrompt.value = ReplaceConnectionPrompt(
                    request = request,
                    approval = approval,
                    existingKey = app.key,
                    existingName = sanitizeAppName(app.name).ifBlank { app.key.toShortenHex() },
                    canCreateNew = existing.canCreateNew,
                )
            }
        }
    }

    fun replaceConnection(onLoading: (Boolean) -> Unit) {
        _replacePrompt.value?.let { sendConnect(it.request, it.approval, oldKey = it.existingKey, onLoading) }
        _replacePrompt.value = null
    }

    fun createNewConnection(onLoading: (Boolean) -> Unit) {
        _replacePrompt.value?.let { sendConnect(it.request, it.approval, oldKey = "", onLoading) }
        _replacePrompt.value = null
    }

    fun dismissReplacePrompt() {
        _replacePrompt.value = null
    }

    private fun sendConnect(request: BunkerSingleRequest, approval: ConnectApproval, oldKey: String, onLoading: (Boolean) -> Unit) {
        bunkerResponder.sendResult(
            oldKey = oldKey,
            account = approval.account,
            key = request.key,
            response = request.bunkerRequest.nostrConnectSecret.ifBlank { "ack" },
            bunkerRequest = request.bunkerRequest,
            kind = null,
            onLoading = onLoading,
            permissions = approval.permissions?.map { Permission(it.type.trim(), it.kind, it.checked) },
            appName = request.appName,
            signPolicy = approval.signPolicy,
            shouldCloseApplication = approval.closeApplication,
            rememberType = approval.rememberType,
            deleteAfter = approval.deleteAfter,
        )
    }

    companion object {
        fun factory(
            accountRepository: AccountRepository,
            bunkerResponder: BunkerResponder,
            appScope: CoroutineScope,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { BunkerSingleEventViewModel(accountRepository, bunkerResponder, appScope) }
        }
    }
}

internal data class ExistingConnection(
    val app: ApplicationWithPermissions,
    val canCreateNew: Boolean,
)

internal suspend fun connectionToReplace(
    dao: ApplicationDao,
    bunkerRequest: AmberBunkerRequest,
    key: String,
): ExistingConnection? {
    if (bunkerRequest.isNostrConnectUri) {
        dao.getByKey(key)?.let { return ExistingConnection(it, canCreateNew = false) }
    }
    val sameName = bunkerRequest.name.takeIf { it.isNotBlank() }?.let { dao.getByName(it) } ?: return null
    return ExistingConnection(sameName, canCreateNew = true)
}
