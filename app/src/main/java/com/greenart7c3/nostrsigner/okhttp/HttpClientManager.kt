/**
 * Copyright (c) 2024 Vitor Pamplona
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

import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildConfig
import java.net.InetSocketAddress
import java.net.Proxy
import java.time.Duration
import javax.net.SocketFactory
import okhttp3.OkHttpClient

object HttpClientManager {
    private val rootClient by lazy {
        OkHttpClient
            .Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .socketFactory(TaggedSocketFactory(SocketFactory.getDefault()))
            .addInterceptor(TaggingInterceptor())
            .build()
    }

    val DEFAULT_TIMEOUT_ON_WIFI: Duration = Duration.ofSeconds(10L)
    val DEFAULT_TIMEOUT_ON_MOBILE: Duration = Duration.ofSeconds(30L)

    private val PING_INTERVAL: Duration = Duration.ofSeconds(90L)

    private var defaultTimeout = DEFAULT_TIMEOUT_ON_WIFI
    private var defaultHttpClient: OkHttpClient? = null
    private var defaultHttpClientWithoutProxy: OkHttpClient? = null
    private var localHttpClient: OkHttpClient? = null
    private var userAgent: String = "Amber/${BuildConfig.VERSION_NAME}"

    private var currentProxy: Proxy? = null

    private val failClosedProxy: Proxy by lazy {
        Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 0))
    }

    private val cache = EncryptionKeyCache()

    private fun setDefaultProxy(proxy: Proxy?) {
        if (currentProxy != proxy) {
            AmberLog.d(Amber.TAG, "Changing proxy to: ${proxy != null}")
            currentProxy = proxy
            defaultHttpClient = null
        }
    }

    private fun invalidateAllClients() {
        defaultHttpClient = null
        defaultHttpClientWithoutProxy = null
        localHttpClient = null
    }

    fun releaseProxyPort(port: Int) {
        val address = currentProxy?.address() as? InetSocketAddress
        if (address != null && address.port == port) {
            setDefaultProxy(failClosedProxy)
        }
    }

    fun setDefaultTimeout(timeout: Duration) {
        AmberLog.d(Amber.TAG, "Changing timeout to: $timeout")
        if (defaultTimeout.seconds != timeout.seconds) {
            defaultTimeout = timeout
            invalidateAllClients()
        }
    }

    fun setDefaultUserAgent(userAgentHeader: String) {
        AmberLog.d(Amber.TAG, "Changing userAgent")
        if (userAgent != userAgentHeader) {
            userAgent = userAgentHeader
            invalidateAllClients()
        }
    }

    private fun buildHttpClient(
        proxy: Proxy?,
        timeout: Duration,
        followRedirects: Boolean = true,
    ): OkHttpClient {
        val seconds = if (proxy != null) timeout.seconds * 3 else timeout.seconds
        val duration = Duration.ofSeconds(seconds)
        val builder = rootClient
            .newBuilder()
            .proxy(proxy)
            .readTimeout(duration)
            .connectTimeout(duration)
            .writeTimeout(duration)
            .pingInterval(PING_INTERVAL)
            .followRedirects(followRedirects)
            .followSslRedirects(followRedirects)
            .addInterceptor(DefaultContentTypeInterceptor(userAgent))
            .addNetworkInterceptor(LoggingInterceptor())
            .addNetworkInterceptor(EncryptedBlobInterceptor(cache))

        if (proxy != null) {
            builder.disableFastFallback()
        } else {
            builder.dns(LocalNameDns)
        }

        return builder.build()
    }

    @Suppress("NoComments")
    private fun OkHttpClient.Builder.disableFastFallback() {
        // Reflective because the offline flavor compiles against OkHttp 4 (via Coil), which has no fastFallback(Boolean).
        runCatching {
            OkHttpClient.Builder::class.java
                .getMethod("fastFallback", Boolean::class.javaPrimitiveType)
                .invoke(this, false)
        }
    }

    fun getHttpClient(useProxy: Boolean): OkHttpClient = if (useProxy) {
        if (defaultHttpClient == null) {
            defaultHttpClient = buildHttpClient(currentProxy, defaultTimeout)
        }
        defaultHttpClient!!
    } else {
        if (defaultHttpClientWithoutProxy == null) {
            defaultHttpClientWithoutProxy = buildHttpClient(null, defaultTimeout)
        }
        defaultHttpClientWithoutProxy!!
    }

    fun getLocalHttpClient(): OkHttpClient {
        if (localHttpClient == null) {
            localHttpClient = buildHttpClient(null, defaultTimeout, followRedirects = false)
        }
        return localHttpClient!!
    }

    fun getDefaultTimeout(): Duration = defaultTimeout

    fun getCurrentProxy(): Proxy? = currentProxy

    fun setDefaultProxyOnPort(port: Int) {
        setDefaultProxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port)))
    }

    fun clearProxy() {
        setDefaultProxy(null)
    }
}
