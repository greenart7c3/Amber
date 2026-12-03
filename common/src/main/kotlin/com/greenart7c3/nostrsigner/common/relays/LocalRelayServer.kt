package com.greenart7c3.nostrsigner.common.relays

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.greenart7c3.nostrsigner.common.textOf
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.InputStream
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

open class LocalRelayServer(
    private val logger: Logger,
    private val approvedSenders: () -> Set<String>,
    private val tagThread: () -> Unit = {},
    private val isAllowed: () -> Boolean = { true },
    private val storesEphemeral: Boolean = true,
) {
    enum class Status { STOPPED, RUNNING, IN_USE, FAILED }

    interface Logger {
        fun d(message: String)

        fun i(message: String)

        fun e(message: String, throwable: Throwable? = null)
    }

    companion object {
        const val TAG = "LocalBunkerRelay"

        const val DEFAULT_PORT = 7777
        const val DEBUG_PORT = 7778

        const val LOCAL_CLIENT_MAX_MESSAGE_BYTES = 1024 * 1024

        private val IPV4_LOOPBACK: InetAddress = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))
    }

    val status = MutableStateFlow(Status.STOPPED)

    @Volatile
    var boundPort: Int = 0
        private set

    private var server: ServerSocket? = null
    private var core: RelayCore? = null

    fun relayUrl(): NormalizedRelayUrl? = if (status.value == Status.RUNNING) RelayUrlNormalizer.normalizeOrNull("ws://127.0.0.1:$boundPort/") else null

    @Synchronized
    fun start(requestedPort: Int): Status {
        if (!isAllowed()) return Status.STOPPED
        if (server != null) return status.value
        val started = try {
            tagThread()
            val socket = ServerSocket(requestedPort, RelayCore.MAX_CLIENTS, IPV4_LOOPBACK)
            boundPort = socket.localPort
            server = socket
            core = RelayCore(socket, logger, approvedSenders, tagThread, storesEphemeral, onAcceptFailure = ::stop)
            logger.i("Listening on ws://127.0.0.1:${socket.localPort}/")
            Status.RUNNING
        } catch (_: BindException) {
            logger.e("Port $requestedPort is already in use; local bunker connections stay off")
            Status.IN_USE
        } catch (e: Exception) {
            logger.e("Could not start on port $requestedPort", e)
            Status.FAILED
        }
        status.value = started
        return started
    }

    @Synchronized
    fun stop() {
        core?.shutdown()
        core = null
        server?.let { runCatching { it.close() } }
        server = null
        boundPort = 0
        status.value = Status.STOPPED
        logger.i("Stopped")
    }
}

private class RelayCore(
    serverSocket: ServerSocket,
    private val logger: LocalRelayServer.Logger,
    private val approvedSenderSource: () -> Set<String>,
    private val tagThread: () -> Unit,
    private val storesEphemeral: Boolean,
    private val onAcceptFailure: () -> Unit,
) {
    companion object {
        private val EPHEMERAL_KINDS = 20000..29999

        const val MAX_CLIENTS = 64
        const val MAX_SUBSCRIPTIONS_PER_CLIENT = 20

        private const val APPROVED_SENDER_REFRESH_MS = 30_000L

        private const val MAX_SEVEN_BIT_PAYLOAD_LENGTH = 125
        private const val SIXTEEN_BIT_PAYLOAD_LENGTH_FOLLOWS = 126
        private const val SIXTY_FOUR_BIT_PAYLOAD_LENGTH_FOLLOWS = 127
    }

    private val tag = LocalRelayServer.TAG
    private val connections = ConcurrentHashMap<Long, Connection>()
    private val connectionSeq = AtomicLong()
    private val store = LocalRelayEventStore()

    private val forwardedUnstoredEphemeralIds = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > LocalRelayWire.MAX_EVENTS
    }

    private val unapprovedEventSenderLimiter = SenderRateLimiter()

    private val perConnectionCommandLimiter = SenderRateLimiter(
        capacity = 60,
        windowSeconds = 60,
        aggregateCapacity = 240,
    )

    @Volatile
    private var approvedSenderCache: Set<String> = emptySet()
    private var approvedRefreshedAtMs = 0L

    private fun approvedSenders(): Set<String> {
        val now = System.currentTimeMillis()
        if (now - approvedRefreshedAtMs > APPROVED_SENDER_REFRESH_MS) {
            approvedRefreshedAtMs = now
            runCatching { approvedSenderSource() }
                .onSuccess { approvedSenderCache = it }
                .onFailure { entry -> logger.e("Could not refresh approved relay senders", entry) }
        }
        return approvedSenderCache
    }

    @Volatile
    private var shuttingDown = false

    init {
        Thread({
            tagThread()
            acceptLoop(serverSocket)
        }, "$tag-accept").apply { isDaemon = true }.start()
    }

    fun shutdown() {
        shuttingDown = true
        connections.values.forEach { it.close() }
        connections.clear()
        synchronized(store) { store.clear() }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (e: Exception) {
                if (!socket.isClosed) {
                    logger.e("Accept failed; shutting the local relay down", e)
                    onAcceptFailure()
                }
                return
            }
            if (connections.size >= MAX_CLIENTS) {
                logger.e("Too many clients; dropping a connection")
                runCatching { client.close() }
                continue
            }
            val id = connectionSeq.incrementAndGet()
            val connection = Connection(id, client)
            connections[id] = connection
            if (shuttingDown) {
                connection.close()
                connections.remove(id)
                return
            }
            Thread({
                try {
                    connection.serve()
                } finally {
                    connections.remove(id)
                }
            }, "$tag-client-$id").apply { isDaemon = true }.start()
        }
    }

    private fun Event.filterableTagValues(): Map<String, List<String>> = buildMap {
        for (tag in tags) {
            if (tag.size > 1 && tag[0].length == 1) {
                merge(tag[0].lowercase(), listOf(tag[1])) { old, extra -> old + extra }
            }
        }
    }

    private inner class Connection(
        val id: Long,
        private val socket: Socket,
    ) {
        private val subscriptions = ConcurrentHashMap<String, List<LocalRelayFilter>>()
        private val writeLock = Any()
        private var output: BufferedOutputStream? = null

        @Volatile
        private var closed = false

        fun serve() {
            try {
                runCatching { socket.tcpNoDelay = true }
                val input = socket.getInputStream().buffered()
                output = BufferedOutputStream(socket.getOutputStream(), 16 * 1024)
                if (!handshake(input)) return
                logger.d("Client #$id connected")
                while (true) {
                    val text = LocalRelayWire.nextTextMessageUntilClose(
                        input = input,
                        onPing = { payload -> sendFrame(LocalRelayWire.OP_PONG, payload) },
                        onClose = { code -> sendClose(code, "") },
                    ) ?: return
                    handleCommand(text)
                }
            } catch (e: LocalRelayProtocolError) {
                logger.d("Client #$id protocol error: ${e.message}")
                sendClose(e.closeCode, e.message ?: "protocol error")
            } catch (_: EOFException) {
            } catch (e: Exception) {
                if (!closed) logger.e("Client #$id failed", e)
            } finally {
                close()
            }
        }

        fun close() {
            if (closed) return
            closed = true
            synchronized(writeLock) {
                runCatching { output?.flush() }
                output = null
            }
            runCatching { socket.close() }
        }

        private fun maybeDeliver(event: LocalRelayStoredEvent) {
            for ((subId, filters) in subscriptions) {
                if (filters.any { it.matches(event) }) send(eventMessage(subId, event.raw))
            }
        }

        private fun handshake(input: InputStream): Boolean = when (val result = LocalRelayWire.processHandshake(input)) {
            is LocalRelayHandshakeResult.Accepted -> {
                sendRaw(result.response)
                true
            }

            is LocalRelayHandshakeResult.Rejected -> {
                sendRaw(result.response)
                false
            }

            LocalRelayHandshakeResult.Closed -> false
        }

        private fun answerMalformedOrDropWhenOverBudget(message: String) {
            if (perConnectionCommandLimiter.allow("bad|$id", System.currentTimeMillis())) {
                send(notice(message))
            } else {
                send(notice("rate limited"))
                close()
            }
        }

        private fun handleCommand(text: String) {
            val parsed = try {
                AmberJson.parse(text)
            } catch (_: Exception) {
                answerMalformedOrDropWhenOverBudget("invalid JSON")
                return
            }
            val node = parsed.asJsonArrayOrNull()
            if (node.isNullOrEmpty()) {
                answerMalformedOrDropWhenOverBudget("a command must be a non-empty array")
                return
            }
            when (node[0].textOf() ?: "") {
                "EVENT" -> handleEvent(node)
                "REQ" -> handleReq(node)
                "CLOSE" -> handleClose(node)
                else -> answerMalformedOrDropWhenOverBudget("unknown command")
            }
        }

        private fun handleEvent(command: JsonArray) {
            val eventNode = command.getOrNull(1).asJsonObjectOrNull()
            val eventId = eventNode?.get("id").stringValueOrNull() ?: ""
            if (eventNode == null) {
                send(ok(eventId, false, "invalid: event must be an object"))
                return
            }
            val raw = eventNode.toString()
            val event = Event.fromJsonOrNull(raw) ?: run {
                send(ok(eventId, false, "invalid: event could not be parsed"))
                return
            }
            if (event.pubKey !in approvedSenders() && !unapprovedEventSenderLimiter.allow(event.pubKey, System.currentTimeMillis())) {
                send(ok(event.id, false, "rate limited"))
                return
            }
            if (!event.verify()) {
                send(ok(event.id, false, "invalid: id or signature verification failed"))
                return
            }
            val stored = LocalRelayStoredEvent(
                id = event.id,
                raw = raw,
                createdAt = event.createdAt,
                kind = event.kind,
                pubKey = event.pubKey,
                filterableTags = event.filterableTagValues(),
            )
            val isNew = if (!storesEphemeral && event.kind in EPHEMERAL_KINDS) {
                synchronized(forwardedUnstoredEphemeralIds) { forwardedUnstoredEphemeralIds.put(event.id, Unit) == null }
            } else {
                synchronized(store) { store.addIfNew(stored) }
            }
            send(ok(event.id, true, ""))
            if (isNew) {
                connections.values.forEach { it.maybeDeliver(stored) }
            }
        }

        private fun handleReq(command: JsonArray) {
            if (!perConnectionCommandLimiter.allow("req|$id", System.currentTimeMillis())) {
                send(notice("rate limited"))
                return
            }
            val subId = command.getOrNull(1).stringValueOrNull()
            if (subId.isNullOrEmpty()) {
                send(notice("REQ needs a subscription id"))
                return
            }
            val filters = command.drop(2).mapNotNull { it.asJsonObjectOrNull()?.let(LocalRelayFilter::of) }
            if (filters.isEmpty()) {
                send(notice("REQ needs at least one filter"))
                return
            }
            if (!subscriptions.containsKey(subId) && subscriptions.size >= MAX_SUBSCRIPTIONS_PER_CLIENT) {
                send(notice("too many subscriptions"))
                return
            }
            subscriptions[subId] = filters
            val matches = synchronized(store) { store.query(filters) }
            matches.forEach { send(eventMessage(subId, it.raw)) }
            send(eose(subId))
        }

        private fun handleClose(command: JsonArray) {
            val subId = command.getOrNull(1).textOf() ?: return
            subscriptions.remove(subId)
        }

        private fun notice(message: String): String = JsonArray(listOf(JsonPrimitive("NOTICE"), JsonPrimitive(message))).toString()

        private fun ok(
            eventId: String,
            accepted: Boolean,
            message: String,
        ): String = JsonArray(listOf(JsonPrimitive("OK"), JsonPrimitive(eventId), JsonPrimitive(accepted), JsonPrimitive(message))).toString()

        private fun eose(subId: String): String = JsonArray(listOf(JsonPrimitive("EOSE"), JsonPrimitive(subId))).toString()

        private fun eventMessage(
            subId: String,
            rawEvent: String,
        ): String = "[\"EVENT\",${JsonPrimitive(subId)},$rawEvent]"

        private fun sendRaw(text: String) = synchronized(writeLock) {
            output?.write(text.toByteArray(Charsets.UTF_8))
            output?.flush()
        }

        fun send(message: String) {
            sendFrame(LocalRelayWire.OP_TEXT, message.toByteArray(Charsets.UTF_8))
        }

        private fun sendFrame(
            opcode: Int,
            payload: ByteArray,
        ) {
            synchronized(writeLock) {
                val out = output ?: return
                out.write(0x80 or opcode)
                when {
                    payload.size <= MAX_SEVEN_BIT_PAYLOAD_LENGTH -> out.write(payload.size)
                    payload.size <= 0xFFFF -> {
                        out.write(SIXTEEN_BIT_PAYLOAD_LENGTH_FOLLOWS)
                        out.write((payload.size shr 8) and 0xFF)
                        out.write(payload.size and 0xFF)
                    }

                    else -> {
                        out.write(SIXTY_FOUR_BIT_PAYLOAD_LENGTH_FOLLOWS)
                        for (shift in 56 downTo 8 step 8) out.write(((payload.size.toLong() shr shift) and 0xFF).toInt())
                        out.write(payload.size and 0xFF)
                    }
                }
                out.write(payload)
                out.flush()
            }
        }

        private fun sendClose(
            code: Int,
            reason: String,
        ) {
            val bytes = reason.toByteArray(Charsets.UTF_8)
            val body = bytes.copyOfRange(0, minOf(123, bytes.size))
            val payload = ByteArray(2 + body.size)
            payload[0] = ((code shr 8) and 0xFF).toByte()
            payload[1] = (code and 0xFF).toByte()
            body.copyInto(payload, 2)
            sendFrame(LocalRelayWire.OP_CLOSE, payload)
        }
    }
}
