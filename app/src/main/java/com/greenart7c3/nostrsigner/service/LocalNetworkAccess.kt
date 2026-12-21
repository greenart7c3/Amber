package com.greenart7c3.nostrsigner.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.common.PrivateHosts
import com.greenart7c3.nostrsigner.okhttp.LocalNameDns
import com.vitorpamplona.quartz.nip01Core.relay.client.listeners.RelayConnectionListener
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val BITS_PER_BYTE = 8
private const val LINK_PREFIX_CACHE_TTL_MILLIS = 10_000L

fun hasLocalNetworkPermission(context: Context): Boolean {
    if (BuildFlavorChecker.isOfflineFlavor()) return true
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return true
    return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
}

data class LinkPrefix(
    val addressBytes: ByteArray,
    val prefixLength: Int,
) {
    fun contains(targetBytes: ByteArray): Boolean {
        if (addressBytes.size != targetBytes.size) return false
        val maxBits = addressBytes.size * BITS_PER_BYTE
        if (prefixLength !in 1..maxBits) return false
        val fullBytes = prefixLength / BITS_PER_BYTE
        if ((0 until fullBytes).any { addressBytes[it] != targetBytes[it] }) return false
        val remainingBits = prefixLength % BITS_PER_BYTE
        val mask = (0xFF shl (BITS_PER_BYTE - remainingBits)) and 0xFF
        return remainingBits == 0 || (addressBytes[fullBytes].toInt() and mask) == (targetBytes[fullBytes].toInt() and mask)
    }

    override fun equals(other: Any?): Boolean = other is LinkPrefix &&
        prefixLength == other.prefixLength &&
        addressBytes.contentEquals(other.addressBytes)

    override fun hashCode(): Int = 31 * addressBytes.contentHashCode() + prefixLength
}

private data class CachedLinkPrefixes(
    val prefixes: List<LinkPrefix>,
    val expiresAtMillis: Long,
)

private val cachedLinkPrefixes = AtomicReference<CachedLinkPrefixes?>(null)

internal fun deviceLinkPrefixes(nowMillis: Long = System.currentTimeMillis()): List<LinkPrefix> {
    val cached = cachedLinkPrefixes.get()
    if (cached != null && nowMillis < cached.expiresAtMillis) return cached.prefixes
    val fresh = readActiveLinkPrefixes()
    cachedLinkPrefixes.set(CachedLinkPrefixes(fresh, nowMillis + LINK_PREFIX_CACHE_TTL_MILLIS))
    return fresh
}

private fun readActiveLinkPrefixes(): List<LinkPrefix> = runCatching {
    val interfaces = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
    Collections.list(interfaces)
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.activeLinkPrefixes() }
}.getOrDefault(emptyList())

private fun NetworkInterface.activeLinkPrefixes(): List<LinkPrefix> = interfaceAddresses.mapNotNull { ifaceAddr ->
    val addr = ifaceAddr.address ?: return@mapNotNull null
    val prefixLen = ifaceAddr.networkPrefixLength.toInt()
    if (addr.isLoopbackAddress || prefixLen <= 0) null else LinkPrefix(addr.address, prefixLen)
}

internal fun isLocalNetworkAddress(
    address: InetAddress,
    linkPrefixes: List<LinkPrefix>,
): Boolean {
    if (address.isLoopbackAddress || address.isAnyLocalAddress) return false
    val bytes = address.address
    return PrivateHosts.isLanIpBytes(bytes) || linkPrefixes.any { it.contains(bytes) }
}

fun isRelayOnLocalNetwork(
    relay: NormalizedRelayUrl,
    isProxied: Boolean,
    resolve: (String) -> List<InetAddress> = LocalNameDns::lookup,
    linkPrefixes: () -> List<LinkPrefix> = ::deviceLinkPrefixes,
): Boolean {
    if (isProxied) return false
    val host = PrivateAddress.hostOf(relay.url) ?: return false
    return when {
        PrivateHosts.isLanHost(host) -> true
        PrivateHosts.isLocalOrPrivateHost(host) -> false
        else -> resolvesToLocalNetwork(host, resolve, linkPrefixes)
    }
}

private fun resolvesToLocalNetwork(
    host: String,
    resolve: (String) -> List<InetAddress>,
    linkPrefixes: () -> List<LinkPrefix>,
): Boolean {
    val resolved = runCatching { resolve(host) }.getOrNull().orEmpty()
    if (resolved.isEmpty()) return false
    val prefixes = linkPrefixes()
    return resolved.any { isLocalNetworkAddress(it, prefixes) }
}

class LocalNetworkPermissionRequest(
    val host: String,
    val result: CompletableDeferred<Boolean> = CompletableDeferred(),
)

object LocalNetworkAccess {
    private const val MAX_BLOCKED_HOSTS = 32

    private val _interactiveRequest = MutableStateFlow<LocalNetworkPermissionRequest?>(null)
    val interactiveRequest: StateFlow<LocalNetworkPermissionRequest?> = _interactiveRequest.asStateFlow()

    private val _blockedHosts = MutableStateFlow<Set<String>>(emptySet())
    val blockedHosts: StateFlow<Set<String>> = _blockedHosts.asStateFlow()

    private val _passivePromptDismissed = MutableStateFlow(false)
    val passivePromptDismissed: StateFlow<Boolean> = _passivePromptDismissed.asStateFlow()

    suspend fun requestInteractive(host: String): Boolean {
        val request = LocalNetworkPermissionRequest(host)
        _interactiveRequest.getAndUpdate { request }?.result?.complete(false)
        return try {
            request.result.await()
        } finally {
            _interactiveRequest.compareAndSet(request, null)
        }
    }

    fun completeInteractive(request: LocalNetworkPermissionRequest, granted: Boolean) {
        request.result.complete(granted)
        _interactiveRequest.compareAndSet(request, null)
    }

    fun reportBlockedHost(host: String) {
        _blockedHosts.update { current ->
            if (host in current || current.size >= MAX_BLOCKED_HOSTS) current else current + host
        }
    }

    fun dismissPassivePrompt() {
        _passivePromptDismissed.value = true
    }

    fun clearBlockedHosts() {
        _blockedHosts.value = emptySet()
        _passivePromptDismissed.value = false
    }
}

class LocalNetworkRelayWatcher(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val isProxied: (NormalizedRelayUrl) -> Boolean,
    private val shouldIgnore: () -> Boolean = { false },
    private val hasPermission: (Context) -> Boolean = ::hasLocalNetworkPermission,
    private val resolve: (String) -> List<InetAddress> = LocalNameDns::lookup,
    private val linkPrefixes: () -> List<LinkPrefix> = ::deviceLinkPrefixes,
    private val reportBlocked: (String) -> Unit = LocalNetworkAccess::reportBlockedHost,
) : RelayConnectionListener {
    override fun onCannotConnect(relay: IRelayClient, errorMessage: String) {
        if (shouldIgnore() || hasPermission(appContext)) return
        val url = relay.url
        if (isProxied(url)) return
        val host = PrivateAddress.hostOf(url.url) ?: return
        scope.launch(Dispatchers.IO) {
            if (!shouldIgnore() && !hasPermission(appContext) && isRelayOnLocalNetwork(url, isProxied = false, resolve = resolve, linkPrefixes = linkPrefixes)) {
                reportBlocked(host)
            }
        }
    }
}
