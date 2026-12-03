package com.greenart7c3.nostrsigner.common.relays

import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class LocalRelayProtocolError(
    message: String,
    val closeCode: Int = 1002,
) : Exception(message)

class LocalRelayFrame(
    val opcode: Int,
    val fin: Boolean,
    val payload: ByteArray,
)

sealed interface LocalRelayHandshakeResult {
    data class Accepted(val response: String) : LocalRelayHandshakeResult

    data class RespondAndClose(val response: String) : LocalRelayHandshakeResult

    data object Closed : LocalRelayHandshakeResult
}

object LocalRelayWire {
    const val MAX_MESSAGE_BYTES = LocalRelayServer.LOCAL_CLIENT_MAX_MESSAGE_BYTES
    const val MAX_HANDSHAKE_BYTES = 8 * 1024

    const val OP_CONTINUATION = 0x0
    const val OP_TEXT = 0x1
    const val OP_BINARY = 0x2
    const val OP_CLOSE = 0x8
    const val OP_PING = 0x9
    const val OP_PONG = 0xA

    private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    private const val BAD_REQUEST = "HTTP/1.1 400 Bad Request"
    private const val MAX_SEVEN_BIT_PAYLOAD_LENGTH = 125
    private const val SIXTEEN_BIT_PAYLOAD_LENGTH_FOLLOWS = 126
    private const val SIXTY_FOUR_BIT_PAYLOAD_LENGTH_FOLLOWS = 127
    private val VALID_OPCODES = setOf(OP_CONTINUATION, OP_TEXT, OP_BINARY, OP_CLOSE, OP_PING, OP_PONG)

    @Suppress("NoComments")
    fun processHandshake(input: InputStream): LocalRelayHandshakeResult {
        val head = readHandshakeHead(input) ?: return LocalRelayHandshakeResult.Closed
        val lines = head.split("\r\n")
        val request = lines.firstOrNull()?.split(" ") ?: return LocalRelayHandshakeResult.Closed
        if (request.size < 3) return reject(BAD_REQUEST)
        val headers = parseHeaders(lines.drop(1))
        // Chrome sends a CORS/PNA preflight (OPTIONS) before a WebSocket to
        // a private address from a public page (coracle.social -> ws://127.0.0.1).
        // Answer it and close; the real handshake arrives on a new connection.
        if (request[0].equals("OPTIONS", true)) {
            val origin = headers["origin"]?.takeIf { '\r' !in it && '\n' !in it } ?: "*"
            return LocalRelayHandshakeResult.RespondAndClose(
                "HTTP/1.1 204 No Content\r\n" +
                    "Access-Control-Allow-Origin: $origin\r\n" +
                    "Access-Control-Allow-Methods: GET, OPTIONS\r\n" +
                    "Access-Control-Allow-Headers: *\r\n" +
                    "Access-Control-Allow-Private-Network: true\r\n" +
                    "Access-Control-Max-Age: 86400\r\n" +
                    "\r\n",
            )
        }
        upgradeRejection(request[0], headers)?.let { return reject(it) }
        val key = headers.getValue("sec-websocket-key")
        val digest = MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).toByteArray(Charsets.UTF_8))
        val accept = Base64.getEncoder().encodeToString(digest)
        // Access-Control-Allow-* lets pages on public origins (coracle.social,
        // …) pass Chrome's Private Network Access check for ws://127.0.0.1.
        return LocalRelayHandshakeResult.Accepted(
            "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Access-Control-Allow-Private-Network: true\r\n" +
                "\r\n",
        )
    }

    fun nextTextMessageUntilClose(
        input: InputStream,
        onPing: (ByteArray) -> Unit,
        onClose: (Int) -> Unit,
    ): String? {
        val fragments = ByteArrayOutputStream()
        var dataOpcode = -1
        while (true) {
            val frame = readFrame(input)
            when (frame.opcode) {
                OP_CLOSE -> {
                    onClose(closeCodeOf(frame.payload))
                    return null
                }

                OP_PING -> onPing(frame.payload)
                OP_PONG -> {}
                else -> {
                    dataFrameError(frame, inMessage = dataOpcode != -1, bufferedBytes = fragments.size())?.let { throw it }
                    fragments.write(frame.payload)
                    if (frame.opcode != OP_CONTINUATION) dataOpcode = frame.opcode
                    if (frame.fin) {
                        val message = fragments.toString(Charsets.UTF_8)
                        fragments.reset()
                        dataOpcode = -1
                        return message
                    }
                }
            }
        }
    }

    fun readFrame(input: InputStream): LocalRelayFrame {
        val first = input.readU8()
        if (first and 0x70 != 0) throw LocalRelayProtocolError("reserved frame bits set")
        val fin = first and 0x80 != 0
        val opcode = first and 0x0F
        if (opcode !in VALID_OPCODES) throw LocalRelayProtocolError("unsupported frame opcode")
        val second = input.readU8()
        if (second and 0x80 == 0) throw LocalRelayProtocolError("client frames must be masked")
        val length = readPayloadLength(input, second and 0x7F)
        if (length < 0) throw LocalRelayProtocolError("invalid frame payload length")
        if (length > MAX_MESSAGE_BYTES) throw LocalRelayProtocolError("frame exceeds the ${MAX_MESSAGE_BYTES / 1024} KiB limit", 1009)
        val mask = ByteArray(4)
        input.readFully(mask)
        val payload = ByteArray(length.toInt())
        input.readFully(payload)
        for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        if (opcode >= OP_CLOSE) checkControlFrame(fin, payload.size)
        return LocalRelayFrame(opcode, fin, payload)
    }

    fun writeFrame(
        out: OutputStream,
        opcode: Int,
        payload: ByteArray,
    ) {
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

    private fun parseHeaders(lines: List<String>): Map<String, String> = buildMap {
        for (line in lines) {
            val separator = line.indexOf(':')
            if (separator > 0) put(line.substring(0, separator).trim().lowercase(), line.substring(separator + 1).trim())
        }
    }

    private fun upgradeRejection(
        method: String,
        headers: Map<String, String>,
    ): String? = when {
        !method.equals("GET", true) -> BAD_REQUEST
        headers["upgrade"]?.equals("websocket", true) != true -> BAD_REQUEST
        headers["connection"]?.contains("upgrade", true) != true -> BAD_REQUEST
        headers["sec-websocket-key"] == null -> BAD_REQUEST
        headers["sec-websocket-version"] != "13" -> "HTTP/1.1 426 Upgrade Required\r\nSec-WebSocket-Version: 13"
        else -> null
    }

    private fun reject(statusLineAndHeaders: String): LocalRelayHandshakeResult.RespondAndClose = LocalRelayHandshakeResult.RespondAndClose("$statusLineAndHeaders\r\nConnection: close\r\n\r\n")

    private fun readHandshakeHead(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return null
            bytes.write(buffer, 0, read)
            if (bytes.size() > MAX_HANDSHAKE_BYTES) return null
            val soFar = bytes.toString(Charsets.UTF_8)
            val end = soFar.indexOf("\r\n\r\n")
            if (end >= 0) return soFar.substring(0, end)
        }
    }

    private fun dataFrameError(
        frame: LocalRelayFrame,
        inMessage: Boolean,
        bufferedBytes: Int,
    ): LocalRelayProtocolError? = when {
        frame.opcode == OP_CONTINUATION && !inMessage -> LocalRelayProtocolError("continuation frame outside a message")
        frame.opcode != OP_CONTINUATION && inMessage -> LocalRelayProtocolError("new data frame inside a fragmented message")
        frame.opcode == OP_BINARY -> LocalRelayProtocolError("binary messages are not supported")
        bufferedBytes + frame.payload.size > MAX_MESSAGE_BYTES -> LocalRelayProtocolError("message exceeds the ${MAX_MESSAGE_BYTES / 1024} KiB limit", 1009)
        else -> null
    }

    private fun readPayloadLength(
        input: InputStream,
        sevenBitLength: Int,
    ): Long {
        val extendedLengthBytes = when (sevenBitLength) {
            SIXTEEN_BIT_PAYLOAD_LENGTH_FOLLOWS -> 2
            SIXTY_FOUR_BIT_PAYLOAD_LENGTH_FOLLOWS -> 8
            else -> return sevenBitLength.toLong()
        }
        var length = 0L
        repeat(extendedLengthBytes) { length = (length shl 8) or input.readU8().toLong() }
        return length
    }

    private fun checkControlFrame(
        fin: Boolean,
        size: Int,
    ) {
        if (!fin) throw LocalRelayProtocolError("control frames must not be fragmented")
        if (size > 125) throw LocalRelayProtocolError("control frame payload too large")
    }

    private fun closeCodeOf(payload: ByteArray): Int = if (payload.size >= 2) ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF) else 1000

    private fun InputStream.readU8(): Int = read().also { if (it < 0) throw EOFException("closed") }

    private fun InputStream.readFully(buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = read(buffer, offset, buffer.size - offset)
            if (read < 0) throw EOFException("closed")
            offset += read
        }
    }
}

class LocalRelayStoredEvent(
    val id: String,
    val raw: String,
    val createdAt: Long,
    val kind: Int,
    val pubKey: String,
    val filterableTags: Map<String, List<String>>,
)

// https://github.com/nostr-protocol/nips/blob/master/01.md#from-client-to-relay-sending-events-and-creating-subscriptions
class LocalRelayFilter(
    val ids: List<String>? = null,
    val authors: List<String>? = null,
    val kinds: Set<Int>? = null,
    val since: Long? = null,
    val until: Long? = null,
    val limit: Int? = null,
    val tagValues: Map<String, Set<String>> = emptyMap(),
) {
    fun matches(event: LocalRelayStoredEvent): Boolean {
        if (ids?.none(event.id::startsWith) == true) return false
        if (authors?.none(event.pubKey::startsWith) == true) return false
        if (kinds != null && event.kind !in kinds) return false
        if (since != null && event.createdAt < since) return false
        if (until != null && event.createdAt > until) return false
        for ((name, values) in tagValues) {
            val present = event.filterableTags[name] ?: return false
            if (values.none(present::contains)) return false
        }
        return true
    }

    companion object {
        fun of(node: JsonObject): LocalRelayFilter = LocalRelayFilter(
            ids = node.stringList("ids"),
            authors = node.stringList("authors"),
            kinds = node.intSet("kinds"),
            since = node.longField("since"),
            until = node.longField("until"),
            limit = node.longField("limit")?.takeIf { it >= 0 }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt(),
            tagValues = buildMap {
                node.forEach { (key, value) ->
                    if (key.length > 1 && key.startsWith("#")) {
                        val values = value.stringSet()
                        if (values.isNotEmpty()) put(key.substring(1).lowercase(), values)
                    }
                }
            },
        )

        private fun JsonObject.stringList(name: String): List<String>? = get(name).stringSet().toList().takeIf { it.isNotEmpty() }

        private fun JsonElement?.stringSet(): Set<String> = asJsonArrayOrNull()?.mapNotNullTo(LinkedHashSet()) { it.stringValueOrNull() } ?: emptySet()

        private fun JsonObject.intSet(name: String): Set<Int>? = get(name).asJsonArrayOrNull()?.mapNotNullTo(LinkedHashSet()) { it.numberOrNull()?.toIntOrNull() }?.takeIf { it.isNotEmpty() }

        private fun JsonObject.longField(name: String): Long? = get(name).numberOrNull()?.toLongOrNull()

        private fun JsonElement?.numberOrNull(): String? = (this as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }?.content
    }
}

class LocalRelayEventStore {
    private val events = ArrayDeque<LocalRelayStoredEvent>(MAX_EVENTS)
    private val ids = HashSet<String>()

    fun addIfNew(event: LocalRelayStoredEvent): Boolean {
        if (!ids.add(event.id)) return false
        events.addLast(event)
        while (events.size > MAX_EVENTS) {
            ids.remove(events.removeFirst().id)
        }
        return true
    }

    // https://github.com/nostr-protocol/nips/blob/master/01.md#from-client-to-relay-sending-events-and-creating-subscriptions
    fun query(filters: List<LocalRelayFilter>): List<LocalRelayStoredEvent> {
        val matches = events.filter { event -> filters.any { it.matches(event) } }.sortedBy { it.createdAt }
        val limit = filters.mapNotNull { it.limit }.maxOrNull()
        return if (limit != null && matches.size > limit) matches.takeLast(limit) else matches
    }

    fun clear() {
        events.clear()
        ids.clear()
    }

    companion object {
        const val MAX_EVENTS = 512
    }
}
