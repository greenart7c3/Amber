package com.greenart7c3.nostrsigner.desktop

import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocket
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocketListener
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebsocketBuilder
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class FakeRelaySocket(
    val url: NormalizedRelayUrl,
    private val out: WebSocketListener,
    private val scope: CoroutineScope,
    private val failConnect: Boolean,
    private val onSend: suspend (FakeRelaySocket, String) -> Unit,
) : WebSocket {
    @Volatile
    private var open = false

    @Volatile
    private var closed = false

    val sentMessages = CopyOnWriteArrayList<String>()

    override fun needsReconnect(): Boolean = !open || closed

    override fun connect() {
        if (open || closed) return
        scope.launch {
            if (failConnect) {
                closed = true
                out.onFailure(IllegalStateException("connect failed"), null, "connect failed")
            } else {
                open = true
                out.onOpen(5, false)
            }
        }
    }

    override fun disconnect() {
        if (closed) return
        closed = true
        open = false
        out.onClosed(1000, "closed")
    }

    override fun send(msg: String): Boolean {
        if (!open || closed) return false
        sentMessages += msg
        scope.launch { onSend(this@FakeRelaySocket, msg) }
        return true
    }

    suspend fun emitMessage(raw: String) {
        if (open && !closed) out.onMessage(raw)
    }
}

internal fun fakeNostrClient(
    scope: CoroutineScope,
    failConnect: Boolean = false,
    onSend: suspend (FakeRelaySocket, String) -> Unit = { _, _ -> },
): NostrClient {
    val builder = object : WebsocketBuilder {
        override fun build(url: NormalizedRelayUrl, out: WebSocketListener): WebSocket = FakeRelaySocket(url, out, scope, failConnect, onSend)

        override fun canConnect(url: NormalizedRelayUrl): Boolean = true
    }
    return NostrClient(builder, scope)
}
