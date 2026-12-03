package com.greenart7c3.nostrsigner.desktop.core

import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import java.net.InetAddress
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
    private val ipv4Literal = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val localSuffixes = listOf(".localhost", ".local")

    fun hostOf(url: String): String? {
        val trimmed = url.trim()
        val httpForm = when {
            trimmed.startsWith("wss://", ignoreCase = true) -> "https://" + trimmed.substring(6)
            trimmed.startsWith("ws://", ignoreCase = true) -> "http://" + trimmed.substring(5)
            trimmed.contains("://") -> trimmed
            isUnbracketedIpv6(trimmed) -> "http://[$trimmed]"
            else -> "http://$trimmed"
        }
        return httpForm.toHttpUrlOrNull()?.host?.lowercase()?.trimEnd('.')?.ifBlank { null }
    }

    private fun isUnbracketedIpv6(text: String): Boolean = text.count { it == ':' } > 1 && !text.startsWith("[")

    fun isLocal(url: NormalizedRelayUrl): Boolean = isLocal(url.url)

    fun isLocal(url: String): Boolean {
        val host = hostOf(url) ?: return false
        if (host == "localhost" || localSuffixes.any { host.endsWith(it) }) return true
        if (!isIpLiteral(host)) return false
        val address = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
        if (address.isLocalAddress()) return true
        val bytes = address.address
        return when (bytes.size) {
            4 -> isCarrierGradeNatIpv4(bytes)
            16 -> isUniqueLocalIpv6(bytes)
            else -> false
        }
    }

    private fun isIpLiteral(host: String): Boolean = ipv4Literal.matches(host) || host.contains(':')

    private fun isCarrierGradeNatIpv4(bytes: ByteArray): Boolean = (bytes[0].toInt() and 0xFF) == 100 && (bytes[1].toInt() and 0xC0) == 64

    private fun isUniqueLocalIpv6(bytes: ByteArray): Boolean = (bytes[0].toInt() and 0xFE) == 0xFC

    private fun InetAddress.isLocalAddress(): Boolean = isLoopbackAddress || isSiteLocalAddress || isLinkLocalAddress || isAnyLocalAddress

    fun isOnion(url: String): Boolean = hostOf(url)?.endsWith(".onion") == true

    fun isInsecure(url: String): Boolean = url.trim().startsWith("ws://", ignoreCase = true) && !isOnion(url) && !isLocal(url)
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
