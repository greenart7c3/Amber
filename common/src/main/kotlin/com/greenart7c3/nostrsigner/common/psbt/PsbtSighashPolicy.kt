package com.greenart7c3.nostrsigner.common.psbt

import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.Psbt
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.TaprootSigHash
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.inputSighashType
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.inputTapInternalKey
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.inputTapKeySig

object PsbtSighashPolicy {
    fun requireCommitsToAllOutputs(psbtHex: String, xOnlyPubKey: ByteArray) {
        require(psbtHex.length % 2 == 0 && psbtHex.all(::isAsciiHexDigit)) { "Invalid PSBT hex" }
        val psbt = Psbt.parse(psbtHex)
        for (index in psbt.unsignedTx.inputs.indices) {
            val internalKey = psbt.inputTapInternalKey(index) ?: continue
            if (!internalKey.contentEquals(xOnlyPubKey) || psbt.inputTapKeySig(index) != null) continue
            val sighashType = psbt.inputSighashType(index) ?: continue
            require(sighashType == TaprootSigHash.SIGHASH_DEFAULT || sighashType == TaprootSigHash.SIGHASH_ALL) {
                "Refusing to sign: input $index requests sighash type 0x%02x, which does not commit to all outputs".format(sighashType)
            }
        }
    }

    private fun isAsciiHexDigit(c: Char): Boolean = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
}
