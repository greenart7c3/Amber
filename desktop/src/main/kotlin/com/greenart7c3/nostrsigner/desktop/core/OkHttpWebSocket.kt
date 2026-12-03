/*
 * Copyright (c) 2025 Vitor Pamplona
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of
 * this software and associated documentation files (the "Software"), to deal in
 * the Software without restriction, including without limitation the rights to use,
 * copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the
 * Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS
 * FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
 * COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN
 * AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION
 * WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package com.greenart7c3.nostrsigner.desktop.core

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocket
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocketListener
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket as OkHttpWebSocket
import okhttp3.WebSocketListener as OkHttpWebSocketListener

class OkHttpWebSocket(
    val url: NormalizedRelayUrl,
    val httpClient: (NormalizedRelayUrl) -> OkHttpClient,
    val out: WebSocketListener,
) : WebSocket {
    companion object {
        private const val MESSAGE_BUFFER_CAPACITY = 1024

        val exceptionHandler =
            CoroutineExceptionHandler { _, throwable ->
                AmberLogger.e("OkHttpWebSocket", "WebsocketListener Caught exception: ${throwable.message}", throwable)
            }
    }

    @Volatile private var socket: OkHttpWebSocket? = null

    private val ended = AtomicBoolean(false)

    @Volatile
    private var dialing = false

    @Volatile
    private var closeActiveListener: (() -> Unit)? = null

    @Volatile
    internal var activeListenerScope: CoroutineScope? = null

    @Volatile
    internal var activeMessageBuffer: RelayMessageBuffer? = null

    override fun needsReconnect() = ended.get() || (socket == null && !dialing)

    @Suppress("NoComments")
    override fun connect() {
        if (socket != null || dialing || ended.get()) return
        dialing = true

        val request = Request.Builder().url(url.url).build()

        val listener =
            object : OkHttpWebSocketListener() {
                val scope = CoroutineScope(Dispatchers.IO + exceptionHandler)

                val incomingMessages = RelayMessageBuffer(MESSAGE_BUFFER_CAPACITY)
                val job =
                    scope.launch {
                        while (true) {
                            val message = incomingMessages.receive() ?: break
                            out.onMessage(message)
                        }
                    }

                fun closeResources() {
                    job.cancel()
                    scope.cancel()
                    incomingMessages.close()
                }

                private fun claimSessionEnd(): Boolean {
                    if (!ended.compareAndSet(false, true)) return false
                    socket = null
                    closeActiveListener = null
                    activeListenerScope = null
                    activeMessageBuffer = null
                    closeResources()
                    return true
                }

                override fun onOpen(
                    webSocket: OkHttpWebSocket,
                    response: Response,
                ) {
                    if (ended.get()) return
                    // OkHttp invokes onOpen before newWebSocket() returns; store socket here so onOpen's REQs don't drop.
                    socket = webSocket
                    out.onOpen(
                        (response.receivedResponseAtMillis - response.sentRequestAtMillis).toInt(),
                        response.headers["Sec-WebSocket-Extensions"]?.contains("permessage-deflate") ?: false,
                    )
                }

                override fun onMessage(
                    webSocket: OkHttpWebSocket,
                    text: String,
                ) {
                    if (ended.get()) return
                    incomingMessages.offer(text)
                }

                override fun onClosing(
                    webSocket: OkHttpWebSocket,
                    code: Int,
                    reason: String,
                ) {
                    // OkHttp fires onClosed only after both peers close; send 1000 since close() throws on reserved codes (1005/1006/1015).
                    webSocket.close(1000, null)
                }

                override fun onClosed(
                    webSocket: OkHttpWebSocket,
                    code: Int,
                    reason: String,
                ) {
                    if (!claimSessionEnd()) return
                    out.onClosed(code, reason)
                }

                override fun onFailure(
                    webSocket: OkHttpWebSocket,
                    t: Throwable,
                    response: Response?,
                ) {
                    if (!claimSessionEnd()) return
                    out.onFailure(t, response?.code, response?.message)
                }
            }

        closeActiveListener = { listener.closeResources() }
        activeListenerScope = listener.scope
        activeMessageBuffer = listener.incomingMessages
        try {
            val dialed = httpClient(url).newWebSocket(request, listener)
            socket = dialed
            if (ended.get()) {
                socket = null
                closeActiveListener = null
                activeListenerScope = null
                activeMessageBuffer = null
                listener.closeResources()
                dialed.cancel()
            }
        } catch (t: Throwable) {
            closeActiveListener = null
            activeListenerScope = null
            activeMessageBuffer = null
            listener.closeResources()
            throw t
        } finally {
            dialing = false
        }
    }

    @Suppress("NoComments")
    override fun disconnect() {
        // OkHttp's cancel() emits no callback when no reader remains after a relay close, so notify out.onClosed here.
        if (!ended.compareAndSet(false, true)) return
        val closeListener = closeActiveListener
        closeActiveListener = null
        activeListenerScope = null
        activeMessageBuffer = null
        closeListener?.invoke()
        val closing = socket ?: return
        socket = null
        closing.cancel()
        out.onClosed(1000, "client disconnect")
    }

    override fun send(msg: String): Boolean = socket?.send(msg) ?: false
}

internal class RelayMessageBuffer(capacity: Int) {
    private val channel = Channel<String>(capacity)
    private val droppedCount = AtomicLong()

    fun offer(message: String) {
        while (true) {
            val result = channel.trySend(message)
            if (result.isSuccess || result.isClosed) return
            if (channel.tryReceive().isClosed) return
            val dropped = droppedCount.incrementAndGet()
            if (dropped == 1L || dropped % DROP_LOG_EVERY == 0L) {
                AmberLogger.e("OkHttpWebSocket", "Slow relay consumer: $dropped buffered messages dropped so far")
            }
        }
    }

    suspend fun receive(): String? = channel.receiveCatching().getOrNull()

    fun close() {
        channel.close()
    }

    @OptIn(DelicateCoroutinesApi::class)
    internal fun isClosed(): Boolean = channel.isClosedForSend

    val dropped: Long get() = droppedCount.get()

    companion object {
        private const val DROP_LOG_EVERY = 1000L
    }
}
