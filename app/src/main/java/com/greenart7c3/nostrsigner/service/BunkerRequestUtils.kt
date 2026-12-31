package com.greenart7c3.nostrsigner.service

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.SignerActivity
import com.greenart7c3.nostrsigner.common.BUNKER_REPLY_ATTEMPTS
import com.greenart7c3.nostrsigner.common.ConnectionReplyKey
import com.greenart7c3.nostrsigner.common.Grant
import com.greenart7c3.nostrsigner.common.Nip46ReplyKey
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.encryptionTextParam
import com.greenart7c3.nostrsigner.common.eventParam
import com.greenart7c3.nostrsigner.common.eventPreview
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.nip44v3Kind
import com.greenart7c3.nostrsigner.common.nip44v3Payload
import com.greenart7c3.nostrsigner.common.nip44v3Scope
import com.greenart7c3.nostrsigner.common.nip44v3SignerTypes
import com.greenart7c3.nostrsigner.common.nip46ReplyLog
import com.greenart7c3.nostrsigner.common.nip46SignerType
import com.greenart7c3.nostrsigner.common.peerPubKeyParam
import com.greenart7c3.nostrsigner.common.psbtParam
import com.greenart7c3.nostrsigner.common.publishNip46Reply
import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.greenart7c3.nostrsigner.common.revertedConnectKey
import com.greenart7c3.nostrsigner.common.revertedGrants
import com.greenart7c3.nostrsigner.common.selectNip46ReplyTargets
import com.greenart7c3.nostrsigner.common.zapRequestParam
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.failed_to_connect_to_tor_orbot
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.warning
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.BoundedBackgroundWriter
import com.greenart7c3.nostrsigner.database.HistoryEntity
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogEntity
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.models.encryptDecryptSignerTypes
import com.greenart7c3.nostrsigner.models.encryptSignerTypes
import com.greenart7c3.nostrsigner.relays.AmberListenerSingleton
import com.greenart7c3.nostrsigner.service.model.AmberEvent
import com.greenart7c3.nostrsigner.ui.RememberType
import com.greenart7c3.nostrsigner.ui.ToastManager
import com.greenart7c3.nostrsigner.ui.components.DecryptTypeScope
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlin.collections.toSet
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

object BunkerRequestUtils {
    internal const val MAX_QUEUED_REQUESTS = 100

    val state = MutableStateFlow<ImmutableList<AmberBunkerRequest>>(persistentListOf())

    fun addRequest(request: AmberBunkerRequest, now: Long = TimeUtils.now()) {
        if (request.isExpired(now)) {
            AmberLog.w(Amber.TAG, "Dropping expired bunker request ${request.request.id}")
            return
        }
        state.update { current ->
            val live = current.filterNot { it.isExpired(now) }
            when {
                live.any { it.queueKey == request.queueKey } -> if (live.size == current.size) current else live.toPersistentList()
                live.size >= MAX_QUEUED_REQUESTS -> {
                    AmberLog.w(Amber.TAG, "Dropping bunker request ${request.request.id}: queue full ($MAX_QUEUED_REQUESTS)")
                    if (live.size == current.size) current else live.toPersistentList()
                }
                else -> (live + request).toPersistentList()
            }
        }
    }

    fun clearRequests() {
        state.tryEmit(persistentListOf())
    }

    fun remove(request: AmberBunkerRequest) {
        state.update { current ->
            current.filter { it.queueKey != request.queueKey }.toPersistentList()
        }
    }

    fun pruneExpired(context: Context? = null, now: Long = TimeUtils.now()): List<AmberBunkerRequest> {
        val removed = mutableListOf<AmberBunkerRequest>()
        state.update { current ->
            removed.clear()
            val live = current.filter { request ->
                if (request.isExpired(now)) {
                    removed.add(request)
                    false
                } else {
                    true
                }
            }
            if (removed.isEmpty()) current else live.toPersistentList()
        }
        if (context != null && removed.isNotEmpty()) {
            val notificationManager = context.getSystemService(NotificationManager::class.java)
            removed.forEach { notificationManager?.cancel(NotificationUtils.notificationIdKeyedLikeTheQueueNotByClientChosenId(it.queueKey)) }
            if (state.value.isEmpty()) {
                NotificationUtils.cancelBunkerNotifications(notificationManager)
            }
        }
        return removed
    }

    fun takeIf(
        queueKey: String,
        now: Long = TimeUtils.now(),
        predicate: (AmberBunkerRequest) -> Boolean,
    ): AmberBunkerRequest? {
        var taken: AmberBunkerRequest? = null
        state.update { current ->
            val match = current.firstOrNull { it.queueKey == queueKey }
            when {
                match == null -> {
                    taken = null
                    current
                }
                match.isExpired(now) -> {
                    taken = null
                    current.filter { it.queueKey != queueKey }.toPersistentList()
                }
                !predicate(match) -> {
                    taken = null
                    current
                }
                else -> {
                    taken = match
                    current.filter { it.queueKey != queueKey }.toPersistentList()
                }
            }
        }
        return taken
    }

    fun removeAllForClient(context: Context, key: String) {
        val removed = mutableListOf<AmberBunkerRequest>()
        state.update { current ->
            removed.clear()
            removed.addAll(current.filter { it.localKey == key })
            current.filter { it.localKey != key }.toPersistentList()
        }
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        removed.forEach { notificationManager?.cancel(NotificationUtils.notificationIdKeyedLikeTheQueueNotByClientChosenId(it.queueKey)) }
        if (state.value.isEmpty()) {
            NotificationUtils.cancelBunkerNotifications(notificationManager)
        }
    }

    fun getBunkerRequests(now: Long = TimeUtils.now()): List<AmberBunkerRequest> = state.value.filterNot { it.isExpired(now) }

    fun responseRelays(
        bunkerRequest: AmberBunkerRequest,
        savedRelays: List<NormalizedRelayUrl>?,
        defaultRelays: List<NormalizedRelayUrl>,
    ): List<NormalizedRelayUrl> {
        if (bunkerRequest.isNostrConnectUri && bunkerRequest.relays.isNotEmpty()) {
            return (bunkerRequest.relays + savedRelays.orEmpty()).distinct()
        }
        return savedRelays?.ifEmpty { defaultRelays } ?: defaultRelays
    }

    fun getDataFromBunker(bunkerRequest: BunkerRequest): String = when (bunkerRequest.method) {
        "connect" -> "ack"
        "sign_event" -> bunkerRequest.eventParam()?.let { runCatching { AmberEvent.fromJson(it).toEvent().toJson() }.getOrNull() } ?: ""
        "nip04_encrypt", "nip04_decrypt", "nip44_encrypt", "nip44_decrypt" -> bunkerRequest.encryptionTextParam()
        "decrypt_zap_event" -> bunkerRequest.zapRequestParam() ?: ""
        "nip44v3_encrypt", "nip44v3_decrypt" -> bunkerRequest.nip44v3Payload()
        "ping" -> "pong"
        "sign_psbt" -> bunkerRequest.psbtParam() ?: ""
        "logout" -> "ack"
        else -> ""
    }
}

class BunkerResponder(
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val accountRepository: AccountRepository,
    private val relayClient: RelayClient,
    private val scope: CoroutineScope,
    private val localBunkerRelay: LocalBunkerRelayServer,
    private val autoSignNotifier: AutoSignNotifier? = null,
    private val ensureTransportReady: suspend () -> Boolean = { true },
    private val currentActivity: () -> Activity?,
) {
    private val logWriteLimiter = BoundedBackgroundWriter(MAX_PENDING_LOG_WRITES)
    fun finishRequest(bunkerRequest: AmberBunkerRequest, closeApplication: Boolean, closeActivity: Boolean = true) {
        BunkerRequestUtils.remove(bunkerRequest)
        val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val notId = NotificationUtils.notificationIdKeyedLikeTheQueueNotByClientChosenId(bunkerRequest.queueKey)
        if (BunkerRequestUtils.state.value.isEmpty()) {
            cancelAlertingNotification(notificationManager, notId)
        } else {
            notificationManager?.cancel(notId)
        }
        if (!closeActivity || BunkerRequestUtils.state.value.isNotEmpty()) return

        NotificationUtils.cancelBunkerNotifications(notificationManager)
        val activity = currentActivity()
        activity?.intent = null
        if (closeApplication || activity is SignerActivity) {
            activity?.finishAndRemoveTask()
        }
    }

    suspend fun sendBunkerResponse(
        account: Account,
        bunkerRequest: AmberBunkerRequest,
        bunkerResponse: BunkerResponse,
        relays: List<NormalizedRelayUrl>,
        onLoading: (Boolean) -> Unit,
        onDone: (Boolean) -> Unit,
        attempts: Int = BUNKER_REPLY_ATTEMPTS,
    ) {
        if (relays.isEmpty()) {
            onDone(true)
            onLoading(false)
            if (!settingsStore.settings.privacyMode) {
                accountRepository.getLogDatabase(account.npub).dao().insertLogIfEnabled(
                    LogEntity(
                        id = 0,
                        url = bunkerRequest.localKey,
                        type = "bunker response",
                        message = "No permission created for this client. Please logout from the client and create a new bunker connection",
                        time = System.currentTimeMillis(),
                    ),
                )
            }
            return
        }

        if (!ensureProxyReady(relays)) {
            onDone(false)
            onLoading(false)
            return
        }

        if (!settingsStore.settings.privacyMode) {
            val responseWithoutResult = LogDao.truncateMessage(nip46ReplyLog(bunkerResponse))
            logWriteLimiter.launchIfCapacity(scope) {
                relays.forEach { relay ->
                    accountRepository.getLogDatabase(account.npub).dao().insertLogIfEnabled(
                        LogEntity(
                            id = 0,
                            url = relay.url,
                            type = "bunker response",
                            message = responseWithoutResult,
                            time = System.currentTimeMillis(),
                        ),
                    )
                }
            }
        }

        val success = publishResponseToTargets(account, bunkerRequest, bunkerResponse, relays, attempts)

        if (success) {
            AmberLog.d(Amber.TAG, "Success response to relays ${relays.map { relay -> relay.url }} type ${bunkerRequest.request.method}")
            onDone(true)
        } else {
            onDone(false)
            AmberListenerSingleton.showErrorMessage(appContext)
            AmberLog.d(Amber.TAG, "Failed response to relays ${relays.map { relay -> relay.url }} type ${bunkerRequest.request.method}")
        }
        onLoading(false)
    }

    private suspend fun publishResponseToTargets(
        account: Account,
        bunkerRequest: AmberBunkerRequest,
        bunkerResponse: BunkerResponse,
        relays: List<NormalizedRelayUrl>,
        attempts: Int,
    ): Boolean {
        val targets = selectNip46ReplyTargets(
            relays = relays.toSet(),
            isDead = RelayHealthTracker::isDead,
            isLocal = { PrivateAddress.isPrivate(it.url) },
            incomingRelay = bunkerRequest.incomingRelay,
        )
        AmberLog.d(Amber.TAG, "Sending response to relays ${targets.confirmRelays.map { relay -> relay.url }} type ${bunkerRequest.request.method}")
        val key = connectionKeyOrAccountKey(bunkerRequest, account)
        relayClient.ensureConnected()
        return publishNip46Reply(bunkerResponse, bunkerRequest.localKey, bunkerRequest.encryptionType, key, attempts) { event ->
            if (targets.bestEffortRelays.isNotEmpty()) {
                relayClient.client.publish(event, targets.bestEffortRelays)
            }
            if (targets.confirmRelays.isEmpty()) return@publishNip46Reply false
            relayClient.client.publishAndConfirm(
                event = event,
                relayList = targets.confirmRelays,
                timeoutInSeconds = 5,
                untilFirstAccept = true,
            )
        }
    }

    private suspend fun ensureProxyReady(relays: List<NormalizedRelayUrl>): Boolean {
        if (!settingsStore.settings.useProxy || relays.any { PrivateAddress.isPrivate(it.url) }) return true
        if (settingsStore.settings.torMode == TorMode.BUILTIN) {
            ensureTransportReady()
        }
        val isProxyWorking = relayClient.isSocksProxyAlive("127.0.0.1", settingsStore.settings.proxyPort)
        if (!isProxyWorking) {
            ToastManager.toast(getStringBlocking(Res.string.warning), getStringBlocking(Res.string.failed_to_connect_to_tor_orbot))
            return false
        }
        return true
    }

    private fun connectionKeyOrAccountKey(bunkerRequest: AmberBunkerRequest, account: Account): Nip46ReplyKey = bunkerRequest.signerPrivKey.takeIf { it.isNotEmpty() }?.let { runCatching { ConnectionReplyKey(it) }.getOrNull() } ?: account.legacyConnectionReplyKey()

    private fun Account.legacyConnectionReplyKey(): Nip46ReplyKey = object : Nip46ReplyKey {
        override suspend fun nip04Encrypt(plainText: String, toPubKey: String): String = this@legacyConnectionReplyKey.crypto.nip04Encrypt(plainText, toPubKey)

        override suspend fun nip44Encrypt(plainText: String, toPubKey: String): String = this@legacyConnectionReplyKey.crypto.nip44Encrypt(plainText, toPubKey)

        override fun sign(createdAt: Long, kind: Int, tags: Array<Array<String>>, content: String): Event = signSync(createdAt, kind, tags, content)
    }

    private fun dropIfExpired(
        bunkerRequest: AmberBunkerRequest,
        closeActivity: Boolean,
        onLoading: (Boolean) -> Unit,
    ): Boolean {
        if (!bunkerRequest.isExpired()) return false
        AmberLog.d(Amber.TAG, "Ignoring expired bunker request ${bunkerRequest.request.id}")
        finishRequest(bunkerRequest, bunkerRequest.closeApplication, closeActivity)
        onLoading(false)
        return true
    }

    fun sendResult(
        account: Account,
        key: String,
        response: String,
        bunkerRequest: AmberBunkerRequest,
        kind: Int?,
        onLoading: (Boolean) -> Unit,
        permissions: List<Permission>? = null,
        appName: String? = null,
        signPolicy: Int? = null,
        shouldCloseApplication: Boolean? = null,
        rememberType: RememberType,
        oldKey: String = "",
        deleteAfter: Long? = null,
        relay: String = "",
        encryptedData: EncryptedDataKind? = null,
        decryptTypeScope: DecryptTypeScope = DecryptTypeScope.ALL,
        closeActivity: Boolean = true,
        autoApproved: Boolean = false,
    ) {
        if (dropIfExpired(bunkerRequest, closeActivity, onLoading)) return
        onLoading(true)
        scope.launch {
            val dao = accountRepository.daos(account.npub).permissionWriteDao
            val savedApplication = savedConnection(account, key, bunkerRequest, oldKey, deleteAfter)
            val relays = replyRelays(savedApplication, bunkerRequest)
            val grantsBeforeApproval = savedApplication?.permissions?.map { it.toGrant() }.orEmpty()

            if (wasRevokedWhileQueued(savedApplication, bunkerRequest)) {
                finishRequest(bunkerRequest, bunkerRequest.closeApplication, closeActivity)
                AmberUtils.sendBunkerError(this@BunkerResponder, account, bunkerRequest, relays, closeApplication = true, onLoading = onLoading, closeActivity = closeActivity)
                return@launch
            }

            var application = savedApplication ?: newApplication(
                key,
                appName ?: "",
                relays,
                account,
                bunkerRequest,
                shouldCloseApplication ?: bunkerRequest.closeApplication,
                deleteAfter ?: 0L,
            )
            application.application.isConnected = true
            application = withConnectDetails(application, bunkerRequest, relays, isNew = savedApplication == null)

            finishRequest(bunkerRequest, application.application.closeApplication, closeActivity)

            delay(500.milliseconds)

            if (signPolicy != null) {
                AmberUtils.configureSignPolicy(application, signPolicy, key, permissions)
            }

            val type = nip46SignerType(bunkerRequest.request.method)
            if (rememberType != RememberType.NEVER) {
                AmberUtils.acceptPermission(
                    application = application,
                    key = key,
                    type = type,
                    kind = kind,
                    rememberType = rememberType,
                    relay = relay,
                    encryptedData = encryptedData ?: bunkerRequest.encryptedData,
                    decryptTypeScope = decryptTypeScope,
                )
            }

            val didChangeRelays = type == SignerType.CONNECT && applyConnectBringingNewRelays(account, application, key, shouldCloseApplication, relays)

            val grantsAfter = application.permissions.map { it.toGrant() }
            dao.insertApplicationWithPermissions(application)
            recordApproval(account, key, type, kind, response, bunkerRequest)
            publishApproval(account, application, bunkerRequest, BunkerResponse(bunkerRequest.request.id, response, null), relays, didChangeRelays, onLoading) { published ->
                if (published) {
                    if (autoApproved) notifyAutoApproved(account, key, type, kind, bunkerRequest)
                } else {
                    scope.launch {
                        if (rememberType != RememberType.NEVER) revertApproval(account, application, bunkerRequest, grantsBeforeApproval, grantsAfter)
                        onLoading(false)
                    }
                }
            }
        }
    }

    private fun notifyAutoApproved(
        account: Account,
        key: String,
        type: SignerType,
        kind: Int?,
        bunkerRequest: AmberBunkerRequest,
    ) {
        val effectiveKind = if (type in nip44v3SignerTypes) bunkerRequest.request.nip44v3Kind() else kind
        val preview = if (type == SignerType.SIGN_EVENT) {
            bunkerRequest.signedEvent?.let { eventPreview(it.kind, it.content, it.tags) }
        } else {
            null
        }
        autoSignNotifier?.notifyIfConfigured(
            AutoSignNotificationRequest(
                account = account,
                requesterId = key,
                callerPackageName = null,
                type = type,
                kind = effectiveKind,
                eventPreview = preview,
            ),
        )
    }

    private fun wasRevokedWhileQueued(savedApplication: ApplicationWithPermissions?, bunkerRequest: AmberBunkerRequest): Boolean = savedApplication == null && bunkerRequest.request !is BunkerRequestConnect

    private suspend fun savedConnection(
        account: Account,
        key: String,
        bunkerRequest: AmberBunkerRequest,
        oldKey: String,
        deleteAfter: Long?,
    ): ApplicationWithPermissions? {
        val daos = accountRepository.daos(account.npub)
        if (oldKey.isNotBlank()) {
            daos.applicationWriteDao.delete(oldKey)
            accountRepository.getHistoryDatabase(account.npub).dao().deleteHistory(oldKey)
        }
        attachBunkerConnection(account, key, bunkerRequest)
        val saved = daos.applicationDao.getByKey(key)
        if (bunkerRequest.request is BunkerRequestConnect && deleteAfter != null) {
            saved?.application?.deleteAfter = deleteAfter
        }
        return saved
    }

    private fun replyRelays(saved: ApplicationWithPermissions?, bunkerRequest: AmberBunkerRequest): List<NormalizedRelayUrl> {
        val isBrandNewConnection = saved == null && bunkerRequest.request is BunkerRequestConnect
        val fallbackRelays = if (isBrandNewConnection) {
            localBunkerRelay.startIfEnabled()
            localBunkerRelay.newBunkerRelays()
        } else {
            settingsStore.settings.defaultRelays
        }
        return BunkerRequestUtils.responseRelays(bunkerRequest, saved?.application?.relays, fallbackRelays)
    }

    private suspend fun applyConnectBringingNewRelays(
        account: Account,
        application: ApplicationWithPermissions,
        key: String,
        shouldCloseApplication: Boolean?,
        relays: List<NormalizedRelayUrl>,
    ): Boolean {
        accountRepository.daos(account.npub).permissionWriteDao.deletePermissions(key)
        application.application.isConnected = true
        shouldCloseApplication?.let {
            application.application.closeApplication = it
        }
        addConnectDefaults(application, key)
        val savedRelays = accountRepository.getSavedRelays(account)
        return relays.any { !savedRelays.contains(it) }
    }

    private suspend fun publishApproval(
        account: Account,
        application: ApplicationWithPermissions,
        bunkerRequest: AmberBunkerRequest,
        response: BunkerResponse,
        relays: List<NormalizedRelayUrl>,
        didChangeRelays: Boolean,
        onLoading: (Boolean) -> Unit,
        onDone: (Boolean) -> Unit,
    ) {
        subscribeToConnectionBeforeReply(bunkerRequest, didChangeRelays)
        relayClient.client.connect()

        val signerPrivKey = application.application.localKey
        val bunkerRequestWithKey = if (signerPrivKey.isNotEmpty() && bunkerRequest.signerPrivKey.isEmpty()) {
            bunkerRequest.copy(signerPrivKey = signerPrivKey)
        } else {
            bunkerRequest
        }
        sendBunkerResponse(account, bunkerRequestWithKey, response, application.application.relays.ifEmpty { relays }, onLoading, onDone)
    }

    private suspend fun subscribeToConnectionBeforeReply(bunkerRequest: AmberBunkerRequest, didChangeRelays: Boolean) {
        if (nip46SignerType(bunkerRequest.request.method) == SignerType.CONNECT) {
            relayClient.checkForNewRelaysAndUpdateAllFilters(didChangeRelays)
        }
    }

    private suspend fun attachBunkerConnection(account: Account, key: String, bunkerRequest: AmberBunkerRequest) {
        val daos = accountRepository.daos(account.npub)
        if (daos.applicationDao.getByKey(key) != null) return
        val secret = (bunkerRequest.request as? BunkerRequestConnect)?.secret?.takeIf { it.isNotBlank() } ?: return
        val saved = daos.applicationDao.getByKey(secret) ?: return
        val attached = ApplicationWithPermissions(
            application = saved.application.copy(key = key),
            permissions = saved.permissions.map { it.copy() }.toMutableList(),
        )
        daos.applicationWriteDao.delete(secret)
        daos.permissionWriteDao.insertApplicationWithPermissions(attached)
    }

    private fun newApplication(
        key: String,
        name: String,
        relays: List<NormalizedRelayUrl>,
        account: Account,
        bunkerRequest: AmberBunkerRequest,
        closeApplication: Boolean,
        deleteAfter: Long,
        withClientMetadata: Boolean = true,
    ): ApplicationWithPermissions {
        val secret = if (bunkerRequest.request is BunkerRequestConnect) bunkerRequest.request.secret ?: "" else ""
        val metadata = bunkerRequest.clientMetadata.takeIf { withClientMetadata }
        return ApplicationWithPermissions(
            application = ApplicationEntity(
                key,
                name,
                relays,
                metadata?.url ?: "",
                metadata?.image ?: "",
                "",
                account.hexKey,
                true,
                secret,
                secret.isNotBlank(),
                account.signPolicy,
                closeApplication,
                deleteAfter = deleteAfter,
                lastUsed = TimeUtils.now(),
            ),
            permissions = mutableListOf(),
        )
    }

    // Client metadata on connect: https://github.com/nostr-protocol/nips/pull/2381
    private fun withConnectDetails(
        application: ApplicationWithPermissions,
        bunkerRequest: AmberBunkerRequest,
        relays: List<NormalizedRelayUrl>,
        isNew: Boolean,
    ): ApplicationWithPermissions {
        if (bunkerRequest.request !is BunkerRequestConnect) return application
        var result = application
        if (result.application.localKey.isBlank() && isNew) {
            result = result.copy(application = result.application.copy(localKey = generateBunkerPrivKey()))
        }
        if (bunkerRequest.isNostrConnectUri && result.application.relays != relays) {
            result = result.copy(application = result.application.copy(relays = relays))
        }
        bunkerRequest.clientMetadata?.let { metadata ->
            result = result.copy(
                application = result.application.copy(
                    name = metadata.name.ifBlank { result.application.name },
                    url = metadata.url.ifBlank { result.application.url },
                    icon = metadata.image.ifBlank { result.application.icon },
                ),
            )
        }
        return result
    }

    private fun addConnectDefaults(application: ApplicationWithPermissions, key: String) {
        listOf(SignerType.GET_PUBLIC_KEY, SignerType.PING).forEach { type ->
            if (application.permissions.none { it.type == type.toString() }) {
                application.permissions.add(
                    ApplicationPermissionsEntity(null, key, type.toString(), null, true, RememberType.ALWAYS.screenCode, Long.MAX_VALUE / 1000, 0),
                )
            }
        }
    }

    private fun ciphertextOrEventHistoryContent(type: SignerType, request: AmberBunkerRequest, response: String?): String = when {
        type in encryptSignerTypes -> response.orEmpty()
        type == SignerType.SIGN_EVENT && response != null -> response
        else -> BunkerRequestUtils.getDataFromBunker(request.request)
    }

    private suspend fun recordApproval(
        account: Account,
        key: String,
        type: SignerType,
        kind: Int?,
        response: String,
        bunkerRequest: AmberBunkerRequest,
    ) {
        val isV3 = type in nip44v3SignerTypes
        val historyContent = ciphertextOrEventHistoryContent(type, bunkerRequest, response)
        accountRepository.getHistoryDatabase(account.npub).dao().addHistory(
            listOf(
                HistoryEntity(
                    0,
                    key,
                    type.toString(),
                    if (isV3) bunkerRequest.request.nip44v3Kind() else kind,
                    TimeUtils.now(),
                    true,
                    content = historyContent,
                    encryptionPubKey = if (type in encryptDecryptSignerTypes && type != SignerType.DECRYPT_ZAP_EVENT) {
                        bunkerRequest.request.peerPubKeyParam() ?: ""
                    } else {
                        ""
                    },
                    encryptionScope = if (isV3) bunkerRequest.request.nip44v3Scope() else "",
                ),
            ),
            account.npub,
        )
    }

    private suspend fun revertApproval(
        account: Account,
        application: ApplicationWithPermissions,
        bunkerRequest: AmberBunkerRequest,
        grantsBefore: List<Grant>,
        grantsAfter: List<Grant>,
    ) {
        val daos = accountRepository.daos(account.npub)
        val key = application.application.key
        if (nip46SignerType(bunkerRequest.request.method) == SignerType.CONNECT) {
            daos.applicationWriteDao.delete(application.application)
            revertedConnectKey(bunkerRequest.isNostrConnectUri, application.application.secret)?.let { secret ->
                daos.permissionWriteDao.insertApplicationWithPermissions(application.copy(application = application.application.copy(isConnected = false, key = secret)))
            }
            relayClient.checkForNewRelaysAndUpdateAllFilters()
            return
        }
        val current = daos.applicationDao.getByKey(key) ?: return
        val grants = revertedGrants(current.permissions.map { it.toGrant() }, grantsBefore, grantsAfter)
        daos.permissionWriteDao.insertApplicationWithPermissions(current.copy(permissions = grants.map { it.toEntity(key) }.toMutableList()))
    }

    fun sendRejection(
        key: String,
        account: Account,
        bunkerRequest: AmberBunkerRequest,
        appName: String,
        rememberType: RememberType,
        signerType: SignerType,
        kind: Int?,
        onLoading: (Boolean) -> Unit,
        relay: String = "",
        decryptTypeScope: DecryptTypeScope = DecryptTypeScope.ALL,
        closeActivity: Boolean = true,
    ) {
        if (dropIfExpired(bunkerRequest, closeActivity, onLoading)) return
        onLoading(true)
        scope.launch(Dispatchers.IO) {
            val savedApplication = accountRepository.daos(account.npub).applicationDao.getByKey(key)
            val defaultRelays = settingsStore.settings.defaultRelays
            val relays = BunkerRequestUtils.responseRelays(bunkerRequest, savedApplication?.application?.relays, defaultRelays)

            if (wasRevokedWhileQueued(savedApplication, bunkerRequest)) {
                finishRequest(bunkerRequest, closeApplication = true, closeActivity = closeActivity)
                AmberUtils.sendBunkerError(this@BunkerResponder, account, bunkerRequest, relays, closeApplication = true, onLoading = onLoading, closeActivity = closeActivity)
                return@launch
            }

            val application = savedApplication
                ?: newApplication(key, appName, relays, account, bunkerRequest, bunkerRequest.closeApplication, 0L, withClientMetadata = false)

            val effectiveSignerPrivKey = application.application.localKey.ifEmpty { bunkerRequest.signerPrivKey }
            val effectiveBunkerRequest = if (effectiveSignerPrivKey.isNotEmpty() && bunkerRequest.signerPrivKey != effectiveSignerPrivKey) {
                bunkerRequest.copy(signerPrivKey = effectiveSignerPrivKey)
            } else {
                bunkerRequest
            }

            finishRequest(effectiveBunkerRequest, application.application.closeApplication, closeActivity)

            replyEvenIfBookkeepingFails(bunkerRequest) {
                recordRejection(account, application, bunkerRequest, rememberType, signerType, kind, relay, decryptTypeScope)
            }

            AmberUtils.sendBunkerError(
                this@BunkerResponder,
                account,
                effectiveBunkerRequest,
                relays,
                closeApplication = application.application.closeApplication,
                onLoading = onLoading,
                closeActivity = closeActivity,
            )
        }
    }

    private suspend fun replyEvenIfBookkeepingFails(bunkerRequest: AmberBunkerRequest, bookkeeping: suspend () -> Unit) {
        try {
            bookkeeping()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AmberLog.e(Amber.TAG, "Could not record the rejection of ${bunkerRequest.request.id}", e)
        }
    }

    private suspend fun recordRejection(
        account: Account,
        application: ApplicationWithPermissions,
        bunkerRequest: AmberBunkerRequest,
        rememberType: RememberType,
        signerType: SignerType,
        kind: Int?,
        relay: String,
        decryptTypeScope: DecryptTypeScope,
    ) {
        if (rememberType != RememberType.NEVER) {
            AmberUtils.acceptOrRejectPermission(
                application,
                application.application.key,
                signerType,
                kind,
                false,
                rememberType,
                relay,
                bunkerRequest.encryptedData,
                decryptTypeScope,
                dao = accountRepository.daos(account.npub).permissionWriteDao,
            )
        }
        if (bunkerRequest.request is BunkerRequestConnect) return

        accountRepository.daos(account.npub).permissionWriteDao.insertApplicationWithPermissions(application)
        val isV3 = signerType in nip44v3SignerTypes
        val historyContent = ciphertextOrEventHistoryContent(signerType, bunkerRequest, response = null)
        accountRepository.getHistoryDatabase(account.npub).dao().addHistory(
            listOf(
                HistoryEntity(
                    0,
                    application.application.key,
                    signerType.toString(),
                    if (isV3) bunkerRequest.request.nip44v3Kind() else null,
                    TimeUtils.now(),
                    false,
                    content = historyContent,
                    encryptionPubKey = if (historyContent.isNotEmpty() && signerType in encryptDecryptSignerTypes && signerType != SignerType.DECRYPT_ZAP_EVENT) {
                        bunkerRequest.request.peerPubKeyParam() ?: ""
                    } else {
                        ""
                    },
                    encryptionScope = if (isV3) bunkerRequest.request.nip44v3Scope() else "",
                ),
            ),
            account.npub,
        )
    }

    private companion object {
        const val MAX_PENDING_LOG_WRITES = 256
    }
}
