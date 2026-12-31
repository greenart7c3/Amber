package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.NIP44V3_DECRYPT_FAILED
import com.greenart7c3.nostrsigner.common.NIP46_INVALID_PARAMS
import com.greenart7c3.nostrsigner.common.Nip46Admission
import com.greenart7c3.nostrsigner.common.Nip46AdmissionReply
import com.greenart7c3.nostrsigner.common.Nip46Connection
import com.greenart7c3.nostrsigner.common.Nip46Step
import com.greenart7c3.nostrsigner.common.RELAY_AUTH_KIND
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.UNVERIFIED_REPLY_ATTEMPTS
import com.greenart7c3.nostrsigner.common.admitNip46Request
import com.greenart7c3.nostrsigner.common.bunkerFilters
import com.greenart7c3.nostrsigner.common.canRememberRelayAuth
import com.greenart7c3.nostrsigner.common.contentScopedSignerTypes
import com.greenart7c3.nostrsigner.common.eventPreviewFromJson
import com.greenart7c3.nostrsigner.common.hasRequiredParams
import com.greenart7c3.nostrsigner.common.localPubKeyFromPrivKey
import com.greenart7c3.nostrsigner.common.nip44v3Kind
import com.greenart7c3.nostrsigner.common.nip44v3Scope
import com.greenart7c3.nostrsigner.common.nip44v3SignerTypes
import com.greenart7c3.nostrsigner.common.nip46SignerType
import com.greenart7c3.nostrsigner.common.nip46StaleReason
import com.greenart7c3.nostrsigner.common.nip46Step
import com.greenart7c3.nostrsigner.common.parseRequestedPermissions
import com.greenart7c3.nostrsigner.common.permissionLookupOrder
import com.greenart7c3.nostrsigner.common.relayAuthHost
import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.greenart7c3.nostrsigner.common.relays.SenderRateLimiter
import com.greenart7c3.nostrsigner.common.reply
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.common.shouldNotifyAutoSign
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.containsNip
import com.greenart7c3.nostrsigner.commonsui.kindToNip
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.Message
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip01Core.tags.people.taggedUsers
import com.vitorpamplona.quartz.nip04Dm.crypto.EncryptedInfo
import com.vitorpamplona.quartz.nip40Expiration.expiration
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestSign
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun connectionToReplace(req: PendingBunkerRequest, accountNpub: String): AppWithPermissions? {
    if (!req.isNostrConnectUri || req.type != SignerType.CONNECT) return null
    return AmberDesktop.store(accountNpub).lookup.getByKey(req.localKey)
}

data class PendingBunkerRequest(
    val request: BunkerRequest,
    val type: SignerType,
    val account: DesktopAccount,
    val localKey: String,
    val relays: List<NormalizedRelayUrl>,
    val nostrConnectSecret: String = "",
    val appName: String = "",
    val appUrl: String = "",
    val appIcon: String = "",
    val requestedPermissions: List<Permission> = emptyList(),
    val kind: Int? = null,
    val preview: String = "",
    val sealPreview: String = "",
    val result: String = "",
    val encryptionType: EncryptionType = EncryptionType.NIP44,
    val isNostrConnectUri: Boolean = false,
    val signerPrivKey: String = "",
    val encryptedContent: EncryptedContent? = null,
    val nip44v3Scope: String = "",
    val relayHost: String = "",
    val expiresAt: Long? = null,
    val responder: (suspend (BunkerResponse) -> Unit)? = null,
    val socketSecretHash: String = "",
    val allowAccountSwitch: Boolean = false,
    val existingDeleteAfter: Long = 0L,
    val requestRelay: NormalizedRelayUrl? = null,
) {
    val isLocalSocket: Boolean get() = responder != null

    val canSwitchAccount: Boolean
        get() = type == SignerType.CONNECT && (isNostrConnectUri || signerPrivKey.isNotEmpty() || allowAccountSwitch)

    fun permissionKind(scope: EncryptionScope): Int? = if (type in nip44v3SignerTypes && scope == EncryptionScope.ALL) null else kind

    val isRelayAuth: Boolean get() = type == SignerType.SIGN_EVENT && kind == RELAY_AUTH_KIND

    val hasScopeChoice: Boolean get() = type in contentScopedSignerTypes || type in nip44v3SignerTypes || isRelayAuth

    fun permissionRelay(scope: EncryptionScope): String = when {
        !isRelayAuth -> ""
        scope == EncryptionScope.ALL -> "*"
        else -> relayHost
    }

    val defaultScope: EncryptionScope
        get() = if (type in nip44v3SignerTypes || isRelayAuth) EncryptionScope.SPECIFIC else EncryptionScope.ALL

    fun canRemember(scope: EncryptionScope): Boolean = !isRelayAuth || canRememberRelayAuth(scope == EncryptionScope.ALL, relayHost)

    fun isSameEntry(other: PendingBunkerRequest): Boolean = account.npub == other.account.npub && localKey == other.localKey && request.id == other.request.id

    val queueKey: String get() = "${account.npub}|$localKey|${request.id}"
}

private const val BUNKER_SUB_KEY = "bunker"
private const val MAX_REMEMBERED_EVENT_IDS = 512

class BunkerEngine(
    val client: NostrClient,
    val scope: CoroutineScope,
) : RelayConnectionListener {
    val pending = MutableStateFlow<List<PendingBunkerRequest>>(emptyList())

    val failedReplies = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val autoSignedEvents = MutableSharedFlow<AutoSignedEvent>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    internal fun notifyAutoSigned(
        acc: DesktopAccount,
        app: AppWithPermissions?,
        appKey: String,
        type: SignerType,
        kind: Int?,
        eventPreview: String?,
    ) {
        if (!shouldNotifyAutoSign(AmberDesktop.settings.autoSignNotifications, type, kind, app?.app?.notifyOnAutoSign != false)) return
        autoSignedEvents.tryEmit(AutoSignedEvent(acc, appKey, app?.app?.displayName().orEmpty(), type, kind, eventPreview))
    }

    internal val subscribedRelaysState = MutableStateFlow<Set<NormalizedRelayUrl>>(emptySet())
    val subscribedRelays: StateFlow<Set<NormalizedRelayUrl>> = subscribedRelaysState.asStateFlow()

    internal var publishBestEffortEvent: (Event, Set<NormalizedRelayUrl>) -> Unit = { event, relaySet ->
        if (relaySet.isNotEmpty()) client.publish(event, relaySet)
    }

    internal var publishReplyEvent: suspend (Event, Set<NormalizedRelayUrl>) -> Boolean = { event, relaySet ->
        client.publishAndConfirm(event = event, relayList = relaySet, timeoutInSeconds = 5, untilFirstAccept = true)
    }

    internal var replyRetryInitialDelay: Duration = 200.milliseconds

    private val rateLimiter = SenderRateLimiter()

    internal val subIds = ConcurrentHashMap<String, String>()
    internal val filterMutex = Mutex()

    @Volatile
    internal var connectionByPubKey: Map<String, Pair<String, String>> = emptyMap()

    internal val seenEvents = object : LinkedHashMap<String, Long>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > MAX_REMEMBERED_EVENT_IDS
    }

    private var lockDeferredSince: Long? = null

    init {
        client.addConnectionListener(this)
    }

    override suspend fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
        if (msg is EventMessage) {
            if (subIds.containsValue(msg.subId)) {
                scope.launch {
                    consume(msg.event, relay.url)
                }
            }
        }
        super.onIncomingMessage(relay, msgStr, msg)
    }

    override fun onCannotConnect(relay: IRelayClient, errorMessage: String) {
        AmberLogger.d("BunkerEngine", "onCannotConnect: ${relay.url.url} error: $errorMessage")
        logAll(relay, "onCannotConnect", errorMessage)

        val recentlyDisconnected = System.currentTimeMillis() - RelayConnections.intentionalDisconnectTime < 2_000
        val remoteWhileOffline = !LocalRelays.isLocal(relay.url) && NetworkConnectivity.isOffline
        if (!recentlyDisconnected && !remoteWhileOffline) {
            recordFailureAndDropDeadRelay(relay.url)
        }
        return super.onCannotConnect(relay, errorMessage)
    }

    override fun onDisconnected(relay: IRelayClient) {
        AmberLogger.d("BunkerEngine", "onDisconnected: ${relay.url.url}")
        logAll(relay, "onDisconnected", "Disconnected")
        return super.onDisconnected(relay)
    }

    override fun onConnected(relay: IRelayClient, pingMillis: Int, compressed: Boolean) {
        AmberLogger.d("BunkerEngine", "onConnected: ${relay.url.url} ping: ${pingMillis}ms")
        logAll(relay, "onConnected", "Connected")
        RelayHealthTracker.recordSuccess(relay.url)
        return super.onConnected(relay, pingMillis, compressed)
    }

    private fun recordFailureAndDropDeadRelay(relay: NormalizedRelayUrl) {
        if (!RelayHealthTracker.recordFailure(relay)) {
            AmberLogger.d("BunkerEngine", "Relay ${relay.url} marked dead; dropping from subscriptions")
            scope.launch { updateFilter() }
        }
    }

    private fun logAll(relay: IRelayClient, type: String, message: String) {
        if (PassphraseLock.isLocked()) return
        scope.launch {
            if (PassphraseLock.isLocked()) return@launch
            AmberDesktop.accounts().forEach { account ->
                AmberDesktop.store(account.npub).addLog(relay.url.url, type, message)
            }
        }
    }

    fun start() {
        scope.launch {
            checkForNewRelaysAndUpdateAllFilters()
        }
    }

    suspend fun checkForNewRelaysAndUpdateAllFilters(shouldReconnect: Boolean = false) {
        if (PassphraseLock.isLocked() && !canSubscribeWhileLocked()) return
        val wasActive = client.isActive()
        updateFilterLocked()
        client.connect()
        if (shouldReconnect) client.reconnect(wasActive)
    }

    suspend fun updateFilter() {
        if (PassphraseLock.isLocked() && !canSubscribeWhileLocked()) return
        updateFilterLocked()
    }

    private fun canSubscribeWhileLocked(): Boolean = LockedConnectionIndex.hasEntries()

    private suspend fun updateFilterLocked() = filterMutex.withLock {
        // One REQ per relay for every endpoint: https://github.com/greenart7c3/Amber/issues/644
        val keysByRelay = linkedMapOf<NormalizedRelayUrl, MutableSet<String>>()
        val indexEntries = mutableMapOf<String, Pair<String, String>>()
        val since = computeSince()

        if (PassphraseLock.isLocked()) {
            LockedConnectionIndex.relaysByConnectionPubKey().forEach { (relay, keys) ->
                keysByRelay.getOrPut(relay) { linkedSetOf() }.addAll(keys)
            }
        } else {
            collectUnlockedRelayKeys(keysByRelay, indexEntries)
            LockedConnectionIndex.syncFromUnlockedStores()
            LocalBunkerRelay.invalidateApprovedSenders()
        }

        publishCompleteRoutingIndexBeforeSubscribing(indexEntries)
        applyRelaySubscriptions(keysByRelay, since)
    }

    private suspend fun collectUnlockedRelayKeys(
        keysByRelay: MutableMap<NormalizedRelayUrl, MutableSet<String>>,
        indexEntries: MutableMap<String, Pair<String, String>>,
    ) {
        AmberDesktop.accounts().forEach { account ->
            val store = AmberDesktop.store(account.npub)
            val connectionsWithLocalKey = store.apps.value.map { it.app }.filter { it.localKey.isNotEmpty() }

            for (conn in connectionsWithLocalKey) {
                val connPubKey = conn.localPubKey()
                indexEntries[connPubKey] = account.npub to conn.localKey

                conn.normalizedRelays().ifEmpty { BunkerRelays.savedRelays(account.npub).toList() }
                    .filterNot { RelayHealthTracker.isDead(it) }
                    .forEach { keysByRelay.getOrPut(it) { linkedSetOf() }.add(connPubKey) }
            }
        }
    }

    private fun applyRelaySubscriptions(
        keysByRelay: Map<NormalizedRelayUrl, MutableSet<String>>,
        since: Long,
    ) {
        if (keysByRelay.isNotEmpty()) {
            client.subscribe(subIds.getOrPut(BUNKER_SUB_KEY) { UUID.randomUUID().toString() }, bunkerFilters(keysByRelay, since))
        }

        val staleSubKeys = subIds.keys.filter { it != BUNKER_SUB_KEY || keysByRelay.isEmpty() }
        for (subKey in staleSubKeys) {
            subIds.remove(subKey)?.let { subId ->
                client.unsubscribe(subId)
            }
        }
        subscribedRelaysState.value = keysByRelay.keys.toSet()
    }

    private fun publishCompleteRoutingIndexBeforeSubscribing(indexEntries: Map<String, Pair<String, String>>) {
        connectionByPubKey = indexEntries.toMap()
    }

    internal fun computeSince(): Long = synchronized(seenEvents) {
        val now = TimeUtils.now()
        val latestSenderChosenCreatedAt = seenEvents.values.maxOrNull() ?: 0L
        val since = if (latestSenderChosenCreatedAt > 0) minOf(latestSenderChosenCreatedAt, now) else now
        if (PassphraseLock.isLocked()) return since
        val deferred = lockDeferredSince
        lockDeferredSince = null
        if (deferred != null) minOf(since, deferred) else since
    }

    internal fun deferUntilUnlock(event: Event) {
        synchronized(seenEvents) {
            seenEvents.remove(event.id)
            lockDeferredSince = lockDeferredSince?.let { minOf(it, event.createdAt) } ?: event.createdAt
        }
    }

    suspend fun consume(event: Event, relay: NormalizedRelayUrl) {
        if (!isNewRequest(event)) return
        val taggedKey = event.taggedUsers().firstOrNull() ?: return
        if (PassphraseLock.isLocked()) {
            replyLockedWithConnectionKeyOnly(event, relay, taggedKey.pubKey)
            return
        }

        val (npub, connectionPrivKey) = connectionByPubKey[taggedKey.pubKey] ?: return
        val acc = AmberDesktop.account(npub) ?: run {
            handleMissingAccount(event, relay, taggedKey.pubKey)
            return
        }
        val store = AmberDesktop.store(acc.npub)
        if (isRateLimited(store, event, relay)) return
        store.addLog(relay.url, "bunker", "New event ${event.id} from ${event.pubKey}")

        val bunkerRequest = openRequest(store, event, relay, connectionPrivKey) ?: return
        store.addLog(relay.url, "bunker", "Request ${bunkerRequest.id} method ${bunkerRequest.method}")
        val encryptionType = if (EncryptedInfo.isNIP04(event.content)) EncryptionType.NIP04 else EncryptionType.NIP44
        routeRequest(bunkerRequest, event, acc, relay, encryptionType, connectionPrivKey)
    }

    private fun isNewRequest(event: Event): Boolean {
        if (PassphraseLock.isLocked() && !canSubscribeWhileLocked()) return false
        if (event.kind != NostrConnectEvent.KIND || event.content.isEmpty() || !event.verify()) return false
        val stale = nip46StaleReason(event.id, event.createdAt, event.expiration(), TimeUtils.now())
        if (stale != null) {
            AmberLogger.d("BunkerEngine", stale)
            return false
        }
        return synchronized(seenEvents) { seenEvents.putIfAbsent(event.id, event.createdAt) == null }
    }

    private fun isRateLimited(store: AccountStore, event: Event, relay: NormalizedRelayUrl): Boolean = store.lookup.getByKey(event.pubKey)?.takeUnless { it.app.isExpired() } == null &&
        !rateLimiter.allow("${relay.url}|${event.pubKey}", System.currentTimeMillis())

    private suspend fun openRequest(store: AccountStore, event: Event, relay: NormalizedRelayUrl, connectionPrivKey: String): BunkerRequest? {
        val decrypted = try {
            NostrSignerInternal(KeyPair(privKey = connectionPrivKey.hexToByteArray())).decrypt(event.content, event.pubKey)
        } catch (e: Exception) {
            store.addLog(relay.url, "bunker", "Decryption failed for event ${event.id}: ${e.message}")
            return null
        }
        return try {
            OptimizedJsonMapper.fromJsonTo<BunkerRequest>(decrypted)
        } catch (e: Exception) {
            store.addLog(relay.url, "bunker", "Failed to parse request: ${e.message}")
            null
        }
    }

    private suspend fun routeRequest(
        bunkerRequest: BunkerRequest,
        event: Event,
        acc: DesktopAccount,
        relay: NormalizedRelayUrl,
        encryptionType: EncryptionType,
        connectionPrivKey: String,
    ) {
        val store = AmberDesktop.store(acc.npub)
        val responseRelay = listOf(relay)
        val type = nip46SignerType(bunkerRequest.method)
        val reply = UnadmittedReply(acc, connectionPrivKey, event.pubKey, encryptionType, bunkerRequest.id)
        if (refusedBeforeAdmission(bunkerRequest, type, reply, store, relay)) return

        val stored = store.lookup.getByKey(event.pubKey)
        if (stored != null && stored.app.isExpired()) {
            store.addLog(relay.url, "bunker", "Connection expired for ${event.pubKey}")
        }
        val connectSecret = (bunkerRequest as? BunkerRequestConnect)?.let { it.secret ?: UUID.randomUUID().toString() }
        val withSecret = connectSecret?.let { store.lookup.getBySecret(it) }
        val admission = admitNip46Request(type, stored?.toNip46Connection(), connectionPrivKey, connectSecret, withSecret?.toNip46Connection())
        if (admission is Nip46Admission.Admit) {
            handleRequest(bunkerRequest, event, acc, relay, connectionPrivKey, stored.takeIf { admission.stored != null }, withSecret.takeIf { admission.bySecret != null })
            return
        }
        when (val decided = admission.reply(event.pubKey, bunkerRequest.id, stored?.app?.normalizedRelays(), withSecret?.app?.normalizedRelays(), responseRelay)) {
            is Nip46AdmissionReply.Ack -> {
                store.addHistory(HistoryRecord(decided.connection.key, type.toString().lowercase(), null, TimeUtils.now(), true))
                val signerKey = connectionPrivKey.ifEmpty { decided.connection.localKey }
                sendResponse(acc, signerKey, event.pubKey, encryptionType, BunkerResponse(bunkerRequest.id, decided.result, null), decided.relays, decided.attempts, incomingRelay = relay)
            }
            is Nip46AdmissionReply.Refuse -> {
                store.addLog(relay.url, "bunker", decided.log)
                refuse(reply, decided.error, decided.relays, incomingRelay = relay)
            }
            is Nip46AdmissionReply.Drop -> store.addLog(relay.url, "bunker", decided.log)
            null -> Unit
        }
    }

    private class UnadmittedReply(
        val acc: DesktopAccount,
        val connectionPrivKey: String,
        val clientPubKey: String,
        val encryptionType: EncryptionType,
        val requestId: String,
    )

    private suspend fun refuse(
        reply: UnadmittedReply,
        message: String,
        relays: List<NormalizedRelayUrl>,
        incomingRelay: NormalizedRelayUrl? = null,
    ) {
        sendResponse(
            reply.acc,
            reply.connectionPrivKey,
            reply.clientPubKey,
            reply.encryptionType,
            BunkerResponse(reply.requestId, "", message),
            relays,
            attempts = UNVERIFIED_REPLY_ATTEMPTS,
            incomingRelay = incomingRelay,
        )
    }

    private suspend fun refusedBeforeAdmission(
        bunkerRequest: BunkerRequest,
        type: SignerType,
        reply: UnadmittedReply,
        store: AccountStore,
        relay: NormalizedRelayUrl,
    ): Boolean {
        val error = when {
            type == SignerType.INVALID -> "Unrecognized method: ${bunkerRequest.method}"
            !bunkerRequest.hasRequiredParams() -> NIP46_INVALID_PARAMS
            else -> return false
        }
        store.addLog(relay.url, "bunker", "Refusing request ${bunkerRequest.id} method ${bunkerRequest.method}: $error")
        refuse(reply, error, listOf(relay), incomingRelay = relay)
        return true
    }

    private suspend fun handleRequest(
        bunkerRequest: BunkerRequest,
        event: Event,
        acc: DesktopAccount,
        relay: NormalizedRelayUrl,
        connectionPrivKey: String,
        permission: AppWithPermissions?,
        applicationWithSecret: AppWithPermissions?,
    ) {
        val a = AdmittedRequest(bunkerRequest, event, acc, relay, connectionPrivKey, permission, app = permission ?: applicationWithSecret)
        when (val step = nip46Step(bunkerRequest, a.type, AmberDesktop.settings.authWhitelist, BunkerRelays.defaultRelays().map { it.url })) {
            is Nip46Step.SwitchRelays -> switchRelays(a, step.result)
            Nip46Step.Logout -> logout(a)
            is Nip46Step.Refuse -> refuseUpFront(a, step)
            Nip46Step.Decide -> answerOrQueue(a)
        }
    }

    private class AdmittedRequest(
        val bunkerRequest: BunkerRequest,
        val event: Event,
        val acc: DesktopAccount,
        val relay: NormalizedRelayUrl,
        connectionPrivKey: String,
        val senderConnection: AppWithPermissions?,
        val app: AppWithPermissions?,
    ) {
        val type = nip46SignerType(bunkerRequest.method)
        val encryptionType = if (EncryptedInfo.isNIP04(event.content)) EncryptionType.NIP04 else EncryptionType.NIP44

        val signerPrivKey = connectionPrivKey.ifEmpty { app?.app?.localKey ?: "" }
        val relays = app?.app?.normalizedRelays() ?: listOf(relay)
        val store get() = AmberDesktop.store(acc.npub)

        val kind = when {
            bunkerRequest is BunkerRequestSign -> bunkerRequest.event.kind
            type in nip44v3SignerTypes -> bunkerRequest.nip44v3Kind()
            else -> null
        }
        val relayHost = if (bunkerRequest is BunkerRequestSign && kind == RELAY_AUTH_KIND) relayAuthHost(bunkerRequest.event.tags) else ""
    }

    private suspend fun reply(a: AdmittedRequest, result: String?, error: String? = null): Boolean = sendResponse(a.acc, a.signerPrivKey, a.event.pubKey, a.encryptionType, BunkerResponse(a.bunkerRequest.id, result, error), a.relays, incomingRelay = a.relay)

    private suspend fun switchRelays(a: AdmittedRequest, result: String?) {
        val current = a.senderConnection ?: return
        if (reply(a, result)) {
            a.store.upsert(current.copy(app = current.app.copy(relays = BunkerRelays.defaultRelays().map { it.url })))
            checkForNewRelaysAndUpdateAllFilters(shouldReconnect = true)
        }
    }

    private suspend fun logout(a: AdmittedRequest) {
        val current = a.senderConnection ?: return
        if (reply(a, Nip46Step.Logout.RESULT)) {
            a.store.delete(current.app.key)
            checkForNewRelaysAndUpdateAllFilters()
        }
    }

    private suspend fun refuseUpFront(a: AdmittedRequest, step: Nip46Step.Refuse) {
        a.store.addLog(a.relay.url, "bunker", step.log)
        if (step.recordRejected) a.store.addHistory(HistoryRecord(a.event.pubKey, a.type.toString(), a.kind, TimeUtils.now(), false))
        reply(a, "", step.error)
    }

    private suspend fun answerOrQueue(a: AdmittedRequest) {
        if (deferredByLockMidRequest(a.event)) return
        val computed = computeOrRefuse(a) ?: return

        val encryptedContent = if (a.type in contentScopedSignerTypes) EncryptedContent.classify(computed.preview) else null
        val permissionType = lookupPermission(a.store, a.event.pubKey, a.type, a.kind, encryptedContent, a.relayHost)
        when (storedDecision(a, permissionType)) {
            true -> {
                if (deferredByLockMidRequest(a.event)) return
                a.store.addHistory(HistoryRecord(a.event.pubKey, a.type.toString(), a.kind, TimeUtils.now(), true))
                a.app?.let { a.store.upsert(it.copy(app = it.app.copy(lastUsed = TimeUtils.now()))) }
                val preview = if (a.type == SignerType.SIGN_EVENT) eventPreviewFromJson(computed.result.ifBlank { computed.preview }) else null
                notifyAutoSigned(a.acc, a.app, a.event.pubKey, a.type, a.kind, preview)
                reply(a, computed.result)
            }
            false -> {
                a.store.addHistory(HistoryRecord(a.event.pubKey, a.type.toString(), a.kind, TimeUtils.now(), false))
                reply(a, "", "user rejected")
            }
            null -> addPending(pendingRequest(a, computed, encryptedContent))
        }
    }

    private fun deferredByLockMidRequest(event: Event): Boolean {
        if (!PassphraseLock.isLocked()) return false
        deferUntilUnlock(event)
        return true
    }

    private fun storedDecision(a: AdmittedRequest, permissionType: AppPermissionRecord?): Boolean? {
        if (a.type == SignerType.CONNECT) return null
        return isRemembered(a.app?.app?.signPolicy, permissionType)
    }

    private suspend fun computeOrRefuse(a: AdmittedRequest): ComputedResult? = try {
        computeResult(a.bunkerRequest, a.type, a.acc)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        a.store.addLog(a.relay.url, "bunker", "Rejecting request that cannot be fulfilled: ${e.message}")
        val error = if (a.type == SignerType.NIP44_V3_DECRYPT) NIP44V3_DECRYPT_FAILED else "could not process the request"
        reply(a, "", error)
        null
    }

    private fun pendingRequest(a: AdmittedRequest, computed: ComputedResult, encryptedContent: EncryptedContent?): PendingBunkerRequest {
        val request = a.bunkerRequest
        val name = a.app?.app?.name?.let(::sanitizeAppName)?.ifBlank { null } ?: a.event.pubKey.toShortenHex()
        return PendingBunkerRequest(
            request = request,
            type = a.type,
            account = a.acc,
            localKey = a.event.pubKey,
            relays = a.relays,
            appName = name,
            requestedPermissions = if (request is BunkerRequestConnect) parseConnectPermissionsParam(request.permissions) else emptyList(),
            kind = a.kind,
            preview = computed.preview,
            sealPreview = computed.sealPreview,
            result = computed.result,
            encryptionType = a.encryptionType,
            signerPrivKey = a.signerPrivKey,
            encryptedContent = encryptedContent,
            nip44v3Scope = if (a.type in nip44v3SignerTypes) request.nip44v3Scope() else "",
            relayHost = a.relayHost,
            expiresAt = minOf(TimeUtils.now() + PENDING_TTL_SECONDS, a.event.expiration() ?: Long.MAX_VALUE),
            existingDeleteAfter = a.app?.app?.deleteAfter ?: 0L,
            requestRelay = a.relay,
        )
    }

    companion object {
        const val PENDING_TTL_SECONDS = 10 * 60L
    }
}

internal fun parseConnectPermissionsParam(permissions: String?): List<Permission> = parseRequestedPermissions(permissions.orEmpty()) { it.containsNip() }.map { Permission(it.type, it.kind, checked = false) }

fun AppRecord.localPubKey(): String = if (localKey.isNotEmpty()) localPubKeyFromPrivKey(localKey) else ""

private fun AppWithPermissions.toNip46Connection() = Nip46Connection(
    key = app.key,
    localKey = app.localKey,
    secret = app.secret,
    useSecret = app.useSecret,
    isConnected = app.isConnected,
    isExpired = app.isExpired(),
)

internal fun lookupPermission(
    store: AccountStore,
    appKey: String,
    type: SignerType,
    kind: Int?,
    encryptedContent: EncryptedContent?,
    relayHost: String,
): AppPermissionRecord? = when (type) {
    SignerType.SIGN_EVENT if kind == RELAY_AUTH_KIND -> store.lookup.getRelayAuthPermission(appKey, relayHost)

    else -> permissionLookupOrder(
        type,
        kind,
        contentType = if (type in contentScopedSignerTypes) type.contentPermissionType(encryptedContent) else null,
        signNip = if (type == SignerType.SIGN_EVENT) kind?.kindToNip()?.toIntOrNull() else null,
    ).firstNotNullOfOrNull { store.lookup.getPermission(appKey, it.type, it.kind) }
}
