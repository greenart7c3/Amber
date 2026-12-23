package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.localPubKeyFromPrivKey
import com.greenart7c3.nostrsigner.common.relays.LocalRelayServer.Status
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppDirs
import com.greenart7c3.nostrsigner.desktop.core.AppPermissionRecord
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.COLD_START_LOCKED_REJECTION
import com.greenart7c3.nostrsigner.desktop.core.DesktopMasterKey
import com.greenart7c3.nostrsigner.desktop.core.DesktopSettings
import com.greenart7c3.nostrsigner.desktop.core.HistoryRecord
import com.greenart7c3.nostrsigner.desktop.core.LOCKED_REPLY_ERROR
import com.greenart7c3.nostrsigner.desktop.core.LocalBunkerRelay
import com.greenart7c3.nostrsigner.desktop.core.LockedConnectionIndex
import com.greenart7c3.nostrsigner.desktop.core.OsCredentialStore
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.PasswordStore
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.StoreGenerations
import com.greenart7c3.nostrsigner.desktop.core.WipeableAesKey
import com.greenart7c3.nostrsigner.desktop.core.recordActivity
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

private class InMemoryRecoverySecretStore : PasswordStore {
    private var value: String? = null

    override val description: String = "in-memory recovery test store"

    override fun load(): String? = value

    override fun store(secret: String): Boolean {
        value = secret
        return true
    }

    override fun delete() {
        value = null
    }
}

class DesktopLockBunkerRecoveryTest {
    companion object {
        private const val PASS = "recovery test passphrase 819"
        private val fastKdf = PassphraseLock.KdfParams(memoryKb = 1024, iterations = 1, parallelism = 1)
        private val masterKeyStore = InMemoryRecoverySecretStore()
        private val osSecretStore = InMemoryRecoverySecretStore()
        private val generations = HashMap<String, InMemoryRecoverySecretStore>()
        private val remoteRelay = RelayUrlNormalizer.normalizeOrNull("wss://relay.recovery.invalid/")!!
        private var savedBlobBytes: ByteArray? = null
        private var savedMasterKey: WipeableAesKey? = null
        private var savedMasterKeySource: String? = null
        private var savedLockStatus: PassphraseLock.Status = PassphraseLock.Status.DISABLED
        private var savedSettings: DesktopSettings = DesktopSettings()
        private var savedAccountNpubs: Set<String> = emptySet()

        @JvmStatic
        @BeforeClass
        fun isolateEnv() {
            val blob = File(AppDirs.dataDir, "master.key.enc")
            savedBlobBytes = if (blob.exists()) blob.readBytes() else null
            savedLockStatus = PassphraseLock.state.value
            savedSettings = SettingsStore.settings.value
            savedAccountNpubs = AccountsStore.accounts.value.mapTo(mutableSetOf()) { it.npub }
            savedMasterKeySource = DesktopMasterKey.passwordSourceDescription
            savedMasterKey = if (DesktopMasterKey.isMasterKeyAvailable() && (blob.exists() || savedMasterKeySource != null)) {
                runCatching { runBlocking { WipeableAesKey.copyOf(DesktopMasterKey.masterKeyForWrapping()) } }.getOrNull()
            } else {
                null
            }
            if (blob.exists()) blob.delete()
            PassphraseLock.state.value = PassphraseLock.Status.DISABLED
            DesktopMasterKey.osCredentialStoreFactory = { masterKeyStore }
            PassphraseLock.onKdfComplete = {}
            PassphraseLock.osSecretStore = osSecretStore
            PassphraseLock.targetKdfParams = fastKdf
            StoreGenerations.storeFor = { context -> generations.getOrPut(context) { InMemoryRecoverySecretStore() } }
            runBlocking {
                PassphraseLock.enable(PASS.toCharArray(), fastKdf)
            }
        }

        @JvmStatic
        @AfterClass
        fun restoreEnv() {
            LocalBunkerRelay.stop()
            LockedConnectionIndex.clear()
            LocalBunkerRelay.invalidateApprovedSenders()
            AmberDesktop.evictAllAccounts()
            val blob = File(AppDirs.dataDir, "master.key.enc")
            val previousBlob = savedBlobBytes
            if (previousBlob != null) {
                blob.writeBytes(previousBlob)
            } else {
                blob.delete()
            }
            val previousKey = savedMasterKey
            if (previousKey != null) {
                DesktopMasterKey.installMasterKey(previousKey, savedMasterKeySource ?: "restored test key")
            } else {
                DesktopMasterKey.clearMasterKey()
            }
            savedMasterKey = null
            PassphraseLock.state.value = savedLockStatus
            SettingsStore.update { savedSettings }
            DesktopMasterKey.osCredentialStoreFactory = ::OsCredentialStore
            PassphraseLock.onKdfComplete = System::gc
            PassphraseLock.autoLockDelayForMinutes = { it.minutes }
            PassphraseLock.osSecretStore = OsCredentialStore(account = PassphraseLock.OS_SECRET_ACCOUNT)
            PassphraseLock.targetKdfParams = PassphraseLock.KdfParams.recommended()
            StoreGenerations.storeFor = { context -> OsCredentialStore(account = "store-generation:$context") }
        }
    }

    private val publishedReplies = CopyOnWriteArrayList<Pair<Event, Set<NormalizedRelayUrl>>>()
    private val originalPublish = AmberDesktop.engine.publishReplyEvent
    private val originalDelay = AmberDesktop.engine.replyRetryInitialDelay

    @After
    fun tearDown() = runBlocking {
        AmberDesktop.engine.publishReplyEvent = originalPublish
        AmberDesktop.engine.replyRetryInitialDelay = originalDelay
        PassphraseLock.autoLockDelayForMinutes = { it.minutes }
        SettingsStore.update { it.copy(autoLockMinutes = savedSettings.autoLockMinutes) }
        LocalBunkerRelay.stop()
        LockedConnectionIndex.clear()
        if (PassphraseLock.isLocked()) {
            assertTrue(PassphraseLock.unlock(PASS.toCharArray()))
        }
        AccountsStore.accounts.value.map { it.npub }.filter { it !in savedAccountNpubs }.forEach(::purgeTestAccount)
        AmberDesktop.engine.pending.value = emptyList()
        AmberDesktop.engine.updateFilter()
        AmberDesktop.client.disconnect()
        publishedReplies.clear()
    }

    private fun interceptReplies() {
        publishedReplies.clear()
        AmberDesktop.engine.replyRetryInitialDelay = 1.milliseconds
        AmberDesktop.engine.publishReplyEvent = { event, relays ->
            publishedReplies += event to relays
            true
        }
    }

    private suspend fun signedRequest(
        client: NostrSignerInternal,
        connPubKey: String,
        id: String,
        method: String = "get_public_key",
        paramsJson: String = "[]",
    ): Event {
        val payload = """{"id":"$id","method":"$method","params":$paramsJson}"""
        val encrypted = client.nip44Encrypt(payload, connPubKey)
        return client.signerSync.sign(TimeUtils.now(), NostrConnectEvent.KIND, arrayOf(arrayOf("p", connPubKey)), encrypted)
    }

    private suspend fun decryptResponse(client: NostrSignerInternal, event: Event): BunkerResponse = OptimizedJsonMapper.fromJsonTo(client.nip44Decrypt(event.content, event.pubKey))

    private fun publishRawToLocalRelay(port: Int, event: Event): JsonArray {
        val messages = LinkedBlockingQueue<JsonArray>()
        val listener = object : WebSocket.Listener {
            private val buffer = StringBuilder()

            override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                buffer.append(data)
                if (last) {
                    messages.add(AmberJson.parse(buffer.toString()).jsonArray)
                    buffer.setLength(0)
                }
                webSocket.request(1)
                return null
            }
        }
        val socket = HttpClient.newHttpClient()
            .newWebSocketBuilder()
            .buildAsync(URI("ws://127.0.0.1:$port/"), listener)
            .get(5, TimeUnit.SECONDS)
        try {
            val frame = JsonArray(listOf(JsonPrimitive("EVENT"), AmberJson.parse(event.toJson()))).toString()
            socket.sendText(frame, true).get(5, TimeUnit.SECONDS)
            while (true) {
                val msg = messages.poll(5, TimeUnit.SECONDS) ?: throw AssertionError("no OK message")
                if (msg[0].jsonPrimitive.content == "OK") return msg
            }
        } finally {
            runCatching { socket.abort() }
        }
    }

    private suspend fun nextDecryptedReply(client: NostrSignerInternal): BunkerResponse = withTimeout(5.seconds) {
        while (publishedReplies.isEmpty()) kotlinx.coroutines.delay(10)
        decryptResponse(client, publishedReplies.last().first)
    }

    private fun seedConnectedApp(
        accountNpub: String,
        accountHex: String,
        clientHex: String,
        connPrivKey: String,
        relayUrl: String,
        signPolicy: Int,
    ) {
        AmberDesktop.store(accountNpub).upsert(
            AppWithPermissions(
                app = AppRecord(
                    key = clientHex,
                    name = "test-client",
                    relays = listOf(relayUrl),
                    pubKey = accountHex,
                    isConnected = true,
                    signPolicy = signPolicy,
                    localKey = connPrivKey,
                ),
                permissions = mutableListOf(
                    AppPermissionRecord(
                        type = SignerType.GET_PUBLIC_KEY.toString(),
                        kind = null,
                        acceptable = true,
                        rememberType = RememberType.ALWAYS.screenCode,
                        acceptUntil = Long.MAX_VALUE,
                        rejectUntil = 0L,
                    ),
                ),
            ),
        )
    }

    @Test
    fun coldStartLockedLocalRelayRejectsEventsWithoutPoisoningAccountStoreCache() = runBlocking {
        interceptReplies()
        LocalBunkerRelay.stop()
        assertEquals(Status.RUNNING, LocalBunkerRelay.start(0))
        val localRelay = LocalBunkerRelay.relayUrl() ?: error("local relay did not start")
        SettingsStore.update { it.copy(defaultRelays = listOf(localRelay.url), localBunkerServer = true) }

        val account = AccountManager.addAccount(KeyPair(), name = "cold-start")
        val client = NostrSignerInternal(KeyPair())
        val connPrivKey = generateBunkerPrivKey()
        val connPubKey = localPubKeyFromPrivKey(connPrivKey)
        seedConnectedApp(account.npub, account.hexKey, client.pubKey, connPrivKey, localRelay.url, signPolicy = 0)
        AmberDesktop.engine.updateFilter()

        PassphraseLock.lock()
        LockedConnectionIndex.clear()
        LocalBunkerRelay.invalidateApprovedSenders()

        val blockedEvent = signedRequest(client, connPubKey, id = "cold-1")
        val ok = publishRawToLocalRelay(LocalBunkerRelay.boundPort, blockedEvent)
        assertEquals(blockedEvent.id, ok[1].jsonPrimitive.content)
        assertFalse(ok[2].jsonPrimitive.boolean)
        assertEquals(COLD_START_LOCKED_REJECTION, ok[3].jsonPrimitive.content)
        assertTrue(AmberDesktop.store(account.npub).loadedWhileLocked)
        assertTrue(AmberDesktop.store(account.npub).apps.value.isEmpty())

        assertTrue(PassphraseLock.unlock(PASS.toCharArray()))
        val reloaded = AmberDesktop.store(account.npub)
        assertFalse(reloaded.loadedWhileLocked)
        assertEquals(listOf(client.pubKey), reloaded.apps.value.map { it.app.key })

        AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters(shouldReconnect = true)
        AmberDesktop.engine.consume(signedRequest(client, connPubKey, id = "unlocked-1"), localRelay)
        val reply = nextDecryptedReply(client)
        assertEquals("unlocked-1", reply.id)
        assertEquals(account.hexKey, reply.result)
        assertNull(reply.error)
    }

    @Test
    fun lockFlushesVolatileStateRepliesExplicitlyOverRelaysAndRecoversOnUnlock() = runBlocking {
        interceptReplies()
        val account = AccountManager.addAccount(KeyPair(), name = "post-lock", signPolicy = 1)
        val client = NostrSignerInternal(KeyPair())
        val connPrivKey = generateBunkerPrivKey()
        val connPubKey = localPubKeyFromPrivKey(connPrivKey)
        seedConnectedApp(account.npub, account.hexKey, client.pubKey, connPrivKey, remoteRelay.url, signPolicy = 1)
        val store = AmberDesktop.store(account.npub)
        store.addHistory(HistoryRecord(client.pubKey, "get_public_key", null, TimeUtils.now(), true))
        store.addLog(remoteRelay.url, "bunker", "volatile-before-lock")
        AmberDesktop.engine.updateFilter()

        val escapedNote = """{"kind":1,"content":"queued","tags":[],"created_at":${TimeUtils.now()}}""".replace("\"", "\\\"")
        AmberDesktop.engine.consume(signedRequest(client, connPubKey, id = "pending-1", method = "sign_event", paramsJson = """["$escapedNote"]"""), remoteRelay)
        withTimeout(5.seconds) { AmberDesktop.engine.pending.first { it.any { req -> req.request.id == "pending-1" } } }

        val autoLockedMinutes = async { PassphraseLock.autoLocked.first() }
        PassphraseLock.lock(autoLockedAfterMinutes = 15)
        assertEquals(15, withTimeout(5.seconds) { autoLockedMinutes.await() })
        assertNull(AmberDesktop.loadedAccount(account.npub))
        assertTrue(AmberDesktop.store(account.npub).loadedWhileLocked)
        assertTrue(AmberDesktop.engine.pending.value.isEmpty())

        val pendingReply = nextDecryptedReply(client)
        assertEquals("pending-1", pendingReply.id)
        assertEquals(LOCKED_REPLY_ERROR, pendingReply.error)

        publishedReplies.clear()
        AmberDesktop.engine.consume(signedRequest(client, connPubKey, id = "while-locked-1"), remoteRelay)
        val lockedReply = decryptResponse(client, publishedReplies.single().first)
        assertEquals("while-locked-1", lockedReply.id)
        assertEquals(LOCKED_REPLY_ERROR, lockedReply.error)

        publishedReplies.clear()
        AmberDesktop.engine.consume(signedRequest(NostrSignerInternal(KeyPair()), connPubKey, id = "stranger-1"), remoteRelay)
        assertTrue(publishedReplies.isEmpty())

        assertTrue(PassphraseLock.unlock(PASS.toCharArray()))
        val afterUnlockStore = AmberDesktop.store(account.npub)
        assertTrue(afterUnlockStore.history.value.any { it.appKey == client.pubKey })
        assertTrue(afterUnlockStore.logs.value.any { it.message == "volatile-before-lock" })

        AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters(shouldReconnect = true)
        AmberDesktop.engine.consume(signedRequest(client, connPubKey, id = "recovered-1"), remoteRelay)
        val recoveredReply = decryptResponse(client, publishedReplies.single().first)
        assertEquals("recovered-1", recoveredReply.id)
        assertEquals(account.hexKey, recoveredReply.result)
        assertNull(recoveredReply.error)
    }

    @Test
    fun expiredConnectionsArePrunedFromLockedIndexAndRecordActivityIsThrottled() = runBlocking {
        val account = AccountManager.addAccount(KeyPair(), name = "expiry-activity")
        val clientHex = KeyPair().pubKey.toHexKey()
        val connPrivKey = generateBunkerPrivKey()
        val connPubKey = localPubKeyFromPrivKey(connPrivKey)
        val now = TimeUtils.now()
        AmberDesktop.store(account.npub).upsert(
            AppWithPermissions(
                app = AppRecord(
                    key = clientHex,
                    name = "expiring-app",
                    relays = listOf(remoteRelay.url),
                    pubKey = account.hexKey,
                    isConnected = true,
                    localKey = connPrivKey,
                    deleteAfter = now + 60L,
                ),
            ),
        )
        LockedConnectionIndex.syncFromUnlockedStores(now = now)
        assertTrue(LockedConnectionIndex.hasMatch(connPubKey, clientHex, now = now + 10L))
        assertNotNull(LockedConnectionIndex.lookupCopy(connPubKey, clientHex, now = now + 10L)?.also { it.wipe() })
        assertTrue(clientHex in LockedConnectionIndex.approvedPubKeys(now = now + 10L))

        assertFalse(LockedConnectionIndex.hasEntries(now = now + 120L))
        assertFalse(LockedConnectionIndex.hasMatch(connPubKey, clientHex, now = now + 120L))
        assertNull(LockedConnectionIndex.lookupCopy(connPubKey, clientHex, now = now + 120L))
        assertTrue(LockedConnectionIndex.approvedPubKeys(now = now + 120L).isEmpty())

        PassphraseLock.lock()
        assertFalse(PassphraseLock.recordActivity(nowMs = 100_000L))
        assertTrue(PassphraseLock.unlock(PASS.toCharArray()))
        assertTrue(PassphraseLock.recordActivity(nowMs = 100_000L))
        assertFalse(PassphraseLock.recordActivity(nowMs = 110_000L))
        assertTrue(PassphraseLock.recordActivity(nowMs = 130_000L))
        assertTrue(PassphraseLock.recordActivity(nowMs = 90_000L))
    }

    @Test
    fun autoLockTimerCompletesOnLockedAndNotificationUnderContendedFilterMutex() = runBlocking {
        interceptReplies()
        val account = AccountManager.addAccount(KeyPair(), name = "auto-lock-contended")
        val client = NostrSignerInternal(KeyPair())
        val connPrivKey = generateBunkerPrivKey()
        seedConnectedApp(account.npub, account.hexKey, client.pubKey, connPrivKey, remoteRelay.url, signPolicy = 1)
        AmberDesktop.engine.updateFilter()

        val autoLockedMinutes = async { PassphraseLock.autoLocked.first() }
        val mutexHeld = CompletableDeferred<Unit>()
        val holder = launch(Dispatchers.Default) {
            AmberDesktop.engine.filterMutex.withLock {
                mutexHeld.complete(Unit)
                delay(150.milliseconds)
            }
        }
        mutexHeld.await()

        PassphraseLock.autoLockDelayForMinutes = { 20.milliseconds }
        SettingsStore.update { it.copy(autoLockMinutes = 5) }
        PassphraseLock.touch()

        assertEquals(5, withTimeout(5.seconds) { autoLockedMinutes.await() })
        holder.join()
        assertTrue(PassphraseLock.isLocked())
        assertTrue(AmberDesktop.engine.connectionByPubKey.isEmpty())
        assertTrue(LockedConnectionIndex.hasEntries())

        val spurious = mutableListOf<Int>()
        val collector = launch { PassphraseLock.autoLocked.collect { spurious += it } }
        delay(20.milliseconds)
        PassphraseLock.lock(autoLockedAfterMinutes = 99)
        delay(50.milliseconds)
        collector.cancel()
        assertTrue(spurious.isEmpty())
    }

    @Test
    fun lockRepliesToPendingNip46ConnectEvenWhenNoAppsAreConnected() = runBlocking {
        interceptReplies()
        val account = AccountManager.addAccount(KeyPair(), name = "pending-connect-lock")
        val client = NostrSignerInternal(KeyPair())
        val connPrivKey = generateBunkerPrivKey()
        val connPubKey = localPubKeyFromPrivKey(connPrivKey)
        AmberDesktop.store(account.npub).upsert(
            AppWithPermissions(
                app = AppRecord(
                    key = "pending-invite",
                    name = "pairing-client",
                    relays = listOf(remoteRelay.url),
                    pubKey = account.hexKey,
                    secret = "pair-secret",
                    useSecret = true,
                    isConnected = false,
                    localKey = connPrivKey,
                ),
            ),
        )
        AmberDesktop.engine.updateFilter()
        assertFalse(LockedConnectionIndex.hasEntries())

        val connectEvent = signedRequest(client, connPubKey, id = "connect-1", method = "connect", paramsJson = """["$connPubKey","pair-secret"]""")
        AmberDesktop.engine.consume(connectEvent, remoteRelay)
        withTimeout(5.seconds) { AmberDesktop.engine.pending.first { it.any { req -> req.request.id == "connect-1" } } }

        PassphraseLock.lock()
        assertTrue(PassphraseLock.isLocked())
        assertTrue(AmberDesktop.engine.pending.value.isEmpty())
        assertTrue(AmberDesktop.engine.subscribedRelays.value.isEmpty())

        val reply = nextDecryptedReply(client)
        assertEquals("connect-1", reply.id)
        assertEquals(LOCKED_REPLY_ERROR, reply.error)
    }
}
