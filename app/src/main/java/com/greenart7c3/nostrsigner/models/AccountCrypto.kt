package com.greenart7c3.nostrsigner.models

import com.greenart7c3.nostrsigner.common.nip44v3.Nip44v3
import com.greenart7c3.nostrsigner.service.RemoteBunkerClient
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray

class AccountCrypto internal constructor(
    private val account: Account,
) {
    suspend fun nip44Encrypt(plainText: String, toPublicKey: String): String {
        account.requirePrivateKeyAccess()
        if (account.isProxy) return RemoteBunkerClient.remoteEncrypt(account, plainText, toPublicKey, useNip44 = true)
        return account.signer.nip44Encrypt(plainText, toPublicKey)
    }

    suspend fun nip04Encrypt(plainText: String, toPublicKey: String): String {
        account.requirePrivateKeyAccess()
        if (account.isProxy) return RemoteBunkerClient.remoteEncrypt(account, plainText, toPublicKey, useNip44 = false)
        return account.signer.nip04Encrypt(plainText, toPublicKey)
    }

    suspend fun nip44Decrypt(cipherText: String, fromPublicKey: String): String {
        account.requirePrivateKeyAccess()
        if (account.isProxy) return RemoteBunkerClient.remoteDecrypt(account, cipherText, fromPublicKey, useNip44 = true)
        return account.signer.nip44Decrypt(cipherText, fromPublicKey)
    }

    suspend fun nip04Decrypt(cipherText: String, fromPublicKey: String): String {
        account.requirePrivateKeyAccess()
        if (account.isProxy) return RemoteBunkerClient.remoteDecrypt(account, cipherText, fromPublicKey, useNip44 = false)
        return account.signer.nip04Decrypt(cipherText, fromPublicKey)
    }

    fun nip44v3Encrypt(plainText: ByteArray, toPublicKey: String, kind: Int, scope: String): String {
        account.requirePrivateKeyAccess()
        check(!account.isProxy) { "Bunker proxy accounts cannot perform NIP-44v3 encryption locally" }
        return Nip44v3.encrypt(plainText, account.signer.keyPair.privKey!!, toPublicKey.hexToByteArray(), kind, scope)
    }

    fun nip44v3Decrypt(cipherText: String, fromPublicKey: String, kind: Int, scope: String): ByteArray {
        account.requirePrivateKeyAccess()
        check(!account.isProxy) { "Bunker proxy accounts cannot perform NIP-44v3 decryption locally" }
        return Nip44v3.decrypt(cipherText, account.signer.keyPair.privKey!!, fromPublicKey.hexToByteArray(), kind, scope)
    }

    suspend fun decrypt(encryptedContent: String, fromPublicKey: String): String {
        account.requirePrivateKeyAccess()
        if (account.isProxy) return RemoteBunkerClient.remoteDecryptAuto(account, encryptedContent, fromPublicKey)
        return account.signer.decrypt(encryptedContent, fromPublicKey)
    }
}
