package com.greenart7c3.nostrsigner

import android.content.Context
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.greenart7c3.nostrsigner.service.ProxyResponseSubscription
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class ProxyResponseSubscriptionTest {
    private val context = mockk<Context>(relaxed = true)
    private val client = mockk<NostrClient>(relaxed = true)
    private lateinit var subscription: ProxyResponseSubscription
    private lateinit var proxyAccount: Account
    private lateinit var normalAccount: Account

    companion object {
        private val PROXY_LOCAL_PUB = "cd".repeat(32)
        private val NORMAL_LOCAL_PUB = "ef".repeat(32)
        private val UNKNOWN_PUB = "01".repeat(32)
        private val BUNKER_PUB = "ab".repeat(32)

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            mockkObject(AccountStorage)
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            unmockkObject(AccountStorage)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AccountStorage, answers = true, recordedCalls = true, childMocks = false)
        subscription = ProxyResponseSubscription(client, context, CoroutineScope(Dispatchers.Unconfined))

        proxyAccount = accountFor(
            PROXY_LOCAL_PUB,
            proxy = ProxyAccountMetadata(
                remotePubkey = BUNKER_PUB,
                relays = listOf(NormalizedRelayUrl("wss://relay.example.com")),
                bunkerName = "bunker",
            ),
        )
        normalAccount = accountFor(NORMAL_LOCAL_PUB, proxy = null)

        coEvery { AccountStorage.all(any()) } returns listOf(proxyAccount, normalAccount)
    }

    private fun accountFor(localPubHex: String, proxy: ProxyAccountMetadata?): Account = Account(
        signer = NostrSignerInternal(KeyPair(pubKey = localPubHex.hexToByteArray())),
        name = MutableStateFlow("test"),
        picture = MutableStateFlow(""),
        signPolicy = 2,
        didBackup = true,
        scope = CoroutineScope(Dispatchers.Unconfined),
        keyAccessCheck = {},
        proxy = proxy,
    )

    private fun skipOnOfflineFlavor() {
        assumeFalse("offline flavor skips relay subscriptions", BuildFlavorChecker.isOfflineFlavor())
    }

    @Test
    fun `updateFilter indexes proxy accounts and resolveForTaggedKey avoids storage reads`() = runBlocking {
        skipOnOfflineFlavor()
        subscription.updateFilter()

        val resolved = subscription.resolveForTaggedKey(PROXY_LOCAL_PUB)

        assertEquals(proxyAccount, resolved)
        assertNull(subscription.resolveForTaggedKey(NORMAL_LOCAL_PUB))
        assertNull(subscription.resolveForTaggedKey(UNKNOWN_PUB))
        coVerify(exactly = 1) { AccountStorage.all(any()) }
    }

    @Test
    fun `updateFilter prunes cache entries of removed accounts`() = runBlocking {
        skipOnOfflineFlavor()
        subscription.updateFilter()
        coEvery { AccountStorage.all(any()) } returns emptyList()

        subscription.updateFilter()

        assertNull(subscription.resolveForTaggedKey(PROXY_LOCAL_PUB))
    }

    @Test
    fun `ensureSubscribedFor populates cache lazily for an unindexed proxy account`() = runBlocking {
        skipOnOfflineFlavor()
        assertNull(subscription.resolveForTaggedKey(PROXY_LOCAL_PUB))

        subscription.ensureSubscribedFor(proxyAccount)

        assertEquals(proxyAccount, subscription.resolveForTaggedKey(PROXY_LOCAL_PUB))
    }

    @Test
    fun `subscribedRelays tracks proxy and transient relays and clears on close`() = runBlocking {
        skipOnOfflineFlavor()
        val proxyRelay = NormalizedRelayUrl("wss://relay.example.com")
        val transientRelay = NormalizedRelayUrl("wss://transient.example.com")

        subscription.updateFilter()
        assertEquals(setOf(proxyRelay), subscription.subscribedRelays.value)

        subscription.subscribeForLocalKey(NORMAL_LOCAL_PUB, listOf(transientRelay))
        assertEquals(setOf(proxyRelay, transientRelay), subscription.subscribedRelays.value)

        subscription.clearTransient(NORMAL_LOCAL_PUB)
        assertEquals(setOf(proxyRelay), subscription.subscribedRelays.value)

        subscription.closeAllSubs()
        assertEquals(emptySet<NormalizedRelayUrl>(), subscription.subscribedRelays.value)
    }

    @Test
    fun `updateFilter notifies onFilterUpdated after applying subscriptions`() = runBlocking {
        skipOnOfflineFlavor()
        var updates = 0
        val tracked = ProxyResponseSubscription(
            client = client,
            appContext = context,
            scope = CoroutineScope(Dispatchers.Unconfined),
            onFilterUpdated = { updates++ },
        )

        tracked.updateFilter()

        assertEquals(1, updates)
    }
}
