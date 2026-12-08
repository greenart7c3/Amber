package com.greenart7c3.nostrsigner

import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.greenart7c3.nostrsigner.service.ProxyResponseSubscription
import com.greenart7c3.nostrsigner.service.RemoteBunkerClient
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test

class RemoteBunkerClientTest {
    private val client = mockk<NostrClient>(relaxed = true)
    private val relayClient = mockk<RelayClient>(relaxed = true)
    private val accountRepository = mockk<AccountRepository>(relaxed = true)
    private val proxySubscription = mockk<ProxyResponseSubscription>(relaxed = true)
    private val signer = mockk<NostrSignerInternal>(relaxed = true)
    private var capturedId: String? = null

    companion object {
        private val REMOTE_PUB = "ab".repeat(32)
        private const val RELAY_URL = "wss://relay.example.com"
    }

    @Before
    fun setUp() {
        every { relayClient.client } returns client
        every { accountRepository.getLogDatabase(any()) } returns mockk<LogDatabase>(relaxed = true)
        RemoteBunkerClient.install(
            accountRepository = accountRepository,
            appScope = CoroutineScope(Dispatchers.Unconfined),
            relayClientProvider = { relayClient },
            proxySubscriptionProvider = { proxySubscription },
        )

        mockkStatic("com.vitorpamplona.quartz.nip01Core.relay.client.accessories.NostrClientPublishExtKt")
        coEvery { client.publishAndConfirm(any(), any(), any(), any()) } coAnswers {
            delay(60_000)
            false
        }

        coEvery { signer.nip44Encrypt(any(), any()) } answers {
            val obj = Json.parseToJsonElement(firstArg<String>()).jsonObject
            capturedId = (obj["id"] as? JsonPrimitive)?.content
            "enc"
        }
        every { signer.signerSync.sign<Event>(any(), any(), any(), any()) } returns mockk<Event>(relaxed = true)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    private fun proxyAccount(): Account = Account(
        signer = signer,
        name = MutableStateFlow(""),
        picture = MutableStateFlow(""),
        signPolicy = 1,
        didBackup = true,
        scope = CoroutineScope(Dispatchers.Unconfined),
        keyAccessCheck = {},
        proxy = ProxyAccountMetadata(
            remotePubkey = REMOTE_PUB,
            relays = listOf(NormalizedRelayUrl(RELAY_URL)),
            bunkerName = "bunker",
        ),
    )

    @Test
    fun `request returns response even when publish never confirms`() {
        assumeFalse("offline flavor skips network requests", BuildFlavorChecker.isOfflineFlavor())
        runBlocking {
            val requestDeferred = async {
                RemoteBunkerClient.request(proxyAccount(), "sign_message", listOf("hello"))
            }
            launch {
                delay(200)
                RemoteBunkerClient.deliverResponse(BunkerResponse(capturedId!!, "sig", null))
            }

            val response = withTimeout(5_000) { requestDeferred.await() }

            assertEquals("sig", response?.result)
            coVerify(exactly = 1) { proxySubscription.ensureSubscribedFor(any()) }
            coVerify(exactly = 1) { client.publishAndConfirm(any(), any(), any(), any()) }
        }
    }
}
