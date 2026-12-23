package com.greenart7c3.nostrsigner.okhttp

import android.net.TrafficStats
import android.util.LruCache
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.relays.MdnsResolver
import com.vitorpamplona.crypto.aes.AESGCM
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.sockets.WebSocketListener
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.UnknownHostException
import java.time.Duration
import javax.net.SocketFactory
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.Route
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class OkHttpInterceptorsAndWebSocketCoverageTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, MdnsResolver)
            mockkStatic(TrafficStats::class)
            mockkConstructor(LruCache::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(LruCache::class)
            unmockkStatic(TrafficStats::class)
            unmockkObject(AmberLog, MdnsResolver)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, MdnsResolver, answers = true, recordedCalls = true)
        clearStaticMockk(TrafficStats::class)
        clearConstructorMockk(LruCache::class)

        val lruBacking = mutableMapOf<Any?, Any?>()
        every { anyConstructed<LruCache<Any?, Any?>>().get(any()) } answers { lruBacking[firstArg()] }
        every { anyConstructed<LruCache<Any?, Any?>>().put(any(), any()) } answers { lruBacking.put(firstArg(), secondArg()) }

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>(), any()) } returns Unit
        every { TrafficStats.getThreadStatsTag() } returns -1
        every { TrafficStats.setThreadStatsTag(any()) } returns Unit

        HttpClientManager.clearProxy()
        HttpClientManager.setDefaultTimeout(HttpClientManager.DEFAULT_TIMEOUT_ON_WIFI)
    }

    @After
    fun tearDown() {
        HttpClientManager.clearProxy()
        HttpClientManager.setDefaultTimeout(HttpClientManager.DEFAULT_TIMEOUT_ON_WIFI)
    }

    private fun chainFor(
        request: Request,
        response: Response,
        connection: Connection? = null,
    ): Interceptor.Chain = mockk(relaxed = true) {
        every { request() } returns request
        every { proceed(any()) } returns response
        every { connection() } returns connection
    }

    @Test
    fun `EncryptedBlobInterceptor decrypts normal and hex-nonce AESGCM handles failure and redirects`() {
        val key = ByteArray(32) { (it + 1).toByte() }
        val nonce = ByteArray(12) { (it + 5).toByte() }
        val cipher = AESGCM(key, nonce)
        val plain = "hello encrypted blob".toByteArray()
        val encrypted = cipher.encrypt(plain)

        val cache = EncryptionKeyCache()
        val url = "https://cdn.example.com/blob.bin"
        val req = Request.Builder().url(url).build()
        val interceptor = EncryptedBlobInterceptor(cache)

        val passthroughResp = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(plain.toResponseBody("application/octet-stream".toMediaType()))
            .build()
        assertSame(passthroughResp, interceptor.intercept(chainFor(req, passthroughResp)))

        cache.add(url, cipher)
        cache.add(url, AESGCM(ByteArray(32), ByteArray(12)))
        assertSame(cipher, cache.get(url))

        val okEncResp = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(encrypted.toResponseBody("application/octet-stream".toMediaType()))
            .build()
        val decryptedResp = interceptor.intercept(chainFor(req, okEncResp))
        assertArrayEquals(plain, decryptedResp.body.bytes())

        val hexNonceCipher = AESGCM(key, nonce.toHexKey().toByteArray(Charsets.UTF_8))
        val hexEncrypted = hexNonceCipher.encrypt(plain)
        val hexResp = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(hexEncrypted.toResponseBody("application/octet-stream".toMediaType()))
            .build()
        assertArrayEquals(plain, interceptor.intercept(chainFor(req, hexResp)).body.bytes())

        val badResp = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("corrupt".toByteArray().toResponseBody("application/octet-stream".toMediaType()))
            .build()
        assertSame(badResp, interceptor.intercept(chainFor(req, badResp)))

        val redirectUrl = "https://cdn.example.com/redirected.bin"
        val redirectResp = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(302)
            .message("Found")
            .header("Location", redirectUrl)
            .body(ByteArray(0).toResponseBody())
            .build()
        interceptor.intercept(chainFor(req, redirectResp))
        assertSame(cipher, cache.get(redirectUrl))
    }

    @Test
    fun `LoggingInterceptor DefaultContentTypeInterceptor TaggingInterceptor and TaggedSocketFactory work`() {
        val req = Request.Builder().url("https://example.com/test").build()
        val resp = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(ByteArray(0).toResponseBody()).build()

        val route = mockk<Route>(relaxed = true) {
            every { proxy } returns Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 9050))
        }
        val conn = mockk<Connection>(relaxed = true) { every { route() } returns route }
        assertSame(resp, LoggingInterceptor().intercept(chainFor(req, resp, conn)))
        assertSame(resp, LoggingInterceptor().intercept(chainFor(req, resp, null)))

        val capturedReq = slot<Request>()
        val uaChain = mockk<Interceptor.Chain>(relaxed = true) {
            every { request() } returns req
            every { proceed(capture(capturedReq)) } returns resp
        }
        DefaultContentTypeInterceptor("Amber/test").intercept(uaChain)
        assertEquals("Amber/test", capturedReq.captured.header("User-Agent"))

        TaggingInterceptor().intercept(chainFor(req, resp))
        verify(atLeast = 1) { TrafficStats.setThreadStatsTag(0x0001) }

        val delegate = mockk<SocketFactory>(relaxed = true)
        val sock = mockk<Socket>(relaxed = true)
        val addr = InetAddress.getLoopbackAddress()
        every { delegate.createSocket() } returns sock
        every { delegate.createSocket(any<String>(), any<Int>()) } returns sock
        every { delegate.createSocket(any<String>(), any<Int>(), any<InetAddress>(), any<Int>()) } returns sock
        every { delegate.createSocket(any<InetAddress>(), any<Int>()) } returns sock
        every { delegate.createSocket(any<InetAddress>(), any<Int>(), any<InetAddress>(), any<Int>()) } returns sock
        val tagged = TaggedSocketFactory(delegate)
        assertSame(sock, tagged.createSocket())
        assertSame(sock, tagged.createSocket("localhost", 80))
        assertSame(sock, tagged.createSocket("localhost", 80, addr, 0))
        assertSame(sock, tagged.createSocket(addr, 80))
        assertSame(sock, tagged.createSocket(addr, 80, addr, 0))
    }

    @Test
    fun `LocalNameDns resolves localhost and dot-local and HttpClientManager manages clients`() {
        val localAddrs = LocalNameDns.lookup("localhost")
        assertEquals(2, localAddrs.size)
        assertEquals(2, LocalNameDns.lookup("sub.localhost.").size)

        val mdnsAddr = InetAddress.getByName("192.168.1.42")
        every { MdnsResolver.resolve("nas.local") } returns listOf(mdnsAddr)
        assertEquals(listOf(mdnsAddr), LocalNameDns.lookup("nas.local"))

        every { MdnsResolver.resolve("missing.local") } returns emptyList()
        assertTrue(runCatching { LocalNameDns.lookup("missing.local") }.exceptionOrNull() is UnknownHostException)

        HttpClientManager.setDefaultUserAgent("Amber/custom")
        HttpClientManager.setDefaultTimeout(Duration.ofSeconds(15))
        assertEquals(15L, HttpClientManager.getDefaultTimeout().seconds)

        val direct = HttpClientManager.getHttpClient(false)
        assertSame(direct, HttpClientManager.getHttpClient(false))
        val local = HttpClientManager.getLocalHttpClient()
        assertFalse(local.followRedirects)

        HttpClientManager.setDefaultProxyOnPort(9055)
        assertNotNull(HttpClientManager.getCurrentProxy())
        val proxied = HttpClientManager.getHttpClient(true)
        assertEquals(45_000, proxied.connectTimeoutMillis)

        HttpClientManager.releaseProxyPort(9055)
        HttpClientManager.clearProxy()
        assertNull(HttpClientManager.getCurrentProxy())
    }

    @Test
    fun `OkHttpWebSocket handles connect send needsReconnect listener callbacks and disconnect`() {
        val url = NormalizedRelayUrl("wss://relay.example.com/")
        val listener = mockk<WebSocketListener>(relaxed = true)
        val rawWs = mockk<okhttp3.WebSocket>(relaxed = true) {
            every { send("hello") } returns true
        }
        val listenerSlot = slot<okhttp3.WebSocketListener>()
        var currentClient = mockk<OkHttpClient>(relaxed = true) {
            every { proxy } returns null
            every { readTimeoutMillis } returns 10_000
            every { writeTimeoutMillis } returns 10_000
            every { connectTimeoutMillis } returns 10_000
            every { callTimeoutMillis } returns 0
            every { newWebSocket(any(), capture(listenerSlot)) } returns rawWs
        }

        val builder = OkHttpWebSocket.Builder({ currentClient }, canConnectRelay = { true })
        assertTrue(builder.canConnect(url))
        val ws = builder.build(url, listener)
        assertTrue(ws.needsReconnect())
        assertFalse(ws.send("before-connect"))

        ws.connect()
        assertFalse(ws.needsReconnect())
        assertTrue(ws.send("hello"))

        currentClient = mockk(relaxed = true) {
            every { proxy } returns Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", 9050))
        }
        assertTrue(ws.needsReconnect())

        val openResp = Response.Builder()
            .request(ws.buildRequest())
            .protocol(Protocol.HTTP_1_1)
            .code(101)
            .message("Switching Protocols")
            .header("Sec-WebSocket-Extensions", "permessage-deflate")
            .sentRequestAtMillis(100L)
            .receivedResponseAtMillis(142L)
            .build()
        listenerSlot.captured.onOpen(rawWs, openResp)
        verify(exactly = 1) { listener.onOpen(42, true) }

        listenerSlot.captured.onMessage(rawWs, """["EOSE","1"]""")
        listenerSlot.captured.onClosing(rawWs, 1000, "bye")
        verify(exactly = 1) { rawWs.close(1000, null) }

        listenerSlot.captured.onClosed(rawWs, 1000, "closed")
        verify(exactly = 1) { listener.onClosed(1000, "closed") }
        assertTrue(ws.needsReconnect())

        val ws2 = builder.build(url, listener)
        currentClient = mockk(relaxed = true) {
            every { newWebSocket(any(), capture(listenerSlot)) } returns rawWs
        }
        ws2.connect()
        listenerSlot.captured.onFailure(rawWs, RuntimeException("boom"), openResp)
        verify(exactly = 1) { listener.onFailure(any(), 101, "Switching Protocols") }

        val ws3 = builder.build(url, listener)
        ws3.connect()
        ws3.disconnect()
        ws3.disconnect()
        verify(atLeast = 1) { rawWs.cancel() }
    }
}
