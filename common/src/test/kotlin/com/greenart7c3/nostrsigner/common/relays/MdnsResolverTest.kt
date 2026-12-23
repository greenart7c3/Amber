package com.greenart7c3.nostrsigner.common.relays

import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MdnsResolverTest {
    @Test
    fun theQueryAsksForAAndAaaa() {
        val query = MdnsResolver.query("nas.local")
        val name = byteArrayOf(3, 'n'.code.toByte(), 'a'.code.toByte(), 's'.code.toByte(), 5) + "local".toByteArray() + byteArrayOf(0)
        val expected = byteArrayOf(0, 0, 0, 0, 0, 2, 0, 0, 0, 0, 0, 0) +
            name + byteArrayOf(0, 1, 0, 1) +
            name + byteArrayOf(0, 28, 0, 1)
        assertArrayEquals(expected, query)
    }

    private val questionOffset: Byte = 12

    private fun responseToNasLocalQuestion(vararg answers: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val header = byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 1, 0, answers.size.toByte(), 0, 0, 0, 0)
        out.write(header)
        check(out.size() == questionOffset.toInt())
        val nasLocalAIn = byteArrayOf(3) + "nas".toByteArray() + byteArrayOf(5) + "local".toByteArray() + byteArrayOf(0, 0, 1, 0, 1)
        out.write(nasLocalAIn)
        answers.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun recordNamedByPointerToTheQuestion(type: Int, data: ByteArray, cacheFlush: Boolean = true) = byteArrayOf(0xC0.toByte(), questionOffset, 0, type.toByte(), if (cacheFlush) 0x80.toByte() else 0, 1, 0, 0, 0, 120, 0, data.size.toByte()) + data

    @Test
    fun answersAreParsedThroughNameCompression() {
        val v4 = byteArrayOf(192.toByte(), 168.toByte(), 1, 20)
        val v6 = InetAddress.getByName("fe80::1").address
        val found = MdnsResolver.parseAnswers(responseToNasLocalQuestion(recordNamedByPointerToTheQuestion(1, v4), recordNamedByPointerToTheQuestion(28, v6)), "nas.local")
        assertEquals(listOf("192.168.1.20", "fe80:0:0:0:0:0:0:1"), found.map { it.hostAddress })
    }

    @Test
    fun answersForOtherNamesAreIgnored() {
        val other = byteArrayOf(5) + "other".toByteArray() + byteArrayOf(5) + "local".toByteArray() + byteArrayOf(0, 0, 1, 0x80.toByte(), 1, 0, 0, 0, 120, 0, 4, 10, 0, 0, 9)
        assertTrue(MdnsResolver.parseAnswers(responseToNasLocalQuestion(other), "nas.local").isEmpty())
    }

    @Test
    fun aCompressionLoopIsRejected() {
        val loop = responseToNasLocalQuestion(byteArrayOf(0xC0.toByte(), 0))
        val recordNamePointingAtItself = loop.copyOf().also {
            val at = it.size - 2
            it[at + 1] = at.toByte()
        }
        assertThrows(IllegalArgumentException::class.java) { MdnsResolver.parseAnswers(recordNamePointingAtItself, "nas.local") }
    }

    @Test
    fun resolveReturnsMatchingAnswerFromResponderAndSkipsUnrelatedPackets() {
        val v4 = byteArrayOf(10, 0, 0, 42)
        val unrelated = responseToNasLocalQuestion(
            byteArrayOf(5) + "other".toByteArray() + byteArrayOf(5) + "local".toByteArray() + byteArrayOf(0, 0, 1, 0x80.toByte(), 1, 0, 0, 0, 120, 0, 4, 10, 0, 0, 9),
        )
        val matching = responseToNasLocalQuestion(recordNamedByPointerToTheQuestion(1, v4))
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { responder ->
            responder.soTimeout = 2000
            val serverThread = Thread {
                val request = DatagramPacket(ByteArray(512), 512)
                responder.receive(request)
                responder.send(DatagramPacket(unrelated, unrelated.size, request.socketAddress))
                responder.send(DatagramPacket(matching, matching.size, request.socketAddress))
            }.apply { start() }
            try {
                val target = InetSocketAddress(InetAddress.getLoopbackAddress(), responder.localPort)
                val found = MdnsResolver.resolve("NAS.LOCAL.", timeoutMs = 1000, target = target)
                assertEquals(listOf("10.0.0.42"), found.map { it.hostAddress })
            } finally {
                serverThread.join(2000)
            }
        }
    }

    @Test
    fun resolveReturnsEmptyListWhenNoReplyArrives() {
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { silentResponder ->
            val target = InetSocketAddress(InetAddress.getLoopbackAddress(), silentResponder.localPort)
            val found = MdnsResolver.resolve("silent.local", timeoutMs = 50, target = target)
            assertTrue(found.isEmpty())
        }
    }

    @Test
    fun resolveReturnsEmptyListForInvalidDnsNamesWithoutOpeningASocket() {
        assertTrue(MdnsResolver.resolve(".local").isEmpty())
        assertTrue(MdnsResolver.resolve("a..local").isEmpty())
        assertTrue(MdnsResolver.resolve("${"a".repeat(64)}.local").isEmpty())
    }

    @Test
    fun resolveWithDefaultMulticastTargetTimesOutCleanlyWhenUnanswered() {
        val found = MdnsResolver.resolve("unanswered-amber-test.local", timeoutMs = 15)
        assertTrue(found.isEmpty())
    }
}
