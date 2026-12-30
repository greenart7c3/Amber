package com.greenart7c3.nostrsigner.ui.components

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.nip44v3Kind
import com.greenart7c3.nostrsigner.common.nip46SignerType
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.HistoryEntity
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.service.AmberUtils
import com.greenart7c3.nostrsigner.service.ApplicationNameCache
import com.greenart7c3.nostrsigner.service.BunkerRequestUtils
import com.greenart7c3.nostrsigner.service.BunkerResponder
import com.greenart7c3.nostrsigner.service.MultiEventScreenIntents
import com.greenart7c3.nostrsigner.service.RelayUrlUtils
import com.greenart7c3.nostrsigner.service.cancelAlertingNotifications
import com.greenart7c3.nostrsigner.service.isBlockedByAuthWhitelist
import com.greenart7c3.nostrsigner.service.model.AmberEvent
import com.greenart7c3.nostrsigner.service.signRememberType
import com.greenart7c3.nostrsigner.service.toShortenHex
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestSign
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RequestAppKey(val account: String, val key: String)

data class AppRequestGroupKey(val app: RequestAppKey, val group: RequestGroupKey)

internal val AmberBunkerRequest.appKey: RequestAppKey get() = RequestAppKey(currentAccount, localKey)

internal fun AmberBunkerRequest.requestGroupKey() = requestGroupKey(
    type = nip46SignerType(request.method),
    eventKind = (request as? BunkerRequestSign)?.event?.kind,
    encryptedData = encryptedData,
    nip44v3Kind = request.nip44v3Kind(),
)

internal fun RequestAppKey.itemKey() = "$account:$key"

internal fun AppRequestGroupKey.itemKey() = "${app.itemKey()}:${group.type.name}:${group.payload?.name ?: ""}:${group.kind ?: ""}"

private const val RELAY_AUTH_KIND = 22242

@Stable
class BunkerGroupChoices {
    private val rememberTypes = mutableStateMapOf<AppRequestGroupKey, RememberType>()
    private val relayAuthScopes = mutableStateMapOf<AppRequestGroupKey, RelayAuthScope>()
    private val decryptScopes = mutableStateMapOf<AppRequestGroupKey, DecryptTypeScope>()

    fun rememberType(key: AppRequestGroupKey): RememberType = rememberTypes[key] ?: RememberType.NEVER

    fun setRememberType(key: AppRequestGroupKey, value: RememberType) {
        rememberTypes[key] = value
    }

    fun relayAuthScope(key: AppRequestGroupKey): RelayAuthScope = relayAuthScopes[key] ?: RelayAuthScope.SPECIFIC

    fun setRelayAuthScope(key: AppRequestGroupKey, value: RelayAuthScope) {
        relayAuthScopes[key] = value
    }

    fun decryptScope(key: AppRequestGroupKey): DecryptTypeScope = decryptScopes[key] ?: defaultDecryptTypeScope(key.group.type)

    fun setDecryptScope(key: AppRequestGroupKey, value: DecryptTypeScope) {
        decryptScopes[key] = value
    }
}

data class SavedAppInfo(val name: String?, val icon: String?)

class BunkerMultiEventViewModel(
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val accountRepository: AccountRepository,
    private val relayClient: RelayClient,
    private val bunkerResponder: BunkerResponder,
    private val appScope: CoroutineScope,
    private val account: Account,
) : ViewModel() {
    val choices = BunkerGroupChoices()
    private val seededKeys = mutableSetOf<String>()
    private val autoDeniedKeys = mutableSetOf<String>()

    fun initChoices(batchRequests: List<AmberBunkerRequest>) {
        MultiEventScreenIntents.rememberType = RememberType.NEVER
        seededKeys.clear()
        autoDeniedKeys.clear()
        setCheckedOnlyForThisBatch(batchRequests.associate { it.queueKey to !isBlocked(it) })
        batchRequests.forEach { seededKeys.add(it.queueKey) }
    }

    fun syncBatch(batchRequests: List<AmberBunkerRequest>) {
        val currentKeys = batchRequests.mapTo(mutableSetOf()) { it.queueKey }
        pruneRemovedKeys(currentKeys)
        if (batchRequests.isEmpty()) return
        if (seededKeys.isEmpty()) {
            initChoices(batchRequests)
            return
        }
        val newArrivals = batchRequests.filter { it.queueKey !in seededKeys }
        if (newArrivals.isNotEmpty()) {
            setCheckedOnlyForThisBatch(newArrivals.associate { it.queueKey to false })
            newArrivals.forEach {
                seededKeys.add(it.queueKey)
                autoDeniedKeys.add(it.queueKey)
            }
        }
    }

    fun setItemApproved(request: AmberBunkerRequest, approve: Boolean) {
        setGroupApproved(listOf(request), approve)
    }

    fun setGroupApproved(groupItems: List<AmberBunkerRequest>, approve: Boolean) {
        setCheckedOnlyForThisBatch(groupItems.associate { it.queueKey to (approve && !isBlocked(it)) })
        groupItems.forEach {
            seededKeys.add(it.queueKey)
            autoDeniedKeys.remove(it.queueKey)
        }
    }

    private fun pruneRemovedKeys(currentKeys: Set<String>) {
        val staleKeys = seededKeys.filter { it !in currentKeys }
        if (staleKeys.isEmpty()) return
        staleKeys.forEach { key ->
            seededKeys.remove(key)
            autoDeniedKeys.remove(key)
            MultiEventScreenIntents.checkedStates.remove(key)
        }
    }

    private fun clearBatchState(requests: List<AmberBunkerRequest>) {
        requests.forEach { request ->
            seededKeys.remove(request.queueKey)
            autoDeniedKeys.remove(request.queueKey)
            MultiEventScreenIntents.checkedStates.remove(request.queueKey)
        }
    }

    private fun setCheckedOnlyForThisBatch(decisionsByQueueKey: Map<String, Boolean>) {
        MultiEventScreenIntents.checkedStates.putAll(decisionsByQueueKey)
    }

    suspend fun savedApp(appKey: RequestAppKey): SavedAppInfo? = withContext(Dispatchers.IO) {
        val owner = if (appKey.account.isNotBlank()) AccountStorage.load(appContext, appKey.account) else account
        owner ?: return@withContext null
        val cacheKey = "${owner.npub.toShortenHex()}-${appKey.key}"
        val app = accountRepository.daos(owner.npub).applicationDao.getByKey(appKey.key)?.application
        val name = ApplicationNameCache[cacheKey]
            ?: app?.name?.let(::sanitizeAppName)?.ifBlank { null }?.also { ApplicationNameCache[cacheKey] = it }
        SavedAppInfo(name, app?.icon?.ifBlank { null })
    }

    fun confirm(batchRequests: List<AmberBunkerRequest>, activity: Activity?, onLoading: (Boolean) -> Unit) {
        val now = TimeUtils.now()
        val expired = BunkerRequestUtils.pruneExpired(appContext, now)
        if (expired.isNotEmpty()) clearBatchState(expired)
        val expiredFromBatch = batchRequests.filter { it.isExpired(now) }
        if (expiredFromBatch.isNotEmpty()) clearBatchState(expiredFromBatch)
        val confirmed = snapshotConfirmedBatch(batchRequests, now)
        if (confirmed.isEmpty()) {
            val anyExpired = expired.isNotEmpty() || expiredFromBatch.isNotEmpty()
            if (anyExpired && batchRequests.any { it.closeApplication } && BunkerRequestUtils.getBunkerRequests(now).isEmpty()) {
                finishActivity(activity, closeApp = true)
            }
            return
        }
        onLoading(true)
        val confirmedRequests = confirmed.map { it.request }
        dequeueOnlyThisBatchLeavingLaterConnectsPending(confirmedRequests)
        clearBatchState(confirmedRequests)
        appScope.launch(Dispatchers.IO) {
            try {
                relayClient.checkForNewRelaysAndUpdateAllFilters()
                val closeApp = confirmedRequests.any { it.closeApplication } && BunkerRequestUtils.getBunkerRequests().isEmpty()
                finishActivity(activity, closeApp)
                for (item in confirmed) {
                    confirmOne(item)
                }
            } finally {
                onLoading(false)
            }
        }
    }

    private fun snapshotConfirmedBatch(batchRequests: List<AmberBunkerRequest>, now: Long): List<ConfirmedBunkerItem> = batchRequests
        .filter { !it.isExpired(now) && it.queueKey in MultiEventScreenIntents.checkedStates }
        .map { request ->
            val blocked = isBlocked(request)
            val approved = !blocked && (MultiEventScreenIntents.checkedStates[request.queueKey] == true)
            ConfirmedBunkerItem(
                request = request,
                blocked = blocked,
                approved = approved,
                autoDenied = request.queueKey in autoDeniedKeys,
            )
        }

    private fun dequeueOnlyThisBatchLeavingLaterConnectsPending(batchRequests: List<AmberBunkerRequest>) {
        val notificationManager = appContext.getSystemService(NotificationManager::class.java)
        batchRequests.forEach(BunkerRequestUtils::remove)
        cancelAlertingNotifications(notificationManager, batchRequests.map { it.queueKey.hashCode() })
    }

    private suspend fun answerRevokedConnectionWithError(request: AmberBunkerRequest, thisAccount: Account) {
        BunkerRequestUtils.remove(request)
        AmberUtils.sendBunkerError(
            bunkerResponder,
            account = thisAccount,
            bunkerRequest = request,
            relays = BunkerRequestUtils.responseRelays(request, null, settingsStore.settings.defaultRelays),
            closeApplication = request.closeApplication,
            onLoading = {},
        )
    }

    private suspend fun confirmOne(item: ConfirmedBunkerItem) {
        val request = item.request
        if (request.isExpired()) {
            BunkerRequestUtils.remove(request)
            return
        }
        val thisAccount = if (request.currentAccount.isNotBlank()) {
            AccountStorage.load(appContext, request.currentAccount)
        } else {
            account
        } ?: return

        val savedApplication = accountRepository.daos(thisAccount.npub).applicationDao.getByKey(request.localKey)

        if (savedApplication == null) {
            answerRevokedConnectionWithError(request, thisAccount)
            return
        }

        val requestType = nip46SignerType(request.request.method)
        val groupKey = AppRequestGroupKey(request.appKey, request.requestGroupKey())
        val rememberType = if (item.blocked || item.autoDenied) RememberType.NEVER else choices.rememberType(groupKey)

        if (request.request is BunkerRequestSign) {
            confirmSign(request, thisAccount, savedApplication, groupKey, item.approved, rememberType)
        } else {
            confirmEncryptDecrypt(request, thisAccount, savedApplication, groupKey, requestType, item.approved, rememberType)
        }
    }

    private suspend fun confirmSign(
        request: AmberBunkerRequest,
        thisAccount: Account,
        savedApplication: ApplicationWithPermissions,
        groupKey: AppRequestGroupKey,
        isApproved: Boolean,
        rememberType: RememberType,
    ) {
        val localEvent = request.signedEvent!!
        val dao = accountRepository.daos(thisAccount.npub).permissionWriteDao

        if (rememberType != RememberType.NEVER) {
            val allRelays = localEvent.kind == RELAY_AUTH_KIND && choices.relayAuthScope(groupKey) == RelayAuthScope.ALL
            val signRelay = when {
                localEvent.kind != RELAY_AUTH_KIND -> ""
                allRelays -> "*"
                else -> RelayUrlUtils.extractHostAndPort(AmberEvent.relay(localEvent))
            }
            AmberUtils.acceptOrRejectPermission(
                application = savedApplication,
                key = request.localKey,
                signerType = SignerType.SIGN_EVENT,
                kind = localEvent.kind,
                value = isApproved,
                rememberType = signRememberType(localEvent.kind, allRelays, signRelay, rememberType),
                relay = signRelay,
                encryptedData = request.encryptedData,
                dao = dao,
            )
        }

        dao.insertApplicationWithPermissions(savedApplication)
        accountRepository.getHistoryDatabase(thisAccount.npub).dao().addHistory(
            listOf(
                HistoryEntity(
                    id = 0,
                    pkKey = request.localKey,
                    type = SignerType.SIGN_EVENT.toString(),
                    kind = localEvent.kind,
                    time = TimeUtils.now(),
                    accepted = isApproved,
                    content = localEvent.toJson(),
                ),
            ),
            thisAccount.npub,
        )

        BunkerRequestUtils.remove(request)
        if (isApproved) {
            bunkerResponder.sendBunkerResponse(
                thisAccount,
                request,
                BunkerResponse(request.request.id, localEvent.toJson(), null),
                savedApplication.application.relays,
                onLoading = {},
                onDone = {},
            )
        } else {
            AmberUtils.sendBunkerError(
                bunkerResponder,
                account = thisAccount,
                bunkerRequest = request,
                relays = savedApplication.application.relays,
                closeApplication = savedApplication.application.closeApplication,
                onLoading = {},
            )
        }
    }

    private suspend fun confirmEncryptDecrypt(
        request: AmberBunkerRequest,
        thisAccount: Account,
        savedApplication: ApplicationWithPermissions,
        groupKey: AppRequestGroupKey,
        requestType: SignerType,
        isApproved: Boolean,
        rememberType: RememberType,
    ) {
        val localKey = request.localKey
        val dao = accountRepository.daos(thisAccount.npub).permissionWriteDao

        if (rememberType != RememberType.NEVER) {
            val decryptTypeScope = choices.decryptScope(groupKey)
            val permissionKind = if (requestType == SignerType.NIP44_V3_ENCRYPT || requestType == SignerType.NIP44_V3_DECRYPT) {
                if (decryptTypeScope == DecryptTypeScope.SPECIFIC) request.request.nip44v3Kind() else null
            } else {
                null
            }
            AmberUtils.acceptOrRejectPermission(
                savedApplication,
                localKey,
                requestType,
                permissionKind,
                isApproved,
                rememberType,
                encryptedData = request.encryptedData,
                decryptTypeScope = decryptTypeScope,
                dao = dao,
            )
        }

        dao.insertApplicationWithPermissions(savedApplication)
        accountRepository.getHistoryDatabase(thisAccount.npub).dao().addHistory(
            listOf(
                HistoryEntity(
                    id = 0,
                    pkKey = localKey,
                    type = requestType.toString(),
                    kind = null,
                    time = TimeUtils.now(),
                    accepted = isApproved,
                    content = if (requestType == SignerType.NIP04_DECRYPT || requestType == SignerType.NIP44_DECRYPT || requestType == SignerType.DECRYPT_ZAP_EVENT) {
                        request.encryptedData?.result ?: ""
                    } else {
                        request.request.params.getOrElse(1) { "" }
                    },
                ),
            ),
            thisAccount.npub,
        )

        respondEncryptDecrypt(request, thisAccount, savedApplication, isApproved)
    }

    private suspend fun respondEncryptDecrypt(
        request: AmberBunkerRequest,
        thisAccount: Account,
        savedApplication: ApplicationWithPermissions,
        isApproved: Boolean,
    ) {
        if (isApproved) {
            val resultOnceEncryptionRan = request.encryptedData?.result
            if (resultOnceEncryptionRan != null) {
                BunkerRequestUtils.remove(request)
                bunkerResponder.sendBunkerResponse(
                    thisAccount,
                    request,
                    BunkerResponse(request.request.id, resultOnceEncryptionRan, null),
                    savedApplication.application.relays,
                    onLoading = {},
                    onDone = {},
                )
            }
        } else {
            BunkerRequestUtils.remove(request)
            AmberUtils.sendBunkerError(
                bunkerResponder,
                account = thisAccount,
                bunkerRequest = request,
                relays = savedApplication.application.relays,
                closeApplication = savedApplication.application.closeApplication,
                onLoading = {},
            )
        }
    }

    private fun isBlocked(request: AmberBunkerRequest) = isBlockedByAuthWhitelist(request.signedEvent, settingsStore.settings.authWhitelist)

    companion object {
        fun factory(
            appContext: Context,
            settingsStore: SettingsStore,
            accountRepository: AccountRepository,
            relayClient: RelayClient,
            bunkerResponder: BunkerResponder,
            appScope: CoroutineScope,
            account: Account,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { BunkerMultiEventViewModel(appContext, settingsStore, accountRepository, relayClient, bunkerResponder, appScope, account) }
        }
    }
}

private data class ConfirmedBunkerItem(
    val request: AmberBunkerRequest,
    val blocked: Boolean,
    val approved: Boolean,
    val autoDenied: Boolean,
)

private fun finishActivity(activity: Activity?, closeApp: Boolean) {
    activity?.intent = null
    if (closeApp) {
        activity?.finishAndRemoveTask()
    }
}
