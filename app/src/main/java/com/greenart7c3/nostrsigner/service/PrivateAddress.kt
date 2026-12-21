package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.common.PrivateHosts
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object PrivateAddress {
    fun hostOf(url: String): String? = PrivateHosts.normalizeHost(PrivateHosts.httpFormForHostLookup(url).toHttpUrlOrNull()?.host)

    fun isPrivate(url: String): Boolean = hostOf(url)?.let(PrivateHosts::isLocalOrPrivateHost) == true

    fun isLan(url: String): Boolean = hostOf(url)?.let(PrivateHosts::isLanHost) == true

    fun isOnion(url: String): Boolean = hostOf(url)?.let(PrivateHosts::isOnionHost) == true

    fun isInsecure(url: String): Boolean = PrivateHosts.isInsecureRelayUrl(url, hostOf(url))
}
