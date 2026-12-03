package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.nip44v3.Nip44v3
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import kotlin.io.encoding.Base64
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertThrows

class Nip44v3FuzzTest {
    private val sender = KeyPair(ByteArray(32) { 1 })
    private val receiver = KeyPair(ByteArray(32) { 2 })

    @FuzzTest
    fun fuzzDecrypt(data: FuzzedDataProvider) {
        val expectedKind = data.consumeInt(0, 65535)
        val expectedScope = data.consumeString(32)
        val payload = when (data.consumeInt(0, 2)) {
            0 -> data.consumeRemainingAsString()
            1 -> Base64.encode(data.consumeRemainingAsBytes())
            else -> Base64.encode(byteArrayOf(Nip44v3.VERSION) + data.consumeRemainingAsBytes())
        }

        try {
            Nip44v3.decrypt(
                payload = payload,
                privKey = receiver.privKey!!,
                pubKey = sender.pubKey,
                expectedKind = expectedKind,
                expectedScope = expectedScope,
            )
        } catch (_: Nip44v3.Nip44v3Exception) {
        }
    }

    @FuzzTest
    fun fuzzUnpad(data: ByteArray) {
        try {
            Nip44v3.unpad(data)
        } catch (_: Nip44v3.Nip44v3Exception) {
        }
    }

    @FuzzTest
    fun fuzzTamperedCiphertext(data: FuzzedDataProvider) {
        val kind = data.consumeInt(0, 65535)
        val scope = data.consumeString(32)
        val nonce = ByteArray(32) { data.consumeByte() }
        val mutation = data.consumeInt(0, 3)
        val position = data.consumeInt(0, Int.MAX_VALUE)
        val bit = data.consumeInt(0, 7)
        val extra = data.consumeBytes(16)
        val plaintext = data.consumeRemainingAsBytes()

        val original = Base64.decode(Nip44v3.encryptWithNonce(plaintext, sender.privKey!!, receiver.pubKey, kind, scope, nonce))
        val tampered = when (mutation) {
            0 -> original.copyOf().also { it[position % it.size] = (it[position % it.size].toInt() xor (1 shl bit)).toByte() }
            1 -> original.copyOf(position % original.size)
            2 -> original + extra
            else -> original.copyOf().also { it[position % it.size] = extra.firstOrNull() ?: 0 }
        }
        if (tampered.contentEquals(original)) return

        assertThrows(Nip44v3.Nip44v3Exception::class.java) {
            Nip44v3.decrypt(
                payload = Base64.encode(tampered),
                privKey = receiver.privKey!!,
                pubKey = sender.pubKey,
                expectedKind = kind,
                expectedScope = scope,
            )
        }
    }

    @FuzzTest
    fun fuzzRoundTrip(data: FuzzedDataProvider) {
        val kind = data.consumeInt(0, 65535)
        val scope = data.consumeString(64)
        val nonce = data.consumeBytes(32)
        if (nonce.size < 32) return
        val plaintext = data.consumeRemainingAsBytes()

        val encrypted = Nip44v3.encryptWithNonce(
            plaintext = plaintext,
            privKey = sender.privKey!!,
            pubKey = receiver.pubKey,
            kind = kind,
            scope = scope,
            nonce = nonce,
        )

        val decrypted = Nip44v3.decrypt(
            payload = encrypted,
            privKey = receiver.privKey!!,
            pubKey = sender.pubKey,
            expectedKind = kind,
            expectedScope = scope,
        )
        assertArrayEquals(plaintext, decrypted)

        assertThrows(Nip44v3.Nip44v3Exception::class.java) {
            Nip44v3.decrypt(
                payload = encrypted,
                privKey = receiver.privKey!!,
                pubKey = sender.pubKey,
                expectedKind = kind + 1,
                expectedScope = scope,
            )
        }
    }
}
