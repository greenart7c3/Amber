package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.Nip01Crypto

fun generateBunkerPrivKey(): String = Nip01Crypto.privKeyCreate().toHexKey()

fun localPubKeyFromPrivKey(privKeyHex: String): String = try {
    KeyPair(privKey = privKeyHex.hexToByteArray()).pubKey.toHexKey()
} catch (_: Exception) {
    ""
}
