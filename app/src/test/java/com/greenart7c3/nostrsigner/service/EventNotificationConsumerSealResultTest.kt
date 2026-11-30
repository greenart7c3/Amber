package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * NIP-46 counterpart of IntentUtilsSealResultTest: a kind-13 seal wrapping data
 * the account encrypted to itself must not turn an encrypt or decrypt request
 * into a disclosure of that self-encrypted plaintext.
 */
class EventNotificationConsumerSealResultTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val signer = NostrSignerInternal(KeyPair())
    private val account = Account(
        signer = signer,
        name = MutableStateFlow(""),
        picture = MutableStateFlow(""),
        signPolicy = 0,
        didBackup = false,
        scope = scope,
        keyAccessCheck = {},
    )
    private val peer = NostrSignerInternal(KeyPair())
    private val peerHex = peer.keyPair.pubKey.toHexKey()
    private val privateTags = """[["word","private-bookmark"]]"""

    @After
    fun tearDown() {
        scope.cancel()
    }

    private suspend fun encryptedDataKind(method: String, params: List<String>): EncryptedDataKind {
        val wire = JsonObject(mapOf("id" to JsonPrimitive("req"), "method" to JsonPrimitive(method), "params" to JsonArray(params.map(::JsonPrimitive)))).toString()
        val request = OptimizedJsonMapper.fromJsonTo<BunkerRequest>(wire)
        return bunkerEncryptedDataKind(request, account) { }!!
    }

    private suspend fun sealOfPrivateTags(): String = """{"kind":13,"content":"${account.crypto.nip44Encrypt(privateTags, account.hexKey)}","tags":[],"created_at":1,"pubkey":"${account.hexKey}"}"""

    @Test
    fun `encrypt of a seal wrapping self-encrypted tags returns ciphertext`() = runBlocking {
        val seal = sealOfPrivateTags()
        for (method in listOf("nip44_encrypt", "nip04_encrypt")) {
            val kind = encryptedDataKind(method, listOf(peerHex, seal))
            assertEquals(method, seal, peer.decrypt(kind.result, account.hexKey))
        }
    }

    @Test
    fun `decrypt of a seal wrapping self-encrypted tags returns the seal, not its contents`() = runBlocking {
        val seal = sealOfPrivateTags()
        val ciphertexts = mapOf(
            "nip44_decrypt" to peer.nip44Encrypt(seal, account.hexKey),
            "nip04_decrypt" to peer.nip04Encrypt(seal, account.hexKey),
        )
        for ((method, ciphertext) in ciphertexts) {
            val kind = encryptedDataKind(method, listOf(peerHex, ciphertext))
            assertEquals(method, seal, kind.result)
        }
    }
}
