package com.greenart7c3.nostrsigner.okhttp

import android.net.TrafficStats
import java.net.InetAddress
import java.net.Socket
import javax.net.SocketFactory

class TaggedSocketFactory(private val delegate: SocketFactory) : SocketFactory() {
    private fun tagThread() {
        if (TrafficStats.getThreadStatsTag() == -1) {
            TrafficStats.setThreadStatsTag(0x0001)
        }
    }

    override fun createSocket(): Socket {
        tagThread()
        return delegate.createSocket()
    }

    override fun createSocket(host: String?, port: Int): Socket {
        tagThread()
        return delegate.createSocket(host, port)
    }

    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket {
        tagThread()
        return delegate.createSocket(host, port, localHost, localPort)
    }

    override fun createSocket(host: InetAddress?, port: Int): Socket {
        tagThread()
        return delegate.createSocket(host, port)
    }

    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket {
        tagThread()
        return delegate.createSocket(address, port, localAddress, localPort)
    }
}
