package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.LogEntity
import com.greenart7c3.nostrsigner.models.Account
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip04Dm.crypto.EncryptedInfo
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

object RemoteBunkerClient {
    private const val TIMEOUT_MS = 30_000L
    private const val PUBLISH_MAX_RETRIES = 5
    private const val PUBLISH_INITIAL_DELAY_MS = 200L
    private const val PUBLISH_MAX_DELAY_MS = 3_200L

    private lateinit var accountRepository: AccountRepository
    private lateinit var appScope: CoroutineScope
    private lateinit var relayClientProvider: () -> RelayClient
    internal lateinit var proxySubscriptionProvider: () -> ProxyResponseSubscription
    private var settingsStore: SettingsStore? = null
    private var ensureTransportReady: suspend () -> Boolean = { true }

    private val pending = ConcurrentHashMap<String, CompletableDeferred<BunkerResponse>>()

    fun install(
        accountRepository: AccountRepository,
        appScope: CoroutineScope,
        relayClientProvider: () -> RelayClient,
        proxySubscriptionProvider: () -> ProxyResponseSubscription,
        settingsStore: SettingsStore? = null,
        ensureTransportReady: suspend () -> Boolean = { true },
    ) {
        this.accountRepository = accountRepository
        this.appScope = appScope
        this.relayClientProvider = relayClientProvider
        this.proxySubscriptionProvider = proxySubscriptionProvider
        this.settingsStore = settingsStore
        this.ensureTransportReady = ensureTransportReady
    }

    fun deliverResponse(response: BunkerResponse) {
        val deferred = pending.remove(response.id) ?: return
        deferred.complete(response)
    }

    suspend fun request(
        account: Account,
        method: String,
        params: List<String>,
        timeoutMs: Long = TIMEOUT_MS,
    ): BunkerResponse? {
        val proxy = account.proxy ?: error("request() called on a non-proxy account")
        if (proxy.relays.isEmpty() || !isNetworkAllowed()) return null
        if (!ensureTransportReady()) return null

        proxySubscriptionProvider().ensureSubscribedFor(account)
        relayClientProvider().ensureConnected()

        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<BunkerResponse>()
        pending[id] = deferred

        return try {
            val event = buildRequestEvent(account.signer, proxy.remoteSignerPubkey, id, method, params)
            recordLog(account.npub, proxy.remoteSignerPubkey, "method=$method id=$id")
            val publishJob = appScope.launch {
                val published = publishWithAuthRetry(event, proxy.relays.toSet())
                if (!published) {
                    AmberLog.w(Amber.TAG, "Failed to publish bunker proxy request id=$id")
                    recordLog(account.npub, proxy.remoteSignerPubkey, "publish failed for $method id=$id")
                }
            }
            val response = withTimeoutOrNull(timeoutMs) { deferred.await() }
            publishJob.cancel()
            if (response == null) {
                AmberLog.w(Amber.TAG, "Bunker proxy request timed out id=$id method=$method")
                recordLog(account.npub, proxy.remoteSignerPubkey, "timeout for $method id=$id")
            }
            response
        } finally {
            pending.remove(id)
        }
    }

    internal suspend fun rawRequest(
        localSigner: NostrSignerInternal,
        remotePubkey: String,
        relays: List<NormalizedRelayUrl>,
        method: String,
        params: List<String>,
        timeoutMs: Long = TIMEOUT_MS,
    ): BunkerResponse? {
        if (relays.isEmpty() || !isNetworkAllowed()) return null
        if (!ensureTransportReady()) return null
        relayClientProvider().ensureConnected()
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<BunkerResponse>()
        pending[id] = deferred
        return try {
            val event = buildRequestEvent(localSigner, remotePubkey, id, method, params)
            val publishJob = appScope.launch {
                publishWithAuthRetry(event, relays.toSet())
            }
            val response = withTimeoutOrNull(timeoutMs) { deferred.await() }
            publishJob.cancel()
            response
        } finally {
            pending.remove(id)
        }
    }

    suspend fun <T : Event> remoteSignEvent(account: Account, template: EventTemplate<T>): Event {
        val proxy = account.proxy ?: error("remoteSignEvent on non-proxy account")
        val unsignedJson = unsignedEventJson(template.kind, template.content, template.tags, template.createdAt, proxy.remotePubkey)
        val response = request(account, "sign_event", listOf(unsignedJson))
            ?: throw RemoteBunkerException("bunker timeout: sign_event")
        return Event.fromJson(response.requireResult("sign_event"))
    }

    suspend fun remoteSignEventSync(
        account: Account,
        createdAt: Long,
        kind: Int,
        tags: Array<Array<String>>,
        content: String,
    ): Event {
        val proxy = account.proxy ?: error("remoteSignEventSync on non-proxy account")
        val unsignedJson = unsignedEventJson(kind, content, tags, createdAt, proxy.remotePubkey)
        val response = request(account, "sign_event", listOf(unsignedJson))
            ?: throw RemoteBunkerException("bunker timeout: sign_event")
        return Event.fromJson(response.requireResult("sign_event"))
    }

    suspend fun remoteEncrypt(
        account: Account,
        plainText: String,
        toPublicKey: String,
        useNip44: Boolean,
    ): String {
        val method = if (useNip44) "nip44_encrypt" else "nip04_encrypt"
        val response = request(account, method, listOf(toPublicKey, plainText))
            ?: throw RemoteBunkerException("bunker timeout: $method")
        return response.requireResult(method)
    }

    suspend fun remoteDecrypt(
        account: Account,
        cipherText: String,
        fromPublicKey: String,
        useNip44: Boolean,
    ): String {
        val method = if (useNip44) "nip44_decrypt" else "nip04_decrypt"
        val response = request(account, method, listOf(fromPublicKey, cipherText))
            ?: throw RemoteBunkerException("bunker timeout: $method")
        return response.requireResult(method)
    }

    suspend fun remoteDecryptAuto(account: Account, cipherText: String, fromPublicKey: String): String = remoteDecrypt(
        account = account,
        cipherText = cipherText,
        fromPublicKey = fromPublicKey,
        useNip44 = !EncryptedInfo.isNIP04(cipherText),
    )

    suspend fun remoteDecryptZapEvent(account: Account, eventJson: String): String {
        val response = request(account, "decrypt_zap_event", listOf(account.proxy!!.remotePubkey, eventJson))
            ?: throw RemoteBunkerException("bunker timeout: decrypt_zap_event")
        return response.requireResult("decrypt_zap_event")
    }

    suspend fun remoteSignPsbt(account: Account, psbtHex: String): String {
        val response = request(account, "sign_psbt", listOf(psbtHex))
            ?: throw RemoteBunkerException("bunker timeout: sign_psbt")
        return response.requireResult("sign_psbt")
    }

    private fun isNetworkAllowed(): Boolean = !BuildFlavorChecker.isOfflineFlavor() && settingsStore?.settings?.killSwitch?.value != true

    private suspend fun buildRequestEvent(
        signer: NostrSignerInternal,
        remotePubkey: String,
        id: String,
        method: String,
        params: List<String>,
    ): Event {
        val payload = buildJsonObject {
            put("id", id)
            put("method", method)
            putJsonArray("params") { params.forEach { add(it) } }
        }.toString()
        val encrypted = try {
            signer.nip44Encrypt(payload, remotePubkey)
        } catch (e: Exception) {
            AmberLog.w(Amber.TAG, "NIP-44 encrypt to bunker failed; falling back to NIP-04", e)
            signer.nip04Encrypt(payload, remotePubkey)
        }
        return signer.signerSync.sign(
            createdAt = TimeUtils.now(),
            kind = NostrConnectEvent.KIND,
            tags = arrayOf(arrayOf("p", remotePubkey)),
            content = encrypted,
        )
    }

    private suspend fun recordLog(npub: String, remotePubkey: String, message: String) {
        accountRepository.getLogDatabase(npub).dao().insertLogIfEnabled(
            LogEntity(
                id = 0,
                url = remotePubkey,
                type = "bunker proxy request",
                message = message,
                time = System.currentTimeMillis(),
            ),
        )
    }

    private fun BunkerResponse.requireResult(method: String): String {
        if (!error.isNullOrBlank()) {
            throw RemoteBunkerException("bunker error for $method: $error")
        }
        return result ?: throw RemoteBunkerException("bunker returned null result for $method")
    }

    private fun unsignedEventJson(
        kind: Int,
        content: String,
        tags: Array<Array<String>>,
        createdAt: Long,
        pubKey: String,
    ): String = buildJsonObject {
        put("kind", kind)
        put("content", content)
        putJsonArray("tags") {
            tags.forEach { tag ->
                addJsonArray { tag.forEach { add(it) } }
            }
        }
        put("created_at", createdAt)
        put("pubkey", pubKey)
    }.toString()

    private suspend fun publishWithAuthRetry(
        event: Event,
        relays: Set<NormalizedRelayUrl>,
        maxRetries: Int = PUBLISH_MAX_RETRIES,
        initialDelayMs: Long = PUBLISH_INITIAL_DELAY_MS,
        maxDelayMs: Long = PUBLISH_MAX_DELAY_MS,
    ): Boolean {
        var currentDelay = initialDelayMs
        repeat(maxRetries) { attempt ->
            if (attempt > 0) delay(currentDelay)
            val ok = relayClientProvider().client.publishAndConfirm(
                event = event,
                relayList = relays,
                timeoutInSeconds = 5,
                untilFirstAccept = true,
            )
            if (ok) return true
            if (attempt < maxRetries - 1) {
                currentDelay = (currentDelay * 2).coerceAtMost(maxDelayMs)
            }
        }
        return false
    }
}

object RemoteBunkerPairing {
    fun registerTransientAuthSigner(signer: NostrSignerInternal) {
        RemoteBunkerClient.proxySubscriptionProvider().registerTransientAuthSigner(signer)
    }

    fun unregisterTransientAuthSigner(signer: NostrSignerInternal) {
        RemoteBunkerClient.proxySubscriptionProvider().unregisterTransientAuthSigner(signer)
    }

    fun registerTransientLogin(localPrivKey: ByteArray, expectedRemotePubkey: String) {
        RemoteBunkerClient.proxySubscriptionProvider().registerTransientLogin(localPrivKey, expectedRemotePubkey)
    }

    fun subscribeForLocalKey(localPubHex: String, relays: List<NormalizedRelayUrl>) {
        RemoteBunkerClient.proxySubscriptionProvider().subscribeForLocalKey(localPubHex, relays)
    }

    suspend fun awaitInitialConnect(
        localKeyPair: KeyPair,
        relays: List<NormalizedRelayUrl>,
        secret: String,
        timeoutMs: Long,
    ): String? = RemoteBunkerClient.proxySubscriptionProvider().awaitInitialConnect(localKeyPair, relays, secret, timeoutMs)

    fun clearTransient(localPubHex: String) {
        RemoteBunkerClient.proxySubscriptionProvider().clearTransient(localPubHex)
    }

    suspend fun connect(
        localSigner: NostrSignerInternal,
        remotePubkey: String,
        relays: List<NormalizedRelayUrl>,
        secret: String,
        permissions: String,
    ): BunkerResponse? {
        val params = buildList {
            add(remotePubkey)
            if (secret.isNotEmpty() || permissions.isNotEmpty()) add(secret)
            if (permissions.isNotEmpty()) add(permissions)
        }
        return RemoteBunkerClient.rawRequest(localSigner, remotePubkey, relays, "connect", params)
    }

    suspend fun getPublicKey(
        localSigner: NostrSignerInternal,
        remotePubkey: String,
        relays: List<NormalizedRelayUrl>,
    ): BunkerResponse? = RemoteBunkerClient.rawRequest(localSigner, remotePubkey, relays, "get_public_key", emptyList())
}

class RemoteBunkerException(message: String) : RuntimeException(message)
