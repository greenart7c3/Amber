package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.localPubKeyFromPrivKey
import com.greenart7c3.nostrsigner.common.relays.SenderRateLimiter
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AccountStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppPermissionRecord
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.BunkerRelays
import com.greenart7c3.nostrsigner.desktop.core.CrashReporter
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.DesktopKeyStore
import com.greenart7c3.nostrsigner.desktop.core.DesktopSettings
import com.greenart7c3.nostrsigner.desktop.core.HistoryRecord
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.addPending
import com.greenart7c3.nostrsigner.desktop.core.approve
import com.greenart7c3.nostrsigner.desktop.core.constantTimeEquals
import com.greenart7c3.nostrsigner.desktop.core.isRemembered
import com.greenart7c3.nostrsigner.desktop.core.removePending
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip19Bech32.toNsec
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test

class DesktopCoreTest {
    @get:Rule
    @Suppress("unused")
    val cleanup = DesktopSingletonCleanupRule()
    companion object {
        @JvmStatic
        @BeforeClass
        fun isolateDataDirFromARealInstall() {
            val tmp = File.createTempFile("amber-test", "").apply {
                delete()
                mkdirs()
                deleteOnExit()
            }
            System.setProperty("user.home", tmp.absolutePath)
        }
    }

    @Test
    fun keystoreEncryptsAndDecrypts() = runBlocking {
        val secret = "nsec-super-secret-payload"
        val encrypted = DesktopKeyStore.encrypt(secret, "test/secret")
        assertTrue(encrypted != secret)
        assertEquals(secret, DesktopKeyStore.decrypt(encrypted, "test/secret"))
    }

    @Test
    fun freshInstallsLockAfterOneHour() {
        assertEquals(60, DesktopSettings().autoLockMinutes)
    }

    @Test
    fun defaultRelaysMatchTheAndroidApp() {
        assertEquals(
            "must match defaultAppRelays in the Android AmberSettings.kt",
            listOf(
                "wss://bucket.coracle.social/",
                "wss://nrs.primal.net/",
                "wss://relay.nip46.com/",
            ),
            DesktopSettings().defaultRelays,
        )
        assertEquals(3, DesktopSettings().normalizedDefaultRelays().size)
    }

    @Test
    fun crashReporterFiltersPrivateAndDisallowedOnionRelays() {
        assertTrue(CrashReporter.isAllowedDeveloperRelay(NormalizedRelayUrl("wss://inbox.example.com/"), allowOnion = false))
        assertFalse(CrashReporter.isAllowedDeveloperRelay(NormalizedRelayUrl("ws://127.0.0.1:7777/"), allowOnion = true))
        assertFalse(CrashReporter.isAllowedDeveloperRelay(NormalizedRelayUrl("ws://192.168.1.5:7777/"), allowOnion = true))
        assertFalse(CrashReporter.isAllowedDeveloperRelay(NormalizedRelayUrl("ws://example.onion/"), allowOnion = false))
        assertTrue(CrashReporter.isAllowedDeveloperRelay(NormalizedRelayUrl("ws://example.onion/"), allowOnion = true))

        val local = NormalizedRelayUrl("ws://127.0.0.1:4869/")
        val onion = NormalizedRelayUrl("ws://indexer.onion/")
        val clearnet = NormalizedRelayUrl("wss://purplepag.es/")
        assertEquals(
            setOf(local, clearnet),
            CrashReporter.discoveryRelaysFor(listOf(local, onion, clearnet), allowOnion = false),
        )
        assertEquals(
            setOf(local, onion, clearnet),
            CrashReporter.discoveryRelaysFor(listOf(local, onion, clearnet), allowOnion = true),
        )
        assertEquals(
            DesktopSettings().normalizedProfileRelays().toSet(),
            CrashReporter.discoveryRelaysFor(listOf(onion), allowOnion = false),
        )
    }

    @Test
    fun parsesHexAndNsecKeys() {
        val hex = generateBunkerPrivKey()
        val fromHex = AccountManager.parseKey(hex).getOrThrow()
        assertEquals(hex, fromHex.privKey!!.toHexKey())

        val nsec = fromHex.privKey!!.toNsec()
        val fromNsec = AccountManager.parseKey(nsec).getOrThrow()
        assertEquals(hex, fromNsec.privKey!!.toHexKey())
    }

    @Test
    fun rejectsGarbageKeys() {
        assertTrue(AccountManager.parseKey("not-a-key").isFailure)
    }

    @Test
    fun generatedSeedWordsProduceAKey() {
        val words = AccountManager.generateSeedWords()
        assertEquals(12, words.size)
        val keyPair = AccountManager.parseKey(words.joinToString(" ")).getOrThrow()
        assertNotNull(keyPair.privKey)
    }

    @Test
    fun localPubKeyDerivation() {
        val priv = generateBunkerPrivKey()
        val pub = localPubKeyFromPrivKey(priv)
        assertEquals(64, pub.length)
    }

    @Test
    fun isRememberedMirrorsAndroidBehavior() {
        assertEquals("sign policy 2 always auto-accepts", true, isRemembered(2, null))
        assertNull("no stored permission asks the user", isRemembered(1, null))

        val accepted = AppPermissionRecord("SIGN_EVENT", 1, true, RememberType.ALWAYS.screenCode, Long.MAX_VALUE / 1000, 0)
        assertEquals(true, isRemembered(1, accepted))

        assertEquals(false, isRemembered(1, rejectedAlways))

        val expired = AppPermissionRecord("SIGN_EVENT", 1, true, RememberType.FIVE_MINUTES.screenCode, TimeUtils.now() - 10, 0)
        assertNull(isRemembered(1, expired))
    }

    private val rejectedAlways = AppPermissionRecord("SIGN_EVENT", 1, false, RememberType.ALWAYS.screenCode, 0, Long.MAX_VALUE / 1000)

    @Test
    fun `an active rejection wins over the fully trust sign policy`() {
        assertEquals(false, isRemembered(2, rejectedAlways))
    }

    @Test
    fun `a leftover timestamp on the side the grant did not choose decides nothing`() {
        val denialWithLeftoverAccept = AppPermissionRecord("SIGN_EVENT", 1, false, RememberType.ALWAYS.screenCode, Long.MAX_VALUE / 1000, 0)
        assertNull(isRemembered(1, denialWithLeftoverAccept))
        val acceptWithLeftoverReject = AppPermissionRecord("SIGN_EVENT", 1, true, RememberType.ALWAYS.screenCode, 0, Long.MAX_VALUE / 1000)
        assertNull(isRemembered(1, acceptWithLeftoverReject))
    }

    private fun pingReusingRequestIdX(localKey: String, account: DesktopAccount) = PendingBunkerRequest(
        request = BunkerRequest("X", "ping", emptyArray()),
        type = SignerType.PING,
        account = account,
        localKey = localKey,
        relays = emptyList(),
    )

    @Test
    fun pendingQueueDedupsOnAccountConnectionAndId() = runBlocking {
        val engine = AmberDesktop.engine
        val accountA = AccountManager.addAccount(KeyPair(), name = "dedup-a")
        val accountB = AccountManager.addAccount(KeyPair(), name = "dedup-b")
        val first = pingReusingRequestIdX("conn-one", accountA)

        engine.addPending(first)
        engine.addPending(pingReusingRequestIdX("conn-two", accountA))
        engine.addPending(pingReusingRequestIdX("conn-one", accountB))
        assertEquals(
            "a client-chosen id arriving for another connection or account must not be swallowed by the first",
            3,
            engine.pending.value.count { it.request.id == "X" },
        )

        engine.addPending(first.copy())
        assertEquals("the very same account, connection and id is still collapsed", 3, engine.pending.value.count { it.request.id == "X" })

        engine.removePending(first)
        assertEquals("removal matches the full key, not the bare client id", 2, engine.pending.value.count { it.request.id == "X" })
        engine.removePending(pingReusingRequestIdX("conn-two", accountA))
        engine.removePending(pingReusingRequestIdX("conn-one", accountB))
        assertEquals(0, engine.pending.value.count { it.request.id == "X" })
    }

    @Test
    fun rateLimiterDropsBurstsAndBoundsItsMap() {
        val limiter = SenderRateLimiter(capacity = 3, windowSeconds = 60, maxSenders = 4)
        val start = 1_000_000L
        val sender = "wss://relay|senderpubkey"

        repeat(3) { assertTrue("a fresh sender gets its whole budget at once", limiter.allow(sender, start)) }
        assertFalse("burst beyond budget dropped", limiter.allow(sender, start))

        assertTrue("half a window later one token is back", limiter.allow(sender, start + 30_000))
        assertFalse("half a window later only one token is back", limiter.allow(sender, start + 30_000))

        assertTrue("a full window restores the whole budget", limiter.allow(sender, start + 90_000))

        repeat(6) { limiter.allow("wss://relay|sender-$it", start) }
        assertTrue("senders are evicted oldest-first, so the map stays bounded", limiter.trackedSenders <= 4)
    }

    @Test
    fun `a fresh key per event does not evade the aggregate rate limit`() {
        val limiter = SenderRateLimiter(capacity = 10, windowSeconds = 60, aggregateCapacity = 20)
        val start = 1_000_000L

        assertEquals(20, (0 until 500).count { limiter.allow("wss://relay|fresh-$it", start) })
    }

    @Test
    fun `one noisy sender only spends its own share of the aggregate rate limit`() {
        val start = 1_000_000L
        val other = SenderRateLimiter(capacity = 10, windowSeconds = 60, aggregateCapacity = 20)
        repeat(1000) { other.allow("wss://relay|noisy", start) }
        assertEquals(10, (0 until 10).count { other.allow("wss://relay|newcomer-$it", start) })
    }

    @Test
    fun constantTimeEqualsComparesFullBytes() {
        assertTrue(constantTimeEquals("same-secret", "same-secret"))
        assertTrue(constantTimeEquals("", ""))
        assertFalse(constantTimeEquals("same-secret", "differ-secret"))
        assertFalse(constantTimeEquals("same-secret", "same-secretx"))
        assertFalse(constantTimeEquals("same-secretx", "same-secret"))
    }

    @Test
    fun logWritesAreDebouncedUntilFlush() = runBlocking {
        val npub = KeyPair().pubKey.toNpub()
        val store = AmberDesktop.store(npub)
        try {
            store.addLog("wss://relay", "bunker", "volatile line")
            store.addHistory(HistoryRecord("app-key", "ping", null, TimeUtils.now(), true))

            assertTrue("debounced logs must not hit the disk before the flush", AccountStore(npub).logs.value.isEmpty())
            assertTrue("debounced history must not hit the disk before the flush", AccountStore(npub).history.value.isEmpty())

            store.flushVolatile()
            assertEquals(listOf("volatile line"), AccountStore(npub).logs.value.map { it.message })
            assertEquals(listOf("ping"), AccountStore(npub).history.value.map { it.type })
        } finally {
            store.deleteAllFiles()
            AmberDesktop.evictAccount(npub)
        }
    }

    @Test
    fun subscribedRelaysAndConnectionOwnersTrackAppsAcrossAccounts() = runBlocking {
        val relayA = NormalizedRelayUrl("wss://owner-a.example.com/")
        val relayB = NormalizedRelayUrl("wss://owner-b.example.com/")
        val accountA = AccountManager.addAccount(KeyPair(), name = "OwnerA")
        val accountB = AccountManager.addAccount(KeyPair(), name = "OwnerB")
        val storeA = AmberDesktop.store(accountA.npub)
        val storeB = AmberDesktop.store(accountB.npub)
        val keyA = "a1".repeat(32)
        val keyB = "b2".repeat(32)

        try {
            storeA.upsert(
                AppWithPermissions(
                    AppRecord(
                        key = keyA,
                        name = "Ditto A",
                        relays = listOf(relayA.url),
                        pubKey = accountA.hexKey,
                        isConnected = true,
                        signPolicy = 1,
                        localKey = generateBunkerPrivKey(),
                    ),
                ),
            )
            storeB.upsert(
                AppWithPermissions(
                    AppRecord(
                        key = keyB,
                        name = "Ditto B",
                        relays = listOf(relayB.url),
                        pubKey = accountB.hexKey,
                        isConnected = true,
                        signPolicy = 1,
                        localKey = generateBunkerPrivKey(),
                    ),
                ),
            )

            AmberDesktop.engine.updateFilter()
            assertTrue(relayA in AmberDesktop.engine.subscribedRelays.value)
            assertTrue(relayB in AmberDesktop.engine.subscribedRelays.value)

            val owners = BunkerRelays.connectionRelayOwnersFlow().first()
            assertEquals("Ditto A", owners[relayA]?.single()?.appName)
            assertEquals("OwnerA", owners[relayA]?.single()?.accountLabel)
            assertEquals("Ditto B", owners[relayB]?.single()?.appName)
            assertEquals("OwnerB", owners[relayB]?.single()?.accountLabel)

            storeA.delete(keyA)
            AmberDesktop.engine.updateFilter()
            assertFalse(relayA in AmberDesktop.engine.subscribedRelays.value)
            assertTrue(relayB in AmberDesktop.engine.subscribedRelays.value)
        } finally {
            storeA.delete(keyA)
            storeB.delete(keyB)
            AmberDesktop.engine.updateFilter()
        }
    }

    @Test
    fun connectionRelayOwnersExcludesExpiredApps() = runBlocking {
        val expiredRelay = NormalizedRelayUrl("wss://expired-owner.example.com/")
        val account = AccountManager.addAccount(KeyPair(), name = "ExpiredOwner")
        val store = AmberDesktop.store(account.npub)
        val key = "e1".repeat(32)

        try {
            store.upsert(
                AppWithPermissions(
                    AppRecord(
                        key = key,
                        name = "Expired App",
                        relays = listOf(expiredRelay.url),
                        pubKey = account.hexKey,
                        isConnected = true,
                        signPolicy = 1,
                        deleteAfter = 1L,
                        localKey = generateBunkerPrivKey(),
                    ),
                ),
            )
            val owners = BunkerRelays.connectionRelayOwnersFlow().first()
            assertNull(owners[expiredRelay])
        } finally {
            store.delete(key)
        }
    }

    @Test
    fun revertedConnectApprovalPrunesRelaysFromSubscribedRelays() = runBlocking {
        val revertedRelay = NormalizedRelayUrl("wss://reverted-connect.example.com/")
        val account = AccountManager.addAccount(KeyPair(), name = "RevertAccount")
        val store = AmberDesktop.store(account.npub)
        val clientHex = KeyPair().pubKey.toHexKey()
        val engine = AmberDesktop.engine
        val previousPublish = engine.publishReplyEvent
        val previousDelay = engine.replyRetryInitialDelay

        try {
            engine.publishReplyEvent = { _, _ -> false }
            engine.replyRetryInitialDelay = 1.milliseconds
            val request = PendingBunkerRequest(
                request = BunkerRequest("revert-1", "connect", arrayOf(account.hexKey, "sec")),
                type = SignerType.CONNECT,
                account = account,
                localKey = clientHex,
                relays = listOf(revertedRelay),
                nostrConnectSecret = "sec",
                appName = "Failed Connect",
                isNostrConnectUri = true,
            )

            engine.approve(request, RememberType.ALWAYS, signPolicy = 1).join()

            assertNull(store.lookup.getByKey(clientHex))
            assertFalse(revertedRelay in engine.subscribedRelays.value)
        } finally {
            engine.publishReplyEvent = previousPublish
            engine.replyRetryInitialDelay = previousDelay
            store.delete(clientHex)
            engine.updateFilter()
        }
    }
}
