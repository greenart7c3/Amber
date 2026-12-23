package com.greenart7c3.nostrsigner.cli

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.greenart7c3.nostrsigner.common.textOf
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

class FakeSigner(
    relayUrl: String,
    val connectionKey: KeyPair = KeyPair(),
    val accountKey: KeyPair = KeyPair(),
    private val secret: String = "",
) {
    enum class Mode {
        ANSWER,
        SILENT,
        REFUSE,
    }

    private val signer = NostrSignerInternal(connectionKey)
    val connectionPubKey: String = connectionKey.pubKey.toHexKey()
    val accountPubKey: String = accountKey.pubKey.toHexKey()

    @Volatile
    var mode: Mode = Mode.ANSWER

    @Volatile
    var switchRelaysTo: List<String>? = null

    @Volatile
    var tamperSignature: Boolean = false

    @Volatile
    var overrideAccountKey: KeyPair? = null

    @Volatile
    var sendAuthUrl: String? = null

    @Volatile
    var authUrlReleaseGate: CountDownLatch? = null

    val received = java.util.Collections.synchronizedList(mutableListOf<String>())

    private val ownSubscriptionEose = CountDownLatch(1)

    private val http = OkHttpClient.Builder().pingInterval(30, TimeUnit.SECONDS).build()
    private val socket: WebSocket = http.newWebSocket(
        Request.Builder().url(relayUrl).build(),
        object : WebSocketListener() {
            override fun onOpen(
                webSocket: WebSocket,
                response: Response,
            ) {
                val filter = JsonObject(
                    linkedMapOf(
                        "kinds" to JsonArray(listOf(JsonPrimitive(NostrConnectEvent.KIND))),
                        "#p" to JsonArray(listOf(JsonPrimitive(connectionPubKey))),
                    ),
                )
                webSocket.send("[\"REQ\",\"fake-signer\",$filter]")
            }

            override fun onMessage(
                webSocket: WebSocket,
                text: String,
            ) {
                receive(text)
            }
        },
    )

    init {
        check(ownSubscriptionEose.await(20, TimeUnit.SECONDS)) {
            "the fake signer could not subscribe to $relayUrl, and the test relay drops requests sent before the subscription"
        }
    }

    fun approve(uri: String) {
        val clientPubKey = uri.substringAfter("nostrconnect://").substringBefore('?')
        val uriSecret = Regex("[?&]secret=([^&]+)").find(uri)?.groupValues?.get(1)
            ?.let { URLDecoder.decode(it, "utf-8") }
            ?: error("the pairing URI has no secret: $uri")
        publish(clientPubKey, UUID.randomUUID().toString(), uriSecret, null)
    }

    fun close() {
        runCatching { socket.close(1000, null) }
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    private fun receive(text: String) {
        val command = runCatching { AmberJson.parse(text) }.getOrNull() as? JsonArray ?: return
        when (command.getOrNull(0).stringValueOrNull()) {
            "EOSE" -> ownSubscriptionEose.countDown()
            "EVENT" -> validRequestToThisSigner(command)?.let { (event, request) -> handle(event, request) }
        }
    }

    private fun validRequestToThisSigner(command: JsonArray): Pair<Event, JsonObject>? {
        val event = command.getOrNull(2)?.toString()?.let { Event.fromJsonOrNull(it) } ?: return null
        if (event.kind != NostrConnectEvent.KIND || !event.verify() || !event.notifies(connectionPubKey)) return null
        val request = runCatching {
            AmberJson.parse(signer.signerSync.nip44Decrypt(event.content, event.pubKey)) as? JsonObject
        }.getOrNull() ?: return null
        return event to request
    }

    private fun handle(
        event: Event,
        request: JsonObject,
    ) {
        val id = request["id"].textOf().orEmpty()
        val method = request["method"].textOf().orEmpty()
        received += method
        if (mode == Mode.SILENT) return
        if (mode == Mode.REFUSE) {
            publish(event.pubKey, id, "", "user rejected")
            return
        }
        val params = (request["params"] as? JsonArray)?.map { it.textOf().orEmpty() }.orEmpty()
        handleMethod(event.pubKey, id, method, params)
    }

    private fun handleMethod(
        clientPubKey: String,
        id: String,
        method: String,
        params: List<String>,
    ) {
        fun param(index: Int) = params.getOrElse(index) { "" }
        sendAuthUrl?.let { url ->
            sendAuthUrl = null
            val gate = authUrlReleaseGate
            authUrlReleaseGate = null
            publish(clientPubKey, id, "auth_url", url)
            gate?.await(5, TimeUnit.SECONDS)
        }
        val activeAccountKey = overrideAccountKey ?: accountKey
        val activeAccountPubKey = activeAccountKey.pubKey.toHexKey()
        when (method) {
            "connect" -> handleConnect(clientPubKey, id, params)
            "get_public_key" -> publish(clientPubKey, id, activeAccountPubKey, null)
            "ping" -> publish(clientPubKey, id, "pong", null)
            "switch_relays" -> publish(clientPubKey, id, encodedSwitchRelays(), null)
            "logout" -> publish(clientPubKey, id, "ack", null)
            "sign_event" -> publish(clientPubKey, id, signWithAccountKey(param(0), activeAccountKey), null)
            "nip44_encrypt" -> publish(clientPubKey, id, NostrSignerInternal(activeAccountKey).signerSync.nip44Encrypt(param(1), param(0)), null)
            "nip44_decrypt" -> publish(clientPubKey, id, NostrSignerInternal(activeAccountKey).signerSync.nip44Decrypt(param(1), param(0)), null)
            "nip04_encrypt" -> publish(clientPubKey, id, NostrSignerInternal(activeAccountKey).signerSync.nip04Encrypt(param(1), param(0)), null)
            "nip04_decrypt" -> publish(clientPubKey, id, NostrSignerInternal(activeAccountKey).signerSync.nip04Decrypt(param(1), param(0)), null)
            else -> publish(clientPubKey, id, "", "Unrecognized method: $method")
        }
    }

    private fun handleConnect(
        clientPubKey: String,
        id: String,
        params: List<String>,
    ) {
        if (params.getOrNull(1) == secret) {
            publish(clientPubKey, id, "ack", null)
        } else {
            publish(clientPubKey, id, "", "wrong secret")
        }
    }

    private fun encodedSwitchRelays(): String? = switchRelaysTo?.joinToString(",", "[", "]") { "\"$it\"" }

    private fun signWithAccountKey(templateJson: String, signingKey: KeyPair): String {
        val template = EventTemplate.fromJson(templateJson)
        val signed = NostrSignerInternal(signingKey).signerSync.sign<Event>(template)
        val finalEvent = if (tamperSignature) {
            Event(signed.id, signed.pubKey, signed.createdAt, signed.kind, signed.tags, signed.content, "0".repeat(128))
        } else {
            signed
        }
        return finalEvent.toJson()
    }

    private fun publish(
        clientPubKey: String,
        id: String,
        result: String?,
        error: String?,
    ) {
        val response = JsonObject(
            linkedMapOf(
                "id" to JsonPrimitive(id),
                "result" to (result?.let(::JsonPrimitive) ?: JsonNull),
                "error" to (error?.let(::JsonPrimitive) ?: JsonNull),
            ),
        )
        val encrypted = signer.signerSync.nip44Encrypt(response.toString(), clientPubKey)
        val event = signer.signerSync.sign<Event>(
            TimeUtils.now(),
            NostrConnectEvent.KIND,
            arrayOf(arrayOf("p", clientPubKey)),
            encrypted,
        )
        socket.send("[\"EVENT\",${event.toJson()}]")
    }
}
