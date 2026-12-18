package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.PrivateHosts
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

enum class TorMode {
    DISABLED,
    EXTERNAL,
    BUILTIN,
}

object LocalRelays {
    fun hostOf(url: String): String? = PrivateHosts.normalizeHost(PrivateHosts.httpFormForHostLookup(url).toHttpUrlOrNull()?.host)

    fun isLocal(url: NormalizedRelayUrl): Boolean = isLocal(url.url)

    fun isLocal(url: String): Boolean = hostOf(url)?.let(PrivateHosts::isLocalOrPrivateHost) == true

    fun isOnion(url: String): Boolean = hostOf(url)?.let(PrivateHosts::isOnionHost) == true

    fun isInsecure(url: String): Boolean = PrivateHosts.isInsecureRelayUrl(url, hostOf(url))
}

object RelayHttpClients {
    const val LOCALHOST = "127.0.0.1"

    private const val DIRECT_TIMEOUT_SECONDS = 30L
    private const val TOR_TIMEOUT_SECONDS = DIRECT_TIMEOUT_SECONDS * 3

    private val direct: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(LocalNameDns)
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", "Amber/${BuildVariant.version}").build())
            }
            .pingInterval(30, TimeUnit.SECONDS)
            .readTimeout(DIRECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(DIRECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    private val local: OkHttpClient by lazy {
        direct.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val proxied = ConcurrentHashMap<Int, OkHttpClient>()

    fun socksPortFor(url: String, mode: TorMode, externalPort: Int, builtinPort: Int): Int? = when {
        LocalRelays.isLocal(url) -> null
        mode == TorMode.DISABLED -> null
        mode == TorMode.EXTERNAL -> externalPort
        else -> builtinPort
    }

    fun clientFor(url: NormalizedRelayUrl): OkHttpClient = clientFor(url.url)

    fun clientFor(url: String): OkHttpClient {
        if (LocalRelays.isLocal(url)) return local
        val settings = SettingsStore.settings.value
        val port = socksPortFor(url, settings.torMode, settings.proxyPort, TorManager.socksPort.value) ?: return direct
        return proxied.computeIfAbsent(port) {
            direct.newBuilder()
                .proxy(Proxy(Proxy.Type.SOCKS, InetSocketAddress(LOCALHOST, port)))
                .readTimeout(TOR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .connectTimeout(TOR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
        }
    }

    fun isSocksProxyAlive(port: Int): Boolean = port in 1..65535 &&
        runCatching {
            Socket().use { it.connect(InetSocketAddress(LOCALHOST, port), 3000) }
            true
        }.getOrDefault(false)
}
