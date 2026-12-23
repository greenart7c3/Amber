package com.greenart7c3.nostrsigner.commonsui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
