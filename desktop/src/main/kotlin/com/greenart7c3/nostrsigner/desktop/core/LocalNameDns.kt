package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.relays.MdnsResolver
import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns

object LocalNameDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val host = hostname.lowercase().trimEnd('.')
        return when {
            host == "localhost" || host.endsWith(".localhost") ->
                listOf(InetAddress.getByName("127.0.0.1"), InetAddress.getByName("::1"))
            host.endsWith(".local") ->
                MdnsResolver.resolve(host).ifEmpty { throw UnknownHostException("$hostname: no mDNS answer on the local network") }
            else -> Dns.SYSTEM.lookup(hostname)
        }
    }
}
