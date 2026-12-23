package com.greenart7c3.nostrsigner.common.relays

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

open class LocalRelayServer(
    private val logger: Logger,
    private val approvedSenders: () -> Set<String>,
    private val tagThread: () -> Unit = {},
    private val isAllowed: () -> Boolean = { true },
    private val storesEphemeral: Boolean = true,
    private val eventRejectionReason: () -> String? = { null },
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

    @Volatile
    private var core: RelayCore? = null

    fun relayUrl(): NormalizedRelayUrl? = if (status.value == Status.RUNNING) RelayUrlNormalizer.normalizeOrNull("ws://127.0.0.1:$boundPort/") else null

    fun invalidateApprovedSenders() {
        core?.invalidateApprovedSenders()
    }

    @Synchronized
    fun start(requestedPort: Int): Status {
        if (!isAllowed()) return Status.STOPPED
        if (server != null) return status.value
        val started = try {
            tagThread()
            val socket = ServerSocket(requestedPort, RelayCore.MAX_CLIENTS, IPV4_LOOPBACK)
            boundPort = socket.localPort
            server = socket
            core = RelayCore(socket, logger, approvedSenders, tagThread, storesEphemeral, eventRejectionReason, onAcceptFailure = ::stop)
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
    private val eventRejectionReason: () -> String?,
    private val onAcceptFailure: () -> Unit,
) {
    companion object {
        const val MAX_CLIENTS = 64

        private const val APPROVED_SENDER_REFRESH_MS = 30_000L
    }

    private val tag = LocalRelayServer.TAG
    private val connections = ConcurrentHashMap<Long, Connection>()
    private val connectionSeq = AtomicLong()
    private val store = LocalRelayEventStore()
    private val limiters = LocalRelayLimiters()

    private val forwardedUnstoredEphemeralIds = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > LocalRelayEventStore.MAX_EVENTS
    }

    @Volatile
    private var approvedSenderCache: Set<String> = emptySet()

    @Volatile
    private var approvedRefreshedAtMs = 0L

    fun invalidateApprovedSenders() {
        approvedSenderCache = emptySet()
        approvedRefreshedAtMs = 0L
    }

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

    private fun recordUnstoredEphemeral(eventId: String): Boolean = synchronized(forwardedUnstoredEphemeralIds) {
        forwardedUnstoredEphemeralIds.put(eventId, Unit) == null
    }

    private inner class Connection(
        val id: Long,
        private val socket: Socket,
    ) {
        private val writeLock = Any()
        private var output: BufferedOutputStream? = null

        @Volatile
        private var closed = false

        private val commands = LocalRelayCommandHandler(
            connectionId = id,
            store = store,
            limiters = limiters,
            approvedSenders = ::approvedSenders,
            send = ::send,
            close = ::close,
            onNewEvent = { stored -> connections.values.forEach { it.maybeDeliver(stored) } },
            recordUnstoredEphemeral = if (storesEphemeral) null else ::recordUnstoredEphemeral,
            eventRejectionReason = eventRejectionReason,
        )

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
                    commands.handleCommand(text)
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
            commands.maybeDeliver(event)
        }

        private fun handshake(input: InputStream): Boolean = when (val result = LocalRelayWire.processHandshake(input)) {
            is LocalRelayHandshakeResult.Accepted -> {
                sendRaw(result.response)
                true
            }

            is LocalRelayHandshakeResult.RespondAndClose -> {
                sendRaw(result.response)
                false
            }

            LocalRelayHandshakeResult.Closed -> false
        }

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
                LocalRelayWire.writeFrame(out, opcode, payload)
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
