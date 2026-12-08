package com.greenart7c3.nostrsigner

import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountTest {
    private val localPub = "11".repeat(32)
    private val remotePub = "ab".repeat(32)

    private fun buildAccount(signPolicy: Int, proxy: ProxyAccountMetadata?): Account = Account(
        signer = NostrSignerInternal(KeyPair(pubKey = localPub.hexToByteArray())),
        name = MutableStateFlow("test"),
        picture = MutableStateFlow(""),
        signPolicy = signPolicy,
        didBackup = true,
        scope = CoroutineScope(Dispatchers.Unconfined),
        keyAccessCheck = {},
        proxy = proxy,
    )

    @Test
    fun `proxy account forces signPolicy 2 and exposes remote pubkey`() {
        val account = buildAccount(
            signPolicy = 1,
            proxy = ProxyAccountMetadata(
                remotePubkey = remotePub,
                relays = emptyList(),
                bunkerName = "bunker",
            ),
        )

        assertTrue(account.isProxy)
        assertEquals(2, account.signPolicy)
        assertEquals(remotePub, account.hexKey)
        assertEquals(remotePub.hexToByteArray().toNpub(), account.npub)

        account.signPolicy = 0
        assertEquals(2, account.signPolicy)
    }

    @Test
    fun `regular account keeps its signPolicy and local pubkey`() {
        val account = buildAccount(signPolicy = 1, proxy = null)

        assertFalse(account.isProxy)
        assertEquals(1, account.signPolicy)
        assertEquals(localPub, account.hexKey)
    }
}
