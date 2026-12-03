package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.psbt.PsbtDecoder
import com.greenart7c3.nostrsigner.common.psbt.PsbtSighashPolicy
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.BitcoinTransaction
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.OutPoint
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.Psbt
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.PsbtParseException
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.TaprootSigHash
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.TxIn
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.TxOut
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.setInputSighashType
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.setInputTapInternalKey
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.setInputTapKeySig
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.setInputWitnessUtxo
import com.vitorpamplona.quartz.nipBCOnchainZaps.taproot.TaprootAddress
import com.vitorpamplona.quartz.utils.Hex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue

class PsbtFuzzTest {
    private val userKey = KeyPair(ByteArray(32) { 1 })
    private val otherKey = KeyPair(ByteArray(32) { 2 })
    private val xOnlyPubKey = userKey.pubKey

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

    @FuzzTest
    fun fuzzBuiltPsbt(data: FuzzedDataProvider) {
        val inputs = List(data.consumeInt(1, 4)) { builtInput(data) }
        val outputs = List(data.consumeInt(1, 3)) { TxOut(data.consumeLong(0, 2_100_000_000_000_000L), scriptPubKey(data.consumeInt(0, 2))) }
        val psbt = Psbt.fromUnsignedTx(
            BitcoinTransaction(
                version = 2,
                inputs = inputs.indices.map { TxIn(OutPoint("%064x".format(it + 1), it.toLong())) },
                outputs = outputs,
                lockTime = 0,
            ),
        )
        inputs.forEachIndexed { index, input ->
            input.witnessValue?.let { psbt.setInputWitnessUtxo(index, TxOut(it, scriptPubKey(0))) }
            input.internalKey?.let { psbt.setInputTapInternalKey(index, it) }
            if (input.keySigned) psbt.setInputTapKeySig(index, ByteArray(64) { 7 })
            input.sighashType?.let { psbt.setInputSighashType(index, it) }
        }
        val hex = psbt.toHex()

        val mustRefuse = inputs.any { input ->
            input.internalKey.contentEquals(xOnlyPubKey) &&
                !input.keySigned &&
                input.sighashType != null &&
                input.sighashType != TaprootSigHash.SIGHASH_DEFAULT &&
                input.sighashType != TaprootSigHash.SIGHASH_ALL
        }
        if (mustRefuse) {
            assertThrows(IllegalArgumentException::class.java) { PsbtSighashPolicy.requireCommitsToAllOutputs(hex, xOnlyPubKey) }
        } else {
            PsbtSighashPolicy.requireCommitsToAllOutputs(hex, xOnlyPubKey)
        }

        val decoded = PsbtDecoder.decode(hex, xOnlyPubKey)
        assertNull(decoded.parseError)
        val ownScript = scriptPubKey(0)
        assertEquals(outputs.filter { it.scriptPubKey.contentEquals(ownScript) }.sumOf { it.valueSats }, decoded.totalChange)
        assertEquals(outputs.filterNot { it.scriptPubKey.contentEquals(ownScript) }.sumOf { it.valueSats }, decoded.totalSent)
        decoded.outputs.zip(outputs).forEach { (shown, actual) -> assertEquals(actual.scriptPubKey.contentEquals(ownScript), shown.isChange) }
        val expectedFee = if (inputs.all { it.witnessValue != null }) inputs.sumOf { it.witnessValue!! } - outputs.sumOf { it.valueSats } else null
        assertEquals(expectedFee, decoded.feeSats)
    }

    private class BuiltInput(
        val internalKey: ByteArray?,
        val keySigned: Boolean,
        val sighashType: Int?,
        val witnessValue: Long?,
    )

    private fun builtInput(data: FuzzedDataProvider) = BuiltInput(
        internalKey = when (data.consumeInt(0, 2)) {
            0 -> xOnlyPubKey
            1 -> otherKey.pubKey
            else -> null
        },
        keySigned = data.consumeInt(0, 3) == 0,
        sighashType = when (data.consumeInt(0, 2)) {
            0 -> null
            1 -> data.pickValue(SIGHASH_TYPES)
            else -> data.consumeInt(0, 255)
        },
        witnessValue = if (data.consumeInt(0, 4) == 0) null else data.consumeLong(0, 2_100_000_000_000_000L),
    )

    private fun scriptPubKey(choice: Int): ByteArray = when (choice) {
        0 -> TaprootAddress.outputKeyToScriptPubKey(TaprootAddress.tweakOutputKey(xOnlyPubKey))
        1 -> TaprootAddress.outputKeyToScriptPubKey(TaprootAddress.tweakOutputKey(otherKey.pubKey))
        else -> Hex.decode("0014751e76e8199196d454941c45d1b3a323f1433bd6")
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
        }
    }

    private companion object {
        const val BECH32_CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
        val HRPS = arrayOf("bc", "tb", "bcrt")
        val SIGHASH_TYPES = listOf(
            TaprootSigHash.SIGHASH_DEFAULT,
            TaprootSigHash.SIGHASH_ALL,
            TaprootSigHash.SIGHASH_NONE,
            TaprootSigHash.SIGHASH_SINGLE,
            TaprootSigHash.SIGHASH_ALL or TaprootSigHash.SIGHASH_ANYONECANPAY,
            TaprootSigHash.SIGHASH_NONE or TaprootSigHash.SIGHASH_ANYONECANPAY,
            TaprootSigHash.SIGHASH_SINGLE or TaprootSigHash.SIGHASH_ANYONECANPAY,
        )
    }
}
