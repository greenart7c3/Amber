package com.greenart7c3.nostrsigner.ui.actions

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.input.TextFieldValue
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.checkNotInMainThread
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.could_not_connect_to_relay
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.service.LocalNetworkAccess
import com.greenart7c3.nostrsigner.service.hasLocalNetworkPermission
import com.greenart7c3.nostrsigner.ui.ToastManager
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocket
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocketListener
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebsocketBuilder
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.resources.StringResource
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class BunkerRelayProbeTest {
    private val testRelay = NormalizedRelayUrl("ws://10.0.0.5:7777/")
    private lateinit var context: Context

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, ToastManager, LocalNetworkAccess)
            mockkStatic(android.util.Log::class)
            mockkStatic(
                "com.greenart7c3.nostrsigner.MainThreadCheckerKt",
                "com.greenart7c3.nostrsigner.commonsui.StringsKt",
                "com.greenart7c3.nostrsigner.service.LocalNetworkAccessKt",
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic(
                "com.greenart7c3.nostrsigner.MainThreadCheckerKt",
                "com.greenart7c3.nostrsigner.commonsui.StringsKt",
                "com.greenart7c3.nostrsigner.service.LocalNetworkAccessKt",
            )
            unmockkStatic(android.util.Log::class)
            unmockkObject(AmberLog, ToastManager, LocalNetworkAccess)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, ToastManager, LocalNetworkAccess, answers = true, recordedCalls = true)
        clearStaticMockk(
            android.util.Log::class,
            Class.forName("com.greenart7c3.nostrsigner.MainThreadCheckerKt").kotlin,
            Class.forName("com.greenart7c3.nostrsigner.commonsui.StringsKt").kotlin,
            Class.forName("com.greenart7c3.nostrsigner.service.LocalNetworkAccessKt").kotlin,
        )
        context = mockk(relaxed = true)
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { android.util.Log.d(any(), any()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0
        every { android.util.Log.w(any<String>(), any<String>()) } returns 0
        every { android.util.Log.w(any<String>(), any<String>(), any()) } returns 0
        every { android.util.Log.i(any(), any()) } returns 0
        every { checkNotInMainThread() } returns Unit
    }

    private fun fakeBuilder(
        canConnect: Boolean = true,
        onConnect: (WebSocketListener) -> Unit = {},
        onSend: (String, WebSocketListener) -> Boolean = { _, _ -> false },
        onDisconnect: (WebSocketListener) -> Unit = {},
    ): WebsocketBuilder = object : WebsocketBuilder {
        override fun canConnect(url: NormalizedRelayUrl): Boolean = canConnect

        override fun build(url: NormalizedRelayUrl, out: WebSocketListener): WebSocket = object : WebSocket {
            override fun needsReconnect(): Boolean = false

            override fun connect() {
                onConnect(out)
            }

            override fun disconnect() {
                onDisconnect(out)
            }

            override fun send(msg: String): Boolean = onSend(msg, out)
        }
    }

    @Test
    fun immediateConnectionFailureOffersToAddOnceAndReturnsPromptly() = runBlocking {
        val offers = mutableListOf<Pair<StringResource, () -> Unit>>()
        val disconnects = AtomicInteger(0)
        var added = false
        val factory = fakeBuilder(
            onConnect = { out -> out.onFailure(IOException("Connection refused"), null, "Connection refused") },
            onDisconnect = { disconnects.incrementAndGet() },
        )

        val start = System.currentTimeMillis()
        probeBunkerRelay(
            relay = testRelay,
            factory = factory,
            context = context,
            add = { added = true },
            connectionTimeout = 10.seconds,
            onOfferToAdd = { message, accept -> offers += message to accept },
        )
        val elapsedMs = System.currentTimeMillis() - start

        assertTrue("Expected prompt return, took ${elapsedMs}ms", elapsedMs < 3_000)
        assertEquals(1, offers.size)
        assertEquals(Res.string.could_not_connect_to_relay, offers.single().first)
        assertFalse(added)
        assertTrue(disconnects.get() >= 1)

        offers.single().second()
        assertTrue(added)
    }

    @Test
    fun repeatedOnFailureCallbacksStillOfferToAddOnlyOnce() = runBlocking {
        val offers = mutableListOf<StringResource>()
        val disconnectFailureFired = AtomicBoolean(false)
        val factory = fakeBuilder(
            onConnect = { out ->
                out.onFailure(IOException("first"), null, "first")
                out.onFailure(IOException("second"), null, "second")
            },
            onDisconnect = { out ->
                if (disconnectFailureFired.compareAndSet(false, true)) {
                    out.onFailure(IOException("on disconnect"), null, "on disconnect")
                }
            },
        )

        probeBunkerRelay(
            relay = testRelay,
            factory = factory,
            context = context,
            add = {},
            connectionTimeout = 5.seconds,
            onOfferToAdd = { message, _ -> offers += message },
        )

        assertEquals(listOf(Res.string.could_not_connect_to_relay), offers)
    }

    @Test
    fun timeoutWithoutFailureOffersToAddOnce() = runBlocking {
        val offers = mutableListOf<StringResource>()
        val factory = fakeBuilder(canConnect = false)

        probeBunkerRelay(
            relay = testRelay,
            factory = factory,
            context = context,
            add = {},
            connectionTimeout = 150.milliseconds,
            onOfferToAdd = { message, _ -> offers += message },
        )

        assertEquals(listOf(Res.string.could_not_connect_to_relay), offers)
    }

    @Test
    fun cancellationClosesProbeAndOffersNothingEvenWhenDisconnectTriggersFailure() = runBlocking {
        val connectAttempted = CompletableDeferred<Unit>()
        val disconnected = AtomicBoolean(false)
        val offers = mutableListOf<StringResource>()
        val factory = fakeBuilder(
            onConnect = { connectAttempted.complete(Unit) },
            onDisconnect = { out ->
                if (disconnected.compareAndSet(false, true)) {
                    out.onFailure(IOException("Canceled"), null, "Canceled")
                }
            },
        )

        val job = launch(Dispatchers.IO) {
            probeBunkerRelay(
                relay = testRelay,
                factory = factory,
                context = context,
                add = {},
                connectionTimeout = 10.seconds,
                onOfferToAdd = { message, _ -> offers += message },
            )
        }

        withTimeout(3_000) { connectAttempted.await() }
        job.cancelAndJoin()

        assertTrue(disconnected.get())
        assertTrue(offers.isEmpty())
    }

    @Test
    fun onFailureAfterOnConnectedDoesNotTriggerCouldNotConnectOffer() = runBlocking {
        val offers = mutableListOf<StringResource>()
        val addCount = AtomicInteger(0)
        val subscribedId = AtomicReference<String?>(null)
        val factory = fakeBuilder(
            onConnect = { out ->
                out.onOpen(5, false)
            },
            onSend = { msg, out ->
                val array = Json.parseToJsonElement(msg).jsonArray
                when (array[0].jsonPrimitive.content) {
                    "REQ" -> {
                        subscribedId.set(array[1].jsonPrimitive.content)
                        true
                    }
                    "EVENT" -> {
                        val eventJson = array[1].toString()
                        val eventId = array[1].jsonObject["id"]!!.jsonPrimitive.content
                        val subId = subscribedId.get()
                        launch(Dispatchers.IO) {
                            out.onMessage("""["OK","$eventId",true,""]""")
                            if (subId != null) {
                                out.onMessage("""["EVENT","$subId",$eventJson]""")
                            }
                            out.onFailure(IOException("late disconnect"), null, "late disconnect")
                        }
                        true
                    }
                    else -> false
                }
            },
        )

        probeBunkerRelay(
            relay = testRelay,
            factory = factory,
            context = context,
            add = { addCount.incrementAndGet() },
            connectionTimeout = 5.seconds,
            onOfferToAdd = { message, _ -> offers += message },
        )

        assertEquals(1, addCount.get())
        assertTrue(offers.isEmpty())
    }

    @Test
    fun onAddRelayIgnoresReEntryWhileLoading() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val textField = mutableStateOf(TextFieldValue("10.0.0.5:7777"))
            val isLoading = mutableStateOf(true)
            val relays = mutableStateListOf<NormalizedRelayUrl>()
            val savedCalls = AtomicInteger(0)

            onAddRelay(
                textFieldRelay = textField,
                isLoading = isLoading,
                relays2 = relays,
                scope = scope,
                savedRelays = {
                    savedCalls.incrementAndGet()
                    emptySet()
                },
                factory = fakeBuilder(),
                context = context,
                onDone = {},
            )

            assertEquals(0, savedCalls.get())
            assertEquals("10.0.0.5:7777", textField.value.text)
            assertTrue(isLoading.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun onAddRelayDeduplicatesAcceptedOffer() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val acceptedCallback = AtomicReference<(() -> Unit)?>(null)
        try {
            every { getStringBlocking(any(), *anyVararg()) } returns ""
            every { ToastManager.toast(any(), any(), any(), any()) } answers {
                acceptedCallback.set(arg<() -> Unit>(2))
            }

            val textField = mutableStateOf(TextFieldValue("10.0.0.5:7777"))
            val isLoading = mutableStateOf(false)
            val relays = mutableStateListOf<NormalizedRelayUrl>()
            val doneCount = AtomicInteger(0)
            val failingFactory = fakeBuilder(
                onConnect = { out -> out.onFailure(IOException("refused"), null, "refused") },
            )

            onAddRelay(
                textFieldRelay = textField,
                isLoading = isLoading,
                relays2 = relays,
                scope = scope,
                savedRelays = { emptySet() },
                factory = failingFactory,
                context = context,
                onDone = { doneCount.incrementAndGet() },
            )

            withTimeout(3_000) {
                while (isLoading.value || acceptedCallback.get() == null) delay(10)
            }
            assertEquals("", textField.value.text)
            assertFalse(isLoading.value)

            val accept = acceptedCallback.get()!!
            accept()
            accept()
            assertEquals(listOf(testRelay), relays.toList())
            assertEquals(1, doneCount.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun onAddRelayResetsLoadingAndClearsFieldWhenSavedRelaysThrows() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, _ -> })
        try {
            val textField = mutableStateOf(TextFieldValue("10.0.0.5:7777"))
            val isLoading = mutableStateOf(false)
            val relays = mutableStateListOf<NormalizedRelayUrl>()

            onAddRelay(
                textFieldRelay = textField,
                isLoading = isLoading,
                relays2 = relays,
                scope = scope,
                savedRelays = { error("db failure") },
                factory = fakeBuilder(),
                context = context,
                onDone = {},
            )

            withTimeout(3_000) {
                while (isLoading.value || textField.value.text.isNotEmpty()) delay(10)
            }
            assertFalse(isLoading.value)
            assertEquals("", textField.value.text)
            assertTrue(relays.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun literalLanRelayRequestsPermissionUpFrontAndSuppressesGenericErrorOnDenial() = runBlocking {
        val connectAttempts = AtomicInteger(0)
        val requestedHosts = mutableListOf<String>()
        val offers = mutableListOf<StringResource>()
        val factory = fakeBuilder(
            onConnect = { out ->
                connectAttempts.incrementAndGet()
                out.onFailure(IOException("timeout"), null, "timeout")
            },
        )

        val outcome = probeBunkerRelay(
            relay = NormalizedRelayUrl("ws://umbrel.local:4848/"),
            factory = factory,
            context = context,
            add = {},
            connectionTimeout = 5.seconds,
            onOfferToAdd = { message, _ -> offers += message },
            localNetwork = LocalNetworkProbePolicy(
                isProxied = false,
                isPermissionMissing = { true },
                isRelayOnLocalNetwork = { _, _ -> true },
                requestPermission = { host ->
                    requestedHosts += host
                    false
                },
            ),
        )

        assertEquals(RelayProbeOutcome.PERMISSION_DENIED, outcome)
        assertEquals(listOf("umbrel.local"), requestedHosts)
        assertEquals(0, connectAttempts.get())
        assertTrue(offers.isEmpty())
    }

    @Test
    fun dnsResolvedLanRelayRequestsPermissionAfterFailureAndRetriesOnGrant() = runBlocking {
        val connectAttempts = AtomicInteger(0)
        val requestedHosts = mutableListOf<String>()
        val offers = mutableListOf<StringResource>()
        val addCount = AtomicInteger(0)
        val subscribedId = AtomicReference<String?>(null)
        val factory = fakeBuilder(
            onConnect = { out ->
                if (connectAttempts.incrementAndGet() == 1) {
                    out.onFailure(IOException("blocked by LNP"), null, "blocked by LNP")
                } else {
                    out.onOpen(5, false)
                }
            },
            onSend = { msg, out ->
                val array = Json.parseToJsonElement(msg).jsonArray
                when (array[0].jsonPrimitive.content) {
                    "REQ" -> {
                        subscribedId.set(array[1].jsonPrimitive.content)
                        true
                    }
                    "EVENT" -> {
                        val eventJson = array[1].toString()
                        val eventId = array[1].jsonObject["id"]!!.jsonPrimitive.content
                        val subId = subscribedId.get()
                        launch(Dispatchers.IO) {
                            out.onMessage("""["OK","$eventId",true,""]""")
                            if (subId != null) {
                                out.onMessage("""["EVENT","$subId",$eventJson]""")
                            }
                        }
                        true
                    }
                    else -> false
                }
            },
        )

        val outcome = probeBunkerRelay(
            relay = NormalizedRelayUrl("wss://relay.example.com/"),
            factory = factory,
            context = context,
            add = { addCount.incrementAndGet() },
            connectionTimeout = 5.seconds,
            onOfferToAdd = { message, _ -> offers += message },
            localNetwork = LocalNetworkProbePolicy(
                isProxied = false,
                isPermissionMissing = { connectAttempts.get() <= 1 },
                isRelayOnLocalNetwork = { _, _ -> true },
                requestPermission = { host ->
                    requestedHosts += host
                    true
                },
            ),
        )

        assertEquals(RelayProbeOutcome.COMPLETED, outcome)
        assertEquals(listOf("relay.example.com"), requestedHosts)
        assertEquals(2, connectAttempts.get())
        assertEquals(1, addCount.get())
        assertTrue(offers.isEmpty())
    }

    @Test
    fun literalLanRelayRequestsPermissionUpFrontAndProbesWhenGranted() = runBlocking {
        val connectAttempts = AtomicInteger(0)
        val requestedHosts = mutableListOf<String>()
        val offers = mutableListOf<StringResource>()
        val addCount = AtomicInteger(0)
        val subscribedId = AtomicReference<String?>(null)
        val factory = fakeBuilder(
            onConnect = { out ->
                connectAttempts.incrementAndGet()
                out.onOpen(5, false)
            },
            onSend = { msg, out ->
                val array = Json.parseToJsonElement(msg).jsonArray
                when (array[0].jsonPrimitive.content) {
                    "REQ" -> {
                        subscribedId.set(array[1].jsonPrimitive.content)
                        true
                    }
                    "EVENT" -> {
                        val eventJson = array[1].toString()
                        val eventId = array[1].jsonObject["id"]!!.jsonPrimitive.content
                        val subId = subscribedId.get()
                        launch(Dispatchers.IO) {
                            out.onMessage("""["OK","$eventId",true,""]""")
                            if (subId != null) {
                                out.onMessage("""["EVENT","$subId",$eventJson]""")
                            }
                        }
                        true
                    }
                    else -> false
                }
            },
        )

        val outcome = probeBunkerRelay(
            relay = testRelay,
            factory = factory,
            context = context,
            add = { addCount.incrementAndGet() },
            connectionTimeout = 5.seconds,
            onOfferToAdd = { message, _ -> offers += message },
            localNetwork = LocalNetworkProbePolicy(
                isProxied = false,
                isPermissionMissing = { true },
                isRelayOnLocalNetwork = { _, _ -> true },
                requestPermission = { host ->
                    requestedHosts += host
                    true
                },
            ),
        )

        assertEquals(RelayProbeOutcome.COMPLETED, outcome)
        assertEquals(listOf("10.0.0.5"), requestedHosts)
        assertEquals(1, connectAttempts.get())
        assertEquals(1, addCount.get())
        assertTrue(offers.isEmpty())
    }

    @Test
    fun dnsResolvedLanRelayOffersGenericErrorWhenRetryStillFailsAndSuppressesOnDenial() = runBlocking {
        val retryConnects = AtomicInteger(0)
        val retryOffers = mutableListOf<StringResource>()
        val retryRequests = mutableListOf<String>()
        val retryOutcome = probeBunkerRelay(
            relay = NormalizedRelayUrl("wss://relay.example.com/"),
            factory = fakeBuilder(
                onConnect = { out ->
                    retryConnects.incrementAndGet()
                    out.onFailure(IOException("still offline"), null, "still offline")
                },
            ),
            context = context,
            add = {},
            connectionTimeout = 5.seconds,
            onOfferToAdd = { message, _ -> retryOffers += message },
            localNetwork = LocalNetworkProbePolicy(
                isProxied = false,
                isPermissionMissing = { retryConnects.get() <= 1 },
                isRelayOnLocalNetwork = { _, _ -> true },
                requestPermission = { host ->
                    retryRequests += host
                    true
                },
            ),
        )

        assertEquals(RelayProbeOutcome.COMPLETED, retryOutcome)
        assertEquals(listOf("relay.example.com"), retryRequests)
        assertEquals(2, retryConnects.get())
        assertEquals(listOf(Res.string.could_not_connect_to_relay), retryOffers)

        val deniedConnects = AtomicInteger(0)
        val deniedOffers = mutableListOf<StringResource>()
        val deniedOutcome = probeBunkerRelay(
            relay = NormalizedRelayUrl("wss://relay.example.com/"),
            factory = fakeBuilder(
                onConnect = { out ->
                    deniedConnects.incrementAndGet()
                    out.onFailure(IOException("blocked"), null, "blocked")
                },
            ),
            context = context,
            add = {},
            connectionTimeout = 5.seconds,
            onOfferToAdd = { message, _ -> deniedOffers += message },
            localNetwork = LocalNetworkProbePolicy(
                isProxied = false,
                isPermissionMissing = { true },
                isRelayOnLocalNetwork = { _, _ -> true },
                requestPermission = { false },
            ),
        )

        assertEquals(RelayProbeOutcome.PERMISSION_DENIED, deniedOutcome)
        assertEquals(1, deniedConnects.get())
        assertTrue(deniedOffers.isEmpty())
    }

    @Test
    fun loopbackProxiedAndDeadPublicRelaysNeverRequestLocalNetworkPermission() = runBlocking {
        val requestedHosts = mutableListOf<String>()
        val failingFactory = fakeBuilder(
            onConnect = { out -> out.onFailure(IOException("refused"), null, "refused") },
        )

        listOf(
            Triple(NormalizedRelayUrl("ws://127.0.0.1:7777/"), false, false),
            Triple(NormalizedRelayUrl("wss://relay.example.com/"), true, true),
            Triple(NormalizedRelayUrl("wss://dead.example.com/"), false, false),
        ).forEach { (relay, proxied, resolvesLan) ->
            val offers = mutableListOf<StringResource>()
            val outcome = probeBunkerRelay(
                relay = relay,
                factory = failingFactory,
                context = context,
                add = {},
                connectionTimeout = 5.seconds,
                onOfferToAdd = { message, _ -> offers += message },
                localNetwork = LocalNetworkProbePolicy(
                    isProxied = proxied,
                    isPermissionMissing = { true },
                    isRelayOnLocalNetwork = { _, _ -> resolvesLan },
                    requestPermission = { host ->
                        requestedHosts += host
                        true
                    },
                ),
            )
            assertEquals(RelayProbeOutcome.COMPLETED, outcome)
            assertEquals(listOf(Res.string.could_not_connect_to_relay), offers)
        }

        assertTrue(requestedHosts.isEmpty())
    }

    @Test
    fun onAddRelayPreservesInputFieldWhenLocalNetworkPermissionIsDenied() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            every { hasLocalNetworkPermission(any()) } returns false
            coEvery { LocalNetworkAccess.requestInteractive("10.0.0.5") } returns false

            val textField = mutableStateOf(TextFieldValue("10.0.0.5:7777"))
            val isLoading = mutableStateOf(false)
            val relays = mutableStateListOf<NormalizedRelayUrl>()
            val connectAttempts = AtomicInteger(0)
            val factory = fakeBuilder(
                onConnect = { out ->
                    connectAttempts.incrementAndGet()
                    out.onFailure(IOException("timeout"), null, "timeout")
                },
            )

            onAddRelay(
                textFieldRelay = textField,
                isLoading = isLoading,
                relays2 = relays,
                scope = scope,
                savedRelays = { emptySet() },
                factory = factory,
                context = context,
                onDone = {},
            )

            withTimeout(3_000) {
                while (isLoading.value) delay(10)
            }
            assertEquals("10.0.0.5:7777", textField.value.text)
            assertEquals(0, connectAttempts.get())
            assertTrue(relays.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
