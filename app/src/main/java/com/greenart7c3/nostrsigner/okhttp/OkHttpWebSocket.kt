/**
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
package com.greenart7c3.nostrsigner.okhttp

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocket
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocketListener
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebsocketBuilder
import com.vitorpamplona.quartz.nip01Core.relay.sockets.okhttp.BasicOkHttpWebSocket.Companion.exceptionHandler
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class OkHttpWebSocket(
    val url: NormalizedRelayUrl,
    val httpClient: (url: NormalizedRelayUrl) -> OkHttpClient,
    val out: WebSocketListener,
) : WebSocket {
    @Volatile private var usingOkHttp: OkHttpClient? = null

    @Volatile private var socket: okhttp3.WebSocket? = null

    private val ended = AtomicBoolean(false)

    @Volatile
    private var dialing = false

    @Volatile
    private var activeListener: OkHttpWebsocketListener? = null

    fun buildRequest() = Request.Builder().url(url.url).build()

    override fun needsReconnect(): Boolean {
        if (ended.get()) return true
        if (socket == null) return !dialing
        val myUsingOkHttp = usingOkHttp ?: return true

        val currentOkHttp = httpClient(url)

        val usingProxy = myUsingOkHttp.proxy
        val currentProxy = currentOkHttp.proxy

        if (usingProxy != null && currentProxy != null && usingProxy != currentProxy) return true
        if (usingProxy == null && currentProxy != null) return true
        if (usingProxy != null && currentProxy == null) return true

        if (currentOkHttp.readTimeoutMillis != myUsingOkHttp.readTimeoutMillis) return true
        if (currentOkHttp.writeTimeoutMillis != myUsingOkHttp.writeTimeoutMillis) return true
        if (currentOkHttp.connectTimeoutMillis != myUsingOkHttp.connectTimeoutMillis) return true
        if (currentOkHttp.callTimeoutMillis != myUsingOkHttp.callTimeoutMillis) return true

        return false
    }

    override fun connect() {
        if (socket != null || dialing || ended.get()) return
        dialing = true

        try {
            val client = httpClient(url)
            usingOkHttp = client
            val listener = OkHttpWebsocketListener(out)
            activeListener = listener
            val dialed = client.newWebSocket(buildRequest(), listener)
            socket = dialed
            if (ended.get()) {
                socket = null
                activeListener = null
                listener.closeResources()
                dialed.cancel()
            }
        } finally {
            dialing = false
        }
    }

    inner class OkHttpWebsocketListener(
        val out: WebSocketListener,
    ) : okhttp3.WebSocketListener() {
        val scope = CoroutineScope(Dispatchers.IO + exceptionHandler)

        val incomingMessages: Channel<String> = Channel(INCOMING_MESSAGE_BUFFER_CAPACITY)
        val job =
            scope.launch {
                for (message in incomingMessages) {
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
            activeListener = null
            closeResources()
            return true
        }

        override fun onOpen(
            webSocket: okhttp3.WebSocket,
            response: Response,
        ) {
            if (ended.get()) return
            socket = webSocket
            out.onOpen(
                (response.receivedResponseAtMillis - response.sentRequestAtMillis).toInt(),
                response.headers["Sec-WebSocket-Extensions"]?.contains("permessage-deflate") ?: false,
            )
        }

        override fun onMessage(
            webSocket: okhttp3.WebSocket,
            text: String,
        ) {
            if (ended.get()) return
            incomingMessages.trySendBlocking(text)
        }

        @Suppress("NoComments")
        override fun onClosing(
            webSocket: okhttp3.WebSocket,
            code: Int,
            reason: String,
        ) {
            // OkHttp requires answering a peer CLOSE frame (use 1000, not reserved 1005/1006/1015)
            // so onClosed fires instead of leaving the socket half-closed.
            webSocket.close(1000, null)
        }

        override fun onClosed(
            webSocket: okhttp3.WebSocket,
            code: Int,
            reason: String,
        ) {
            if (!claimSessionEnd()) return
            out.onClosed(code, reason)
        }

        override fun onFailure(
            webSocket: okhttp3.WebSocket,
            t: Throwable,
            response: Response?,
        ) {
            if (!claimSessionEnd()) return
            out.onFailure(t, response?.code, response?.message)
        }
    }

    class Builder(
        val httpClient: (NormalizedRelayUrl) -> OkHttpClient,
        val canConnectRelay: (NormalizedRelayUrl) -> Boolean = { true },
        val isProxied: (NormalizedRelayUrl) -> Boolean = { false },
    ) : WebsocketBuilder {
        override fun build(
            url: NormalizedRelayUrl,
            out: WebSocketListener,
        ) = OkHttpWebSocket(url, httpClient, out)

        override fun canConnect(url: NormalizedRelayUrl): Boolean = canConnectRelay(url)
    }

    override fun disconnect() {
        if (!ended.compareAndSet(false, true)) return
        val closingListener = activeListener
        activeListener = null
        closingListener?.closeResources()
        val closing = socket ?: return
        socket = null
        closing.cancel()
        out.onClosed(1000, "client disconnect")
    }

    override fun send(msg: String): Boolean = socket?.send(msg) ?: false

    companion object {
        internal const val INCOMING_MESSAGE_BUFFER_CAPACITY = 512
    }
}
