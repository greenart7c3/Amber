package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.publishNip46Reply
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.ui.RememberType
import com.greenart7c3.nostrsigner.ui.ToastManager
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BunkerRequestUtilsTest {

    @Before
    fun setUp() {
        BunkerRequestUtils.clearRequests()
    }

    @After
    fun tearDown() {
        BunkerRequestUtils.clearRequests()
    }

    private fun mockBunkerRequest(
        method: String,
        params: Array<String> = emptyArray(),
        id: String = "test-id",
    ): BunkerRequest = mockk(relaxed = true) {
        every { this@mockk.method } returns method
        every { this@mockk.params } returns params
        every { this@mockk.id } returns id
    }

    private fun createAmberBunkerRequest(
        id: String,
        method: String = "get_public_key",
        localKey: String = "localKey",
        account: String = "npub1test",
    ): AmberBunkerRequest = AmberBunkerRequest(
        request = mockBunkerRequest(method = method, id = id),
        localKey = localKey,
        relays = emptyList(),
        currentAccount = account,
        nostrConnectSecret = "",
        closeApplication = false,
        name = "TestApp",
        signedEvent = null,
        encryptedData = null,
        encryptionType = EncryptionType.NIP44,
        isNostrConnectUri = false,
    )

    @Test
    fun `getDataFromBunker returns empty string for sign_message`() {
        val request = mockBunkerRequest("sign_message", arrayOf("hello world"))
        assertEquals("", BunkerRequestUtils.getDataFromBunker(request))
    }

    @Test
    fun `getDataFromBunker returns ack for connect`() {
        assertEquals("ack", BunkerRequestUtils.getDataFromBunker(mockBunkerRequest("connect")))
    }

    @Test
    fun `getDataFromBunker returns pong for ping`() {
        assertEquals("pong", BunkerRequestUtils.getDataFromBunker(mockBunkerRequest("ping")))
    }

    @Test
    fun `getDataFromBunker returns second param for nip04_encrypt`() {
        val request = mockBunkerRequest("nip04_encrypt", arrayOf("pubkey123", "ciphertext456"))
        assertEquals("ciphertext456", BunkerRequestUtils.getDataFromBunker(request))
    }

    @Test
    fun `getDataFromBunker returns second param for nip04_decrypt`() {
        val request = mockBunkerRequest("nip04_decrypt", arrayOf("pubkey123", "ciphertext456"))
        assertEquals("ciphertext456", BunkerRequestUtils.getDataFromBunker(request))
    }

    @Test
    fun `getDataFromBunker returns second param for nip44_encrypt`() {
        val request = mockBunkerRequest("nip44_encrypt", arrayOf("pubkey123", "plaintext789"))
        assertEquals("plaintext789", BunkerRequestUtils.getDataFromBunker(request))
    }

    @Test
    fun `getDataFromBunker returns second param for nip44_decrypt`() {
        val request = mockBunkerRequest("nip44_decrypt", arrayOf("pubkey123", "ciphertext456"))
        assertEquals("ciphertext456", BunkerRequestUtils.getDataFromBunker(request))
    }

    @Test
    fun `getDataFromBunker returns fourth param for nip44v3_encrypt`() {
        val request = mockBunkerRequest("nip44v3_encrypt", arrayOf("pubkey123", "4", "dm", "cGxhaW50ZXh0Lw=="))
        assertEquals("cGxhaW50ZXh0Lw==", BunkerRequestUtils.getDataFromBunker(request))
    }

    @Test
    fun `getDataFromBunker returns fourth param for nip44v3_decrypt`() {
        val request = mockBunkerRequest("nip44v3_decrypt", arrayOf("pubkey123", "4", "dm", "A2NpcGhlcnRleHQ="))
        assertEquals("A2NpcGhlcnRleHQ=", BunkerRequestUtils.getDataFromBunker(request))
    }

    @Test
    fun `getDataFromBunker returns second param for decrypt_zap_event`() {
        val request = mockBunkerRequest("decrypt_zap_event", arrayOf("pubkey123", "event_json_string"))
        assertEquals("event_json_string", BunkerRequestUtils.getDataFromBunker(request))
    }

    @Test
    fun `getDataFromBunker returns first param for sign_psbt`() {
        val request = mockBunkerRequest("sign_psbt", arrayOf("70736274ff01abcd"))
        assertEquals("70736274ff01abcd", BunkerRequestUtils.getDataFromBunker(request))
    }

    @Test
    fun `getDataFromBunker returns empty string when second param is missing for encrypt or decrypt`() {
        val request = mockBunkerRequest("nip04_encrypt", emptyArray())
        assertEquals("", BunkerRequestUtils.getDataFromBunker(request))
    }

    @Test
    fun `getDataFromBunker returns empty string for get_public_key`() {
        assertEquals("", BunkerRequestUtils.getDataFromBunker(mockBunkerRequest("get_public_key")))
    }

    @Test
    fun `getDataFromBunker returns empty string for switch_relays`() {
        assertEquals("", BunkerRequestUtils.getDataFromBunker(mockBunkerRequest("switch_relays")))
    }

    @Test
    fun `getDataFromBunker returns ack for logout`() {
        assertEquals("ack", BunkerRequestUtils.getDataFromBunker(mockBunkerRequest("logout")))
    }

    @Test
    fun `getDataFromBunker returns empty string for unknown method`() {
        assertEquals("", BunkerRequestUtils.getDataFromBunker(mockBunkerRequest("unknown_method")))
    }

    @Test
    fun `addRequest adds a new request to state`() {
        val request = createAmberBunkerRequest("id1")
        BunkerRequestUtils.addRequest(request)
        val requests = BunkerRequestUtils.getBunkerRequests()
        assertEquals(1, requests.size)
        assertEquals("id1", requests.first().request.id)
    }

    @Test
    fun `addRequest ignores duplicate requests with same id`() {
        val request = createAmberBunkerRequest("id1")
        BunkerRequestUtils.addRequest(request)
        BunkerRequestUtils.addRequest(request)
        assertEquals(1, BunkerRequestUtils.getBunkerRequests().size)
    }

    @Test
    fun `addRequest is safe under concurrent duplicate ids`() = runBlocking {
        val request = createAmberBunkerRequest("17856")
        (1..200).map {
            launch(Dispatchers.Default) { BunkerRequestUtils.addRequest(request) }
        }.joinAll()
        assertEquals(1, BunkerRequestUtils.getBunkerRequests().size)
    }

    @Test
    fun `addRequest allows multiple requests with different ids`() {
        BunkerRequestUtils.addRequest(createAmberBunkerRequest("id1"))
        BunkerRequestUtils.addRequest(createAmberBunkerRequest("id2"))
        BunkerRequestUtils.addRequest(createAmberBunkerRequest("id3"))
        assertEquals(3, BunkerRequestUtils.getBunkerRequests().size)
    }

    @Test
    fun `addRequest drops requests once MAX_QUEUED_REQUESTS is reached`() {
        mockkObject(AmberLog)
        try {
            every { AmberLog.w(any(), any<String>()) } returns Unit
            repeat(BunkerRequestUtils.MAX_QUEUED_REQUESTS + 25) { i ->
                BunkerRequestUtils.addRequest(createAmberBunkerRequest("req-$i"))
            }
            val queued = BunkerRequestUtils.getBunkerRequests()
            assertEquals(BunkerRequestUtils.MAX_QUEUED_REQUESTS, queued.size)
            assertEquals("req-0", queued.first().request.id)
            assertEquals("req-${BunkerRequestUtils.MAX_QUEUED_REQUESTS - 1}", queued.last().request.id)
        } finally {
            unmockkObject(AmberLog)
        }
    }

    @Test
    fun `clearRequests removes all requests from state`() {
        BunkerRequestUtils.addRequest(createAmberBunkerRequest("id1"))
        BunkerRequestUtils.addRequest(createAmberBunkerRequest("id2"))
        BunkerRequestUtils.clearRequests()
        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
    }

    @Test
    fun `clearRequests on empty state does not throw`() {
        BunkerRequestUtils.clearRequests()
        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
    }

    @Test
    fun `remove deletes the request with the given id`() {
        val first = createAmberBunkerRequest("id1")
        BunkerRequestUtils.addRequest(first)
        BunkerRequestUtils.addRequest(createAmberBunkerRequest("id2"))
        BunkerRequestUtils.remove(first)
        val requests = BunkerRequestUtils.getBunkerRequests()
        assertEquals(1, requests.size)
        assertEquals("id2", requests.first().request.id)
    }

    @Test
    fun `remove leaves state unchanged when id is not found`() {
        BunkerRequestUtils.addRequest(createAmberBunkerRequest("id1"))
        BunkerRequestUtils.remove(createAmberBunkerRequest("nonexistent"))
        assertEquals(1, BunkerRequestUtils.getBunkerRequests().size)
    }

    @Test
    fun `requests from different clients or accounts with the same id are all queued`() {
        BunkerRequestUtils.addRequest(createAmberBunkerRequest("1", localKey = "clientA"))
        BunkerRequestUtils.addRequest(createAmberBunkerRequest("1", localKey = "clientB"))
        BunkerRequestUtils.addRequest(createAmberBunkerRequest("1", localKey = "clientA", account = "npub1other"))
        assertEquals(3, BunkerRequestUtils.getBunkerRequests().size)
    }

    @Test
    fun `answering one client's request keeps another client's request with the same id`() {
        val fromA = createAmberBunkerRequest("1", localKey = "clientA")
        val fromB = createAmberBunkerRequest("1", localKey = "clientB")
        BunkerRequestUtils.addRequest(fromA)
        BunkerRequestUtils.addRequest(fromB)

        BunkerRequestUtils.remove(fromA)

        assertEquals(listOf("clientB"), BunkerRequestUtils.getBunkerRequests().map { it.localKey })
    }

    @Test
    fun `getBunkerRequests returns empty list initially`() {
        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
    }

    @Test
    fun `getBunkerRequests reflects current state after mutations`() {
        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
        val request = createAmberBunkerRequest("id1")
        BunkerRequestUtils.addRequest(request)
        assertEquals(1, BunkerRequestUtils.getBunkerRequests().size)
        BunkerRequestUtils.remove(request)
        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
    }

    private val uriRelay = NormalizedRelayUrl("wss://relay.nip46.com/")
    private val savedRelay = NormalizedRelayUrl("wss://saved.relay/")
    private val defaultRelay = NormalizedRelayUrl("wss://default.relay/")

    private fun nostrConnectRequest(relays: List<NormalizedRelayUrl>) = createAmberBunkerRequest(id = "connect-id", method = "connect")
        .copy(relays = relays, isNostrConnectUri = true)

    @Test
    fun `responseRelays uses the nostrconnect URI relays for a new connection`() {
        val relays = BunkerRequestUtils.responseRelays(nostrConnectRequest(listOf(uriRelay)), null, listOf(defaultRelay))
        assertEquals(listOf(uriRelay), relays)
    }

    @Test
    fun `responseRelays prefers the nostrconnect URI relays over a saved app with no relays`() {
        val relays = BunkerRequestUtils.responseRelays(nostrConnectRequest(listOf(uriRelay)), emptyList(), listOf(defaultRelay))
        assertEquals(listOf(uriRelay), relays)
    }

    @Test
    fun `responseRelays merges the nostrconnect URI relays with saved relays`() {
        val relays = BunkerRequestUtils.responseRelays(nostrConnectRequest(listOf(uriRelay)), listOf(savedRelay, uriRelay), listOf(defaultRelay))
        assertEquals(listOf(uriRelay, savedRelay), relays)
    }

    @Test
    fun `responseRelays falls back to defaults for a nostrconnect URI without relays`() {
        val relays = BunkerRequestUtils.responseRelays(nostrConnectRequest(emptyList()), null, listOf(defaultRelay))
        assertEquals(listOf(defaultRelay), relays)
    }

    @Test
    fun `responseRelays ignores the delivering relay of a relay-delivered request`() {
        val request = createAmberBunkerRequest(id = "sign-id", method = "sign_event").copy(relays = listOf(uriRelay))
        assertEquals(listOf(defaultRelay), BunkerRequestUtils.responseRelays(request, null, listOf(defaultRelay)))
        assertEquals(listOf(defaultRelay), BunkerRequestUtils.responseRelays(request, emptyList(), listOf(defaultRelay)))
        assertEquals(listOf(savedRelay), BunkerRequestUtils.responseRelays(request, listOf(savedRelay), listOf(defaultRelay)))
    }

    @Test
    fun `finishRequest keeps other pending requests in the queue`() {
        val connect = createAmberBunkerRequest(id = "connect-id", method = "connect")
        val sign = createAmberBunkerRequest(id = "sign-id", method = "sign_event")
        BunkerRequestUtils.addRequest(sign)
        BunkerRequestUtils.addRequest(connect)

        responder(mockk(relaxed = true)).finishRequest(connect, closeApplication = true)

        assertEquals(listOf("sign-id"), BunkerRequestUtils.getBunkerRequests().map { it.request.id })
    }

    private fun responder(amber: Amber) = BunkerResponder(amber, amber, amber.accountDatabases, amber.relayClient, amber.applicationIOScope, mockk(relaxed = true)) { null }

    private fun amberWithDao(getByKeyReturnsNull: Boolean): Pair<Amber, ApplicationDaos> {
        val daos = relaxedApplicationDaos()
        if (getByKeyReturnsNull) {
            coEvery { daos.applicationDao.getByKey(any()) } returns null
        }
        val nm = mockk<android.app.NotificationManager>(relaxed = true)
        val appContext = mockk<android.content.Context>(relaxed = true)
        every { appContext.getSystemService(android.content.Context.NOTIFICATION_SERVICE) } returns nm
        every { appContext.getSystemService(android.app.NotificationManager::class.java) } returns nm
        val amber = mockk<Amber>(relaxed = true)
        every { amber.getSystemService(android.content.Context.NOTIFICATION_SERVICE) } returns nm
        every { amber.getSystemService(android.app.NotificationManager::class.java) } returns nm
        every { amber.accountDatabases.daos(any()) } returns daos
        every { amber.applicationContext } returns appContext
        every { amber.applicationIOScope } returns CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        return amber to daos
    }

    @Test
    fun `rejecting a queued request for a deleted app does not recreate it`() = runBlocking {
        val (amber, daos) = amberWithDao(getByKeyReturnsNull = true)

        mockkObject(AmberUtils)
        try {
            val errors = mutableListOf<AmberBunkerRequest>()
            coEvery {
                AmberUtils.sendBunkerError(any(), any(), any(), any(), any(), any())
            } answers {
                errors += arg<AmberBunkerRequest>(2)
            }

            responder(amber).sendRejection(
                key = "localKey",
                account = newTestAccount(CoroutineScope(SupervisorJob() + Dispatchers.Default)),
                bunkerRequest = createAmberBunkerRequest(id = "stale-reject"),
                appName = "TestApp",
                rememberType = RememberType.ALWAYS,
                signerType = SignerType.GET_PUBLIC_KEY,
                kind = null,
                onLoading = {},
            )

            coVerify(timeout = 5_000) {
                AmberUtils.sendBunkerError(any(), any(), any(), any(), any(), any())
            }
            coVerify(exactly = 0) { daos.permissionWriteDao.insertApplicationWithPermissions(any()) }
            coVerify(exactly = 0) { daos.permissionWriteDao.insertPermissions(any()) }
            coVerify(exactly = 0) { daos.permissionWriteDao.insertPermissions2(any()) }
            coVerify(exactly = 0) {
                AmberUtils.acceptOrRejectPermission(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            }
            assertEquals(1, errors.size)
        } finally {
            unmockkObject(AmberUtils)
        }
    }

    @Test
    fun `approving a queued request for a deleted app sends an error and inserts nothing`() = runBlocking {
        val (amber, daos) = amberWithDao(getByKeyReturnsNull = true)

        mockkObject(AmberUtils)
        try {
            val errors = mutableListOf<AmberBunkerRequest>()
            coEvery {
                AmberUtils.sendBunkerError(any(), any(), any(), any(), any(), any())
            } answers {
                errors += arg<AmberBunkerRequest>(2)
            }

            responder(amber).sendResult(
                account = newTestAccount(CoroutineScope(SupervisorJob() + Dispatchers.Default)),
                key = "localKey",
                response = "sig",
                bunkerRequest = createAmberBunkerRequest(id = "stale-approve"),
                kind = null,
                onLoading = {},
                rememberType = RememberType.ALWAYS,
            )

            coVerify(timeout = 5_000) {
                AmberUtils.sendBunkerError(any(), any(), any(), any(), any(), any())
            }
            coVerify(exactly = 0) { daos.permissionWriteDao.insertApplicationWithPermissions(any()) }
            coVerify(exactly = 0) { daos.permissionWriteDao.insertPermissions(any()) }
            assertEquals(1, errors.size)
        } finally {
            unmockkObject(AmberUtils)
        }
    }

    @Test
    fun `a rejection is answered even when recording it fails`() = runBlocking {
        val (amber, daos) = amberWithDao(getByKeyReturnsNull = false)
        coEvery { daos.applicationDao.getByKey(any()) } returns mockk<com.greenart7c3.nostrsigner.database.ApplicationWithPermissions>(relaxed = true)

        mockkObject(AmberUtils, com.greenart7c3.nostrsigner.AmberLog)
        try {
            every { com.greenart7c3.nostrsigner.AmberLog.e(any(), any(), any()) } returns Unit
            coEvery { AmberUtils.sendBunkerError(any(), any(), any(), any(), any(), any()) } returns Unit
            coEvery {
                AmberUtils.acceptOrRejectPermission(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            } throws IllegalStateException("boom")

            responder(amber).sendRejection(
                key = "localKey",
                account = newTestAccount(CoroutineScope(SupervisorJob() + Dispatchers.Default)),
                bunkerRequest = createAmberBunkerRequest(id = "failing-reject"),
                appName = "TestApp",
                rememberType = RememberType.ALWAYS,
                signerType = SignerType.GET_PUBLIC_KEY,
                kind = null,
                onLoading = {},
            )

            coVerify(timeout = 5_000) { AmberUtils.sendBunkerError(any(), any(), any(), any(), any(), any()) }
        } finally {
            unmockkObject(AmberUtils, com.greenart7c3.nostrsigner.AmberLog)
        }
    }

    @Test
    fun `getDataFromBunker tolerates malformed sign_event and sign_psbt params`() {
        assertEquals("", BunkerRequestUtils.getDataFromBunker(mockBunkerRequest("sign_event", arrayOf("not json"))))
        assertEquals("", BunkerRequestUtils.getDataFromBunker(mockBunkerRequest("sign_event")))
        assertEquals("", BunkerRequestUtils.getDataFromBunker(mockBunkerRequest("sign_psbt")))
    }

    @Test
    fun `a queued request for a live app is still answered normally`() = runBlocking {
        val (amber, daos) = amberWithDao(getByKeyReturnsNull = false)
        val liveApp = mockk<com.greenart7c3.nostrsigner.database.ApplicationWithPermissions>(relaxed = true)
        coEvery { daos.applicationDao.getByKey(any()) } returns liveApp

        mockkObject(AmberUtils)
        try {
            coEvery {
                AmberUtils.sendBunkerError(any(), any(), any(), any(), any(), any())
            } returns Unit

            responder(amber).sendRejection(
                key = "localKey",
                account = newTestAccount(CoroutineScope(SupervisorJob() + Dispatchers.Default)),
                bunkerRequest = createAmberBunkerRequest(id = "live-reject"),
                appName = "TestApp",
                rememberType = RememberType.NEVER,
                signerType = SignerType.GET_PUBLIC_KEY,
                kind = null,
                onLoading = {},
            )

            coVerify(timeout = 5_000, atLeast = 1) { daos.permissionWriteDao.insertApplicationWithPermissions(any()) }
            coVerify(timeout = 5_000, atLeast = 1) { AmberUtils.sendBunkerError(any(), any(), any(), any(), any(), any()) }
            coVerify(exactly = 1) { daos.permissionWriteDao.insertApplicationWithPermissions(any()) }
            coVerify(exactly = 1) { AmberUtils.sendBunkerError(any(), any(), any(), any(), any(), any()) }
        } finally {
            unmockkObject(AmberUtils)
        }
    }

    @Test
    fun `removeAllForClient drops only that client's queued requests`() {
        val a = createAmberBunkerRequest(id = "a").copy(localKey = "clientA")
        val b = createAmberBunkerRequest(id = "b").copy(localKey = "clientB")
        val idA = a.queueKey.hashCode()
        BunkerRequestUtils.addRequest(a)
        BunkerRequestUtils.addRequest(b)

        val nm = mockk<android.app.NotificationManager>(relaxed = true)
        val context = mockk<android.content.Context>(relaxed = true)
        every { context.getSystemService(android.content.Context.NOTIFICATION_SERVICE) } returns nm

        BunkerRequestUtils.removeAllForClient(context, "clientA")

        assertEquals(listOf("b"), BunkerRequestUtils.getBunkerRequests().map { it.request.id })
        io.mockk.verify(exactly = 1) { nm.cancel(idA) }
        io.mockk.verify(exactly = 0) { nm.cancelAll() }
    }

    @Test
    fun `finishRequest cancels only the finished request notification when others remain`() {
        val (amber, _) = amberWithDao(getByKeyReturnsNull = false)
        val nm = amber.getSystemService(android.app.NotificationManager::class.java)
        val a = createAmberBunkerRequest(id = "a")
        val b = createAmberBunkerRequest(id = "b")
        val idA = a.queueKey.hashCode()
        BunkerRequestUtils.addRequest(a)
        BunkerRequestUtils.addRequest(b)

        responder(amber).finishRequest(a, closeApplication = false)

        assertEquals(listOf("b"), BunkerRequestUtils.getBunkerRequests().map { it.request.id })
        io.mockk.verify(exactly = 1) { nm.cancel(idA) }
        io.mockk.verify(exactly = 0) { nm.cancelAll() }
    }

    @Test
    fun `finishRequest with closeActivity false cancels only that notification and leaves activity open`() {
        val (amber, _) = amberWithDao(getByKeyReturnsNull = false)
        val nm = amber.getSystemService(android.app.NotificationManager::class.java)
        val activity = mockk<android.app.Activity>(relaxed = true)
        val a = createAmberBunkerRequest(id = "a")
        val idA = a.queueKey.hashCode()
        BunkerRequestUtils.addRequest(a)

        BunkerResponder(amber, amber, amber.accountDatabases, amber.relayClient, amber.applicationIOScope, mockk(relaxed = true)) { activity }
            .finishRequest(a, closeApplication = true, closeActivity = false)

        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
        io.mockk.verify(exactly = 1) { nm.cancel(idA) }
        io.mockk.verify(exactly = 0) { nm.cancelAll() }
        io.mockk.verify(exactly = 0) { activity.finishAndRemoveTask() }
    }

    @Test
    fun `takeIf removes matching request and leaves non-matching requests queued`() {
        val a = createAmberBunkerRequest(id = "a")
        BunkerRequestUtils.addRequest(a)

        assertNull(BunkerRequestUtils.takeIf(a.queueKey) { false })
        assertEquals(listOf("a"), BunkerRequestUtils.getBunkerRequests().map { it.request.id })

        val taken = BunkerRequestUtils.takeIf(a.queueKey) { true }
        assertEquals(a.queueKey, taken?.queueKey)
        assertTrue(BunkerRequestUtils.getBunkerRequests().isEmpty())
        assertNull(BunkerRequestUtils.takeIf(a.queueKey) { true })
    }

    @Test
    fun `sendBunkerResponse bypasses dead proxy check for private LAN relays but fails fast for public relays`() = runBlocking {
        val (amber, _) = amberWithDao(getByKeyReturnsNull = false)
        val relayClient = amber.relayClient
        every { amber.settings } returns AmberSettings(torMode = TorMode.BUILTIN, proxyPort = 9050)
        every { relayClient.isSocksProxyAlive(any(), any()) } returns false
        every { relayClient.ensureConnected() } returns Unit

        mockkObject(AmberLog, ToastManager)
        mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt", "com.greenart7c3.nostrsigner.common.Nip46RepliesKt")
        try {
            every { AmberLog.d(any(), any<String>()) } returns Unit
            every { ToastManager.toast(any(), any()) } returns Unit
            every { getStringBlocking(any(), *anyVararg()) } returns ""
            coEvery { publishNip46Reply(any(), any(), any(), any(), any(), any(), any()) } returns true

            val account = newTestAccount(CoroutineScope(SupervisorJob() + Dispatchers.Default))
            val request = createAmberBunkerRequest(id = "lan-reply")
            val response = BunkerResponse(id = "lan-reply", result = "pong", error = null)

            var lanDone: Boolean? = null
            responder(amber).sendBunkerResponse(
                account = account,
                bunkerRequest = request,
                bunkerResponse = response,
                relays = listOf(NormalizedRelayUrl("ws://10.0.0.5:7777/")),
                onLoading = {},
                onDone = { lanDone = it },
                attempts = 1,
            )
            assertEquals(true, lanDone)
            verify(exactly = 0) { relayClient.isSocksProxyAlive(any(), any()) }
            coVerify(exactly = 1) { publishNip46Reply(any(), any(), any(), any(), any(), any(), any()) }

            var publicDone: Boolean? = null
            responder(amber).sendBunkerResponse(
                account = account,
                bunkerRequest = request,
                bunkerResponse = response,
                relays = listOf(NormalizedRelayUrl("wss://relay.example.com/")),
                onLoading = {},
                onDone = { publicDone = it },
                attempts = 1,
            )
            assertEquals(false, publicDone)
            verify(exactly = 1) { relayClient.isSocksProxyAlive("127.0.0.1", 9050) }
            verify(exactly = 1) { ToastManager.toast(any(), any()) }
        } finally {
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt", "com.greenart7c3.nostrsigner.common.Nip46RepliesKt")
            unmockkObject(AmberLog, ToastManager)
        }
    }

    @Test
    fun `sendBunkerResponse skips background log writes when privacyMode is enabled`() = runBlocking {
        val (amber, _) = amberWithDao(getByKeyReturnsNull = false)
        val logDao = mockk<LogDao>(relaxed = true)
        val logDb = mockk<LogDatabase>(relaxed = true) { every { dao() } returns logDao }
        every { amber.accountDatabases.getLogDatabase(any()) } returns logDb
        every { amber.settings } returns AmberSettings(privacyMode = true)
        every { amber.relayClient.ensureConnected() } returns Unit

        mockkObject(AmberLog)
        mockkStatic("com.greenart7c3.nostrsigner.common.Nip46RepliesKt")
        try {
            every { AmberLog.d(any(), any<String>()) } returns Unit
            coEvery { publishNip46Reply(any(), any(), any(), any(), any(), any(), any()) } returns true

            responder(amber).sendBunkerResponse(
                account = newTestAccount(CoroutineScope(SupervisorJob() + Dispatchers.Default)),
                bunkerRequest = createAmberBunkerRequest(id = "priv-reply"),
                bunkerResponse = BunkerResponse(id = "priv-reply", result = "pong", error = null),
                relays = listOf(NormalizedRelayUrl("wss://relay.example.com/")),
                onLoading = {},
                onDone = {},
                attempts = 1,
            )

            coVerify(exactly = 0) { logDao.insertLogIfEnabled(any()) }
        } finally {
            unmockkStatic("com.greenart7c3.nostrsigner.common.Nip46RepliesKt")
            unmockkObject(AmberLog)
        }
    }

    @Test
    fun `sendBunkerResponse ensures built-in Tor transport only for public relays`() = runBlocking {
        val (amber, _) = amberWithDao(getByKeyReturnsNull = false)
        every { amber.settings } returns AmberSettings(torMode = TorMode.BUILTIN, proxyPort = 9050)
        every { amber.relayClient.isSocksProxyAlive(any(), any()) } returns true
        every { amber.relayClient.ensureConnected() } returns Unit

        var transportChecks = 0
        val bunkerResponder = BunkerResponder(
            appContext = amber,
            settingsStore = amber,
            accountRepository = amber.accountDatabases,
            relayClient = amber.relayClient,
            scope = amber.applicationIOScope,
            localBunkerRelay = mockk(relaxed = true),
            ensureTransportReady = {
                transportChecks++
                true
            },
            currentActivity = { null },
        )

        mockkObject(AmberLog)
        mockkStatic("com.greenart7c3.nostrsigner.common.Nip46RepliesKt")
        try {
            every { AmberLog.d(any(), any<String>()) } returns Unit
            coEvery { publishNip46Reply(any(), any(), any(), any(), any(), any(), any()) } returns true

            val account = newTestAccount(CoroutineScope(SupervisorJob() + Dispatchers.Default))
            val request = createAmberBunkerRequest(id = "tor-reply")
            val response = BunkerResponse(id = "tor-reply", result = "pong", error = null)

            bunkerResponder.sendBunkerResponse(
                account = account,
                bunkerRequest = request,
                bunkerResponse = response,
                relays = listOf(NormalizedRelayUrl("ws://127.0.0.1:7777/")),
                onLoading = {},
                onDone = {},
                attempts = 1,
            )
            assertEquals(0, transportChecks)

            bunkerResponder.sendBunkerResponse(
                account = account,
                bunkerRequest = request,
                bunkerResponse = response,
                relays = listOf(NormalizedRelayUrl("wss://relay.example.com/")),
                onLoading = {},
                onDone = {},
                attempts = 1,
            )
            assertEquals(1, transportChecks)
        } finally {
            unmockkStatic("com.greenart7c3.nostrsigner.common.Nip46RepliesKt")
            unmockkObject(AmberLog)
        }
    }
}
