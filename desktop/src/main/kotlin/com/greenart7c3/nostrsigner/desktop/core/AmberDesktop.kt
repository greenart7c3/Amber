package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer
import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.d_local_bunker_port_in_use
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.auth.RelayAuthenticator
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocketListener
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebsocketBuilder
import com.vitorpamplona.quartz.nip04Dm.crypto.Nip04
import com.vitorpamplona.quartz.nip44Encryption.Nip44
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.StringResource

object AmberDesktop {
    const val TAG = "Amber"

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        AmberLogger.e("AmberCoroutine", "Caught exception: ${throwable.message}", throwable)
    }

    val applicationIOScope = CoroutineScope(Dispatchers.IO + SupervisorJob() + exceptionHandler)

    private val socketBuilder = object : WebsocketBuilder {
        override fun build(url: NormalizedRelayUrl, out: WebSocketListener) = OkHttpWebSocket(url, RelayHttpClients::clientFor, out)

        override fun canConnect(url: NormalizedRelayUrl): Boolean = when {
            LocalRelays.isLocal(url) -> true
            settings.torMode == TorMode.BUILTIN -> TorManager.isRunning.value && TorManager.socksPort.value > 0
            else -> true
        }
    }

    val client: NostrClient by lazy { NostrClient(socketBuilder, applicationIOScope) }

    fun newClient(scope: CoroutineScope = applicationIOScope): NostrClient = NostrClient(socketBuilder, scope)

    private val authCoordinator by lazy {
        RelayAuthenticator(client, applicationIOScope) { _, event, _ ->
            if (PassphraseLock.isLocked()) return@RelayAuthenticator emptyList()
            accounts().mapNotNull { account ->
                runCatching { account.signer.sign(event) }.onFailure { e ->
                    AmberLogger.e("AmberDesktop", "NIP-42 auth signing failed for ${account.npub}", e)
                }.getOrNull()
            }
        }
    }

    val engine: BunkerEngine by lazy {
        authCoordinator
        BunkerEngine(client, applicationIOScope)
    }

    private val stores = ConcurrentHashMap<String, AccountStore>()
    private val accountCache = ConcurrentHashMap<String, DesktopAccount>()

    fun store(npub: String): AccountStore {
        stores[npub]?.let { return it }
        if (!DesktopMasterKey.isMasterKeyAvailable()) return AccountStore.lockedEmpty(npub)
        return loadAndCacheStore(npub)
    }

    private fun loadAndCacheStore(npub: String): AccountStore {
        val candidate = AccountStore(npub)
        if (candidate.loadedWhileLocked || !DesktopMasterKey.isMasterKeyAvailable()) {
            candidate.detach()
            return AccountStore.lockedEmpty(npub)
        }
        val installed = stores.compute(npub) { _, existing ->
            when {
                existing != null -> existing
                !DesktopMasterKey.isMasterKeyAvailable() -> null
                else -> candidate
            }
        }
        if (installed !== candidate) candidate.detach()
        return installed ?: AccountStore.lockedEmpty(npub)
    }

    suspend fun account(npub: String): DesktopAccount? {
        accountCache[npub]?.let { return it }
        val loaded = AccountManager.loadAccount(npub) ?: return null
        return accountCache.putIfAbsent(npub, loaded) ?: loaded
    }

    suspend fun accounts(): List<DesktopAccount> = AccountsStore.accounts.value.mapNotNull { account(it.npub) }

    fun loadedAccount(npub: String): DesktopAccount? = accountCache[npub]

    fun flushVolatileStores() {
        stores.values.forEach { it.flushVolatile() }
    }

    fun evictAccount(npub: String) {
        val evicted = accountCache.remove(npub)
        stores.remove(npub)?.detach()
        evicted?.let { wipe(listOf(it)) }
    }

    fun evictAllAccounts() {
        val evictedStores = stores.keys.mapNotNull { stores.remove(it) }
        evictedStores.forEach { it.detach() }
        val evicted = accountCache.values.toList()
        accountCache.clear()
        wipe(evicted)
    }

    private fun wipe(accounts: List<DesktopAccount>) {
        Nip44.clearCache()
        Nip04.clearCache()
        accounts.forEach { it.wipe() }
    }

    fun rewriteAllStores() {
        AccountsStore.accounts.value.forEach { store(it.npub).rewriteAll() }
    }

    fun loadAllStores() {
        AccountsStore.accounts.value.forEach { store(it.npub) }
    }

    val settings: DesktopSettings get() = SettingsStore.settings.value

    fun newBunkerRelays(): List<NormalizedRelayUrl> = buildList {
        val local = if (settings.localBunkerServer) LocalBunkerRelay.relayUrl() else null
        if (local != null) add(local)
        addAll(BunkerRelays.defaultRelays())
    }.distinct()
}

object BunkerRelays {
    private val settings: DesktopSettings get() = AmberDesktop.settings

    fun defaultRelays(): List<NormalizedRelayUrl> = settings.normalizedDefaultRelays()

    fun localBunkerPort(): Int = settings.localBunkerPort ?: if (BuildVariant.isDebug) LocalRelayServer.DEBUG_PORT else LocalRelayServer.DEFAULT_PORT

    fun changeLocalBunkerPort(newPort: Int): StringResource? {
        val current = RelayUrlNormalizer.normalizeOrNull("ws://127.0.0.1:${localBunkerPort()}/") ?: return null
        val inUse = AccountsStore.accounts.value.any { record ->
            AmberDesktop.store(record.npub).apps.value.any { app -> app.app.normalizedRelays().contains(current) }
        }
        if (inUse) return Res.string.d_local_bunker_port_in_use
        SettingsStore.update { it.copy(localBunkerPort = newPort) }
        LocalBunkerRelay.stop()
        applyLocalBunkerServerSetting()
        return null
    }

    fun approvedRelaySenders(): Set<String> {
        if (PassphraseLock.isLocked() || !DesktopMasterKey.isMasterKeyAvailable()) {
            return LockedConnectionIndex.approvedPubKeys()
        }
        return buildSet {
            AccountsStore.accounts.value.forEach { record ->
                AmberDesktop.store(record.npub).apps.value.forEach { app ->
                    if (!app.app.isExpired()) {
                        add(app.app.key)
                        if (app.app.localKey.isNotEmpty()) add(app.app.localPubKey())
                    }
                }
            }
        }
    }

    fun applyLocalBunkerServerSetting() {
        if (settings.localBunkerServer) {
            LocalBunkerRelay.start(localBunkerPort())
        } else {
            LocalBunkerRelay.stop()
        }
        RelayConnections.redialRelays()
    }

    fun savedRelays(npub: String): Set<NormalizedRelayUrl> = buildSet {
        AmberDesktop.store(npub).apps.value.forEach { addAll(it.app.normalizedRelays()) }
        if (isEmpty()) addAll(defaultRelays())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun connectionRelayOwnersFlow(): Flow<Map<NormalizedRelayUrl, List<DesktopRelayOwner>>> = AccountsStore.accounts.flatMapLatest { records ->
        if (records.isEmpty()) {
            flowOf(emptyMap())
        } else {
            combine(records.map { AmberDesktop.store(it.npub).apps }) { perAccount ->
                val ownersByRelay = linkedMapOf<NormalizedRelayUrl, MutableSet<DesktopRelayOwner>>()
                records.forEachIndexed { index, record ->
                    val accountLabel = record.name.ifBlank { record.npub.toShortenHex() }
                    perAccount[index].forEach { entry ->
                        val app = entry.app
                        if (app.isExpired()) return@forEach
                        val relays = app.normalizedRelays().ifEmpty {
                            if (app.localKey.isNotEmpty()) savedRelays(record.npub).toList() else emptyList()
                        }
                        if (relays.isEmpty()) return@forEach
                        val owner = DesktopRelayOwner(
                            accountNpub = record.npub,
                            accountLabel = accountLabel,
                            appKey = app.key,
                            appName = app.name.ifBlank { app.key.toShortenHex() },
                        )
                        relays.forEach { relay ->
                            ownersByRelay.getOrPut(relay) { linkedSetOf() }.add(owner)
                        }
                    }
                }
                ownersByRelay.mapValues { it.value.toList() }
            }
        }
    }
}

data class DesktopRelayOwner(
    val accountNpub: String,
    val accountLabel: String,
    val appKey: String,
    val appName: String,
)

object RelayConnections {
    private val settings: DesktopSettings get() = AmberDesktop.settings
    private val client: NostrClient get() = AmberDesktop.client
    private val engine: BunkerEngine get() = AmberDesktop.engine
    private val applicationIOScope: CoroutineScope get() = AmberDesktop.applicationIOScope

    private val resetMutex = Mutex()

    @Volatile
    var intentionalDisconnectTime = 0L
        private set

    fun disconnectIntentionally() {
        intentionalDisconnectTime = System.currentTimeMillis()
        client.disconnect()
    }

    internal fun resetIntentionalDisconnectTime() {
        intentionalDisconnectTime = 0L
    }

    fun applyTorSettings() {
        if (settings.torMode == TorMode.BUILTIN) {
            TorManager.start(applicationIOScope)
        } else {
            TorManager.stop(applicationIOScope)
        }
        redialRelays()
    }

    suspend fun resetRelayConnections() = resetMutex.withLock {
        if (PassphraseLock.isLocked() && !LockedConnectionIndex.hasEntries()) return@withLock
        NetworkConnectivity.clearOffline()
        RelayHealthTracker.reset()
        disconnectIntentionally()
        client.resetBackoff()
        client.connect()
        engine.updateFilter()
    }

    fun redialRelays() {
        if (PassphraseLock.isLocked() && !LockedConnectionIndex.hasEntries()) return
        applicationIOScope.launch {
            resetRelayConnections()
        }
    }

    @Volatile
    private var torObserverStarted = false

    fun startTor() {
        if (torObserverStarted) return
        torObserverStarted = true
        applicationIOScope.launch {
            var wasRunning = TorManager.isRunning.value
            TorManager.isRunning.collect { running ->
                if (running && !wasRunning && settings.torMode == TorMode.BUILTIN) {
                    AmberLogger.d(AmberDesktop.TAG, "Built-in Tor is up; refreshing relay connections")
                    redialRelays()
                }
                wasRunning = running
            }
        }
        if (settings.torMode == TorMode.BUILTIN) {
            TorManager.start(applicationIOScope)
        }
        Runtime.getRuntime().addShutdownHook(Thread { runCatching { TorManager.shutdown() } })
    }
}
