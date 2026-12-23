package com.greenart7c3.nostrsigner.common.relays

import com.greenart7c3.nostrsigner.common.AmberJson
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.utils.TimeUtils
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.UUID
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRelayServerTest {
    private val signer = NostrSignerInternal(KeyPair())
    private val http = HttpClient.newHttpClient()
    private val servers = mutableListOf<LocalRelayServer>()
    private val sockets = mutableListOf<WebSocket>()

    private object SilentLogger : LocalRelayServer.Logger {
        override fun d(message: String) = Unit

        override fun i(message: String) = Unit

        override fun e(
            message: String,
            throwable: Throwable?,
        ) = Unit
    }

    private class Client(
        val socket: WebSocket,
        val messages: LinkedBlockingQueue<JsonArray>,
    )

    @After
    fun tearDown() {
        sockets.forEach { runCatching { it.abort() } }
        servers.forEach { it.stop() }
    }

    private fun relay(storesEphemeral: Boolean): LocalRelayServer {
        val server = LocalRelayServer(SilentLogger, { emptySet() }, storesEphemeral = storesEphemeral)
        servers += server
        assertEquals(LocalRelayServer.Status.RUNNING, server.start(0))
        return server
    }

    private fun connect(server: LocalRelayServer): Client {
        val messages = LinkedBlockingQueue<JsonArray>()
        val listener = object : WebSocket.Listener {
            private val buffer = StringBuilder()

            override fun onText(
                webSocket: WebSocket,
                data: CharSequence,
                last: Boolean,
            ): CompletionStage<*>? {
                buffer.append(data)
                if (last) {
                    messages.add(AmberJson.parse(buffer.toString()).jsonArray)
                    buffer.setLength(0)
                }
                webSocket.request(1)
                return null
            }
        }
        val socket = http.newWebSocketBuilder()
            .buildAsync(URI("ws://127.0.0.1:${server.boundPort}/"), listener)
            .get(5, TimeUnit.SECONDS)
        sockets += socket
        return Client(socket, messages)
    }

    private fun Client.send(vararg command: JsonElement) {
        socket.sendText(JsonArray(command.toList()).toString(), true).get(5, TimeUnit.SECONDS)
    }

    private fun Client.next(): JsonArray? = messages.poll(5, TimeUnit.SECONDS)

    private fun Client.nextOfType(type: String): JsonArray {
        while (true) {
            val message = next() ?: throw AssertionError("no $type message")
            if (message[0].jsonPrimitive.content == type) return message
        }
    }

    private fun event(kind: Int): Event {
        val contentKeepingIdsDistinctWithinASecond = UUID.randomUUID().toString()
        return signer.signerSync.sign(TimeUtils.now(), kind, emptyArray(), contentKeepingIdsDistinctWithinASecond)
    }

    private fun Client.publish(event: Event) {
        send(JsonPrimitive("EVENT"), AmberJson.parse(event.toJson()))
        val ok = nextOfType("OK")
        assertEquals(event.id, ok[1].jsonPrimitive.content)
        assertTrue(ok[2].jsonPrimitive.boolean)
    }

    private fun Client.subscribe(
        subId: String,
        kind: Int,
    ): List<String> {
        send(JsonPrimitive("REQ"), JsonPrimitive(subId), JsonObject(mapOf("kinds" to JsonArray(listOf(JsonPrimitive(kind))))))
        val ids = mutableListOf<String>()
        while (true) {
            val message = next() ?: throw AssertionError("no EOSE")
            when (message[0].jsonPrimitive.content) {
                "EVENT" -> ids += message[2].jsonObject.getValue("id").jsonPrimitive.content
                "EOSE" -> return ids
            }
        }
    }

    @Test
    fun storedEventsReachLaterSubscriptions() {
        val server = relay(storesEphemeral = true)
        val client = connect(server)
        val stored = event(24133)
        client.publish(stored)
        assertEquals(listOf(stored.id), client.subscribe("sub", 24133))
    }

    @Test
    fun ephemeralEventsOnlyReachLiveSubscriptionsWhenNotStored() {
        val server = relay(storesEphemeral = false)
        val publisher = connect(server)
        val early = event(24133)
        publisher.publish(early)

        val subscriber = connect(server)
        assertEquals(emptyList<String>(), subscriber.subscribe("sub", 24133))

        val live = event(24133)
        publisher.publish(live)
        val delivered = subscriber.nextOfType("EVENT")
        assertEquals("sub", delivered[1].jsonPrimitive.content)
        assertEquals(live.id, delivered[2].jsonObject.getValue("id").jsonPrimitive.content)

        val duplicate = live
        publisher.publish(duplicate)
        assertNull(subscriber.messages.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun regularKindsAreStoredEvenWhenEphemeralOnesAreNot() {
        val server = relay(storesEphemeral = false)
        val client = connect(server)
        val note = event(1)
        client.publish(note)
        assertEquals(listOf(note.id), client.subscribe("notes", 1))
    }

    @Test
    fun malformedCommandsGetANotice() {
        val server = relay(storesEphemeral = true)
        val client = connect(server)
        client.socket.sendText("not json", true).get(5, TimeUnit.SECONDS)
        client.nextOfType("NOTICE")
        client.send(JsonPrimitive("REQ"), JsonPrimitive("sub"))
        assertEquals("REQ needs at least one filter", client.nextOfType("NOTICE")[1].jsonPrimitive.content)
    }

    @Test
    fun lifecycleHandlesDisallowedPortInUseInvalidPortAndRelayUrl() {
        val disallowed = LocalRelayServer(SilentLogger, { emptySet() }, isAllowed = { false })
        servers += disallowed
        assertEquals(LocalRelayServer.Status.STOPPED, disallowed.start(0))
        assertNull(disallowed.relayUrl())

        val failed = LocalRelayServer(SilentLogger, { emptySet() })
        servers += failed
        assertEquals(LocalRelayServer.Status.FAILED, failed.start(-1))
        assertNull(failed.relayUrl())

        ServerSocket(0, 1, InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))).use { occupied ->
            val inUse = LocalRelayServer(SilentLogger, { emptySet() })
            servers += inUse
            assertEquals(LocalRelayServer.Status.IN_USE, inUse.start(occupied.localPort))
            assertNull(inUse.relayUrl())
        }

        val running = relay(storesEphemeral = true)
        assertEquals(LocalRelayServer.Status.RUNNING, running.start(0))
        assertEquals("ws://127.0.0.1:${running.boundPort}/", running.relayUrl()?.url)
    }

    @Test
    fun immediateTcpCloseAndMaxClientCapAreHandledGracefully() {
        val errors = java.util.concurrent.CopyOnWriteArrayList<String>()
        val logger = object : LocalRelayServer.Logger {
            override fun d(message: String) = Unit

            override fun i(message: String) = Unit

            override fun e(message: String, throwable: Throwable?) {
                errors += message
            }
        }
        val server = LocalRelayServer(logger, { error("boom") }, storesEphemeral = true)
        servers += server
        assertEquals(LocalRelayServer.Status.RUNNING, server.start(0))

        Socket(InetAddress.getLoopbackAddress(), server.boundPort).close()

        val client = connect(server)
        client.publish(event(1))
        assertTrue(errors.any { it.contains("Could not refresh approved relay senders") })

        val rawSockets = mutableListOf<Socket>()
        try {
            repeat(66) {
                rawSockets += Socket(InetAddress.getLoopbackAddress(), server.boundPort)
            }
            val deadline = System.currentTimeMillis() + 3_000
            while (System.currentTimeMillis() < deadline && errors.none { it.contains("Too many clients") }) {
                Thread.sleep(20)
            }
            assertTrue(errors.any { it.contains("Too many clients") })
        } finally {
            rawSockets.forEach { runCatching { it.close() } }
        }
    }
}
