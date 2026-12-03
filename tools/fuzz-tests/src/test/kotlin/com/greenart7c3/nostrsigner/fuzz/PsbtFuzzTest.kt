package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.psbt.PsbtDecoder
import com.greenart7c3.nostrsigner.common.psbt.PsbtSighashPolicy
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.PsbtParseException
import com.vitorpamplona.quartz.utils.Hex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

class PsbtFuzzTest {
    private val xOnlyPubKey = KeyPair(ByteArray(32) { 1 }).pubKey

    @FuzzTest
    fun fuzzDecodePsbt(data: ByteArray) {
        verifyDecodedPsbt(data.decodeToString())
        verifyDecodedPsbt(Hex.encode(data))
    }

    @FuzzTest
    fun fuzzScriptPubKeyToAddress(data: FuzzedDataProvider) {
        val hrp = data.pickValue(HRPS)
        val script = data.consumeRemainingAsBytes()
        val address = PsbtDecoder.scriptPubKeyToAddress(script, hrp)
        if (address != null) {
            assertTrue(address.startsWith("${hrp}1"))
            assertTrue(address.substring(hrp.length + 1).all { it in BECH32_CHARSET })
        }
    }

    @FuzzTest
    fun fuzzPsbtSighashPolicy(data: ByteArray) {
        checkSighashPolicy(data.decodeToString())
        checkSighashPolicy(Hex.encode(data))
    }

    private fun verifyDecodedPsbt(psbtHex: String) {
        val decoded = PsbtDecoder.decode(psbtHex, xOnlyPubKey)
        if (decoded.parseError == null) {
            val expectedTotal = decoded.outputs.fold(0L) { acc, out -> acc + out.valueSats }
            assertEquals(expectedTotal, decoded.totalSent + decoded.totalChange)
            decoded.outputs.forEach { output ->
                output.address?.let { address ->
                    assertTrue(address.startsWith("bc1"))
                    assertTrue(address.substringAfter("bc1").all { it in BECH32_CHARSET })
                }
            }
        }
    }

    private fun checkSighashPolicy(psbtHex: String) {
        try {
            PsbtSighashPolicy.requireCommitsToAllOutputs(psbtHex, xOnlyPubKey)
        } catch (_: PsbtParseException) {
        } catch (_: IllegalArgumentException) {
        } catch (_: IllegalStateException) {
        }
    }

    private companion object {
        const val BECH32_CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
        val HRPS = arrayOf("bc", "tb", "bcrt")
    }
}
