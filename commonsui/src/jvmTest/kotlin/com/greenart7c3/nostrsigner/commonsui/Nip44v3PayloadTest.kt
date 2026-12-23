package com.greenart7c3.nostrsigner.commonsui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Nip44v3PayloadTest {
    @Test
    fun `utf-8 text with line breaks and emoji reads as text`() {
        val text = "Hello NIP-44 v3 — ünïcødé ✓ 🔐\nline2\ttabbed\r\n"
        assertEquals(text, text.encodeToByteArray().readableTextOrNull())
    }

    @Test
    fun `empty payload reads as empty text`() {
        assertEquals("", ByteArray(0).readableTextOrNull())
    }

    @Test
    fun `invalid utf-8 is binary`() {
        assertNull(byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte()).readableTextOrNull())
    }

    @Test
    fun `valid utf-8 with control characters is binary`() {
        assertNull("ab\u0000cd".encodeToByteArray().readableTextOrNull())
        assertNull("ab\u001bcd".encodeToByteArray().readableTextOrNull())
    }

    @Test
    fun `nip44v3PayloadText formats readable text and short or truncated binary payloads`() {
        assertEquals("plain text", nip44v3PayloadText("plain text".encodeToByteArray()))

        val shortBinary = nip44v3PayloadText(byteArrayOf(0x00, 0x0a, 0xff.toByte()))
        assertTrue(shortBinary.contains("00 0a ff"))
        assertTrue(!shortBinary.endsWith(" …"))

        val longBinary = nip44v3PayloadText(ByteArray(60) { 0xab.toByte() })
        assertTrue(longBinary.contains("ab ab ab"))
        assertTrue(longBinary.endsWith(" …"))
    }
}
