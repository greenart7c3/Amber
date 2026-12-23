package com.greenart7c3.nostrsigner.service

import android.content.Context
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.models.Account
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.Message
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip01Core.tags.people.taggedUsers
import com.vitorpamplona.quartz.nip04Dm.crypto.EncryptedInfo
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class ProxyResponseSubscription(
    val client: NostrClient,
    val appContext: Context,
    private val scope: CoroutineScope,
    private val ensureConnected: () -> Unit = {},
    private val onSubscribedRelaysChanged: (Set<NormalizedRelayUrl>) -> Unit = {},
    private val onFilterUpdated: suspend () -> Unit = {},
) : RelayConnectionListener {
    private val subIds = ConcurrentHashMap<String, String>()
    private val relaysBySubKey = ConcurrentHashMap<String, Set<NormalizedRelayUrl>>()
    private val refreshMutex = Mutex()
    private var closeGeneration = 0L
    private val transientLogins = ConcurrentHashMap<String, TransientLogin>()
    private val pendingInitialConnect = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val proxyAccountsByLocalPub = ConcurrentHashMap<String, Account>()
    private val _subscribedRelays = MutableStateFlow<Set<NormalizedRelayUrl>>(emptySet())
    val subscribedRelays: StateFlow<Set<NormalizedRelayUrl>> = _subscribedRelays.asStateFlow()

    val transientAuthSigners: MutableSet<NostrSignerInternal> = ConcurrentHashMap.newKeySet()

    fun registerTransientAuthSigner(signer: NostrSignerInternal) {
        transientAuthSigners.add(signer)
    }

    fun unregisterTransientAuthSigner(signer: NostrSignerInternal) {
        transientAuthSigners.remove(signer)
    }

    internal fun resolveForTaggedKey(localPubHex: String): Account? = proxyAccountsByLocalPub[localPubHex]

    private data class TransientLogin(
        val expectedRemotePubkey: String,
        val secret: String,
        val signer: NostrSignerInternal,
        val localPubHex: String,
    )

    init {
        client.addConnectionListener(this)
    }

    override suspend fun onIncomingMessage(relay: IRelayClient, msgStr: String, msg: Message) {
        if (msg is EventMessage && subIds.containsValue(msg.subId)) {
            handleEvent(msg.event, relay.url.url)
        }
        super.onIncomingMessage(relay, msgStr, msg)
    }

    private fun handleEvent(event: Event, relayUrl: String) {
        if (event.kind != NostrConnectEvent.KIND || !event.verify()) return
        val taggedKey = event.taggedUsers().firstOrNull()?.pubKey ?: return

        scope.launch {
            transientLogins[taggedKey]?.let { transient ->
                if (transient.expectedRemotePubkey.isNotEmpty() && event.pubKey != transient.expectedRemotePubkey) {
                    return@launch
                }
                handleViaSigner(event, transient.signer, transient.secret, relayUrl, transient.localPubHex)
                return@launch
            }

            val account = resolveForTaggedKey(taggedKey) ?: return@launch
            val proxy = account.proxy ?: return@launch
            if (event.pubKey != proxy.remoteSignerPubkey) return@launch
            handleViaSigner(event, account.signer, "", relayUrl, taggedKey)
        }
    }

    private suspend fun handleViaSigner(
        event: Event,
        signer: NostrSignerInternal,
        secret: String,
        relayUrl: String,
        localPubHex: String,
    ) {
        val decrypted = decryptResponse(event, signer, relayUrl) ?: return
        val jsonObj = runCatching { Json.parseToJsonElement(decrypted).jsonObject }.getOrNull()
        val method = jsonObj?.let { (it["method"] as? JsonPrimitive)?.content }
        if (method != null) {
            if (method == "connect" && connectRequestMatchesSecret(jsonObj, secret)) {
                completePendingConnect(localPubHex, event.pubKey)
            }
            return
        }

        val response = runCatching { OptimizedJsonMapper.fromJsonTo<BunkerResponse>(decrypted) }.getOrNull() ?: return
        RemoteBunkerClient.deliverResponse(response)
        if (response.error.isNullOrBlank() && matchesExpectedConnectResult(response.result, secret)) {
            completePendingConnect(localPubHex, event.pubKey)
        }
    }

    private fun connectRequestMatchesSecret(jsonObj: JsonObject, secret: String): Boolean {
        if (secret.isEmpty()) return true
        val params = runCatching { jsonObj["params"]?.jsonArray }.getOrNull() ?: return false
        return (params.getOrNull(1) as? JsonPrimitive)?.content == secret
    }

    private fun matchesExpectedConnectResult(result: String?, secret: String): Boolean = if (secret.isNotEmpty()) {
        result == secret
    } else {
        result == "ack" || !result.isNullOrBlank()
    }

    private suspend fun decryptResponse(
        event: Event,
        signer: NostrSignerInternal,
        relayUrl: String,
    ): String? = try {
        if (EncryptedInfo.isNIP04(event.content)) {
            signer.nip04Decrypt(event.content, event.pubKey)
        } else {
            signer.nip44Decrypt(event.content, event.pubKey)
        }
    } catch (e: Exception) {
        AmberLog.w(Amber.TAG, "Proxy response decrypt failed on $relayUrl: ${e.message}", e)
        null
    }

    private fun completePendingConnect(localPubHex: String, remotePubkey: String) {
        pendingInitialConnect.remove(localPubHex)?.complete(remotePubkey)
    }

    fun subscribeForLocalKey(localPubHex: String, relays: List<NormalizedRelayUrl>) {
        if (BuildFlavorChecker.isOfflineFlavor() || relays.isEmpty()) return
        val subKey = "transient_$localPubHex"
        synchronized(subIds) {
            val subId = subIds.getOrPut(subKey) { UUID.randomUUID().toString() }
            relaysBySubKey[subKey] = relays.toSet()
            client.subscribe(
                subId,
                relays.associateWith {
                    listOf(
                        Filter(
                            kinds = listOf(NostrConnectEvent.KIND),
                            tags = mapOf("p" to listOf(localPubHex)),
                            since = TimeUtils.now() - LOOKBACK_SECONDS,
                        ),
                    )
                },
            )
            publishSubscribedRelays()
        }
        ensureConnected()
    }

    suspend fun awaitInitialConnect(
        localKeyPair: KeyPair,
        relays: List<NormalizedRelayUrl>,
        secret: String,
        timeoutMs: Long,
    ): String? {
        val localPub = localKeyPair.pubKey.toHexKey()
        val signer = NostrSignerInternal(localKeyPair)
        val deferred = CompletableDeferred<String>()
        pendingInitialConnect[localPub] = deferred
        transientLogins[localPub] = TransientLogin(
            expectedRemotePubkey = "",
            secret = secret,
            signer = signer,
            localPubHex = localPub,
        )
        subscribeForLocalKey(localPub, relays)
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
    }

    fun registerTransientLogin(localPrivKey: ByteArray, expectedRemotePubkey: String) {
        val signer = NostrSignerInternal(KeyPair(privKey = localPrivKey))
        val localPubHex = signer.keyPair.pubKey.toHexKey()
        transientLogins[localPubHex] = TransientLogin(
            expectedRemotePubkey = expectedRemotePubkey,
            secret = "",
            signer = signer,
            localPubHex = localPubHex,
        )
    }

    fun clearTransient(localPubHex: String) {
        transientLogins.remove(localPubHex)
        pendingInitialConnect.remove(localPubHex)
        val subKey = "transient_$localPubHex"
        synchronized(subIds) {
            subIds.remove(subKey)?.let { client.unsubscribe(it) }
            relaysBySubKey.remove(subKey)
            publishSubscribedRelays()
        }
    }

    suspend fun ensureSubscribedFor(account: Account) {
        if (account.proxy == null) return
        val localPub = account.signer.keyPair.pubKey.toHexKey()
        if (proxyAccountsByLocalPub[localPub] == null) {
            updateFilter()
        }
    }

    suspend fun updateFilter() {
        val generationAtCall = synchronized(subIds) { closeGeneration }
        var updated = false
        refreshMutex.withLock {
            if (BuildFlavorChecker.isOfflineFlavor()) return@withLock
            if (generationAtCall != synchronized(subIds) { closeGeneration }) return@withLock
            val proxyAccounts = AccountStorage.all(appContext).filter { it.proxy?.relays?.isNotEmpty() == true }
            val since = TimeUtils.now() - LOOKBACK_SECONDS

            synchronized(subIds) {
                if (generationAtCall != closeGeneration) return@withLock
                applyProxySubscriptions(proxyAccounts, since)
                updated = true
            }
        }
        if (updated) {
            onFilterUpdated()
        }
    }

    private fun applyProxySubscriptions(proxyAccounts: List<Account>, since: Long) {
        val activeSubKeys = subIds.keys.filter { it.startsWith("transient_") }.toMutableSet()
        val activeLocalPubs = mutableSetOf<String>()

        proxyAccounts.forEach { account ->
            val proxy = account.proxy ?: return@forEach
            val localPub = account.signer.keyPair.pubKey.toHexKey()
            proxyAccountsByLocalPub[localPub] = account
            activeLocalPubs.add(localPub)
            val subKey = "proxy_${account.npub}"
            activeSubKeys.add(subKey)
            relaysBySubKey[subKey] = proxy.relays.toSet()
            val subId = subIds.getOrPut(subKey) { UUID.randomUUID().toString() }
            client.subscribe(
                subId,
                proxy.relays.associateWith {
                    listOf(
                        Filter(
                            kinds = listOf(NostrConnectEvent.KIND),
                            tags = mapOf("p" to listOf(localPub)),
                            authors = listOf(proxy.remoteSignerPubkey),
                            since = since,
                        ),
                    )
                },
            )
        }

        if (activeLocalPubs.isNotEmpty()) {
            ensureConnected()
        }

        val stale = subIds.keys.filter { it !in activeSubKeys }
        for (subKey in stale) {
            subIds.remove(subKey)?.let { client.unsubscribe(it) }
            relaysBySubKey.remove(subKey)
        }
        proxyAccountsByLocalPub.keys.retainAll(activeLocalPubs)
        publishSubscribedRelays()
    }

    fun closeAllSubs() {
        synchronized(subIds) {
            closeGeneration++
            subIds.values.forEach { client.unsubscribe(it) }
            subIds.clear()
            relaysBySubKey.clear()
            proxyAccountsByLocalPub.clear()
            publishSubscribedRelays()
        }
    }

    private fun publishSubscribedRelays() {
        val relays = relaysBySubKey.values.flatten().toSet()
        _subscribedRelays.value = relays
        onSubscribedRelaysChanged(relays)
    }

    private companion object {
        const val LOOKBACK_SECONDS = 60L
    }
}
