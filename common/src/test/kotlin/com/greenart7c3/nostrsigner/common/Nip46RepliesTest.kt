package com.greenart7c3.nostrsigner.common

import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.OptimizedJsonMapper
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.nip46RemoteSigner.NostrConnectEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Nip46RepliesTest {
    private val connection = KeyPair()
    private val client = NostrSignerInternal(KeyPair())
    private val key = ConnectionReplyKey(connection.privKey!!.toHexKey())
    private val response = BunkerResponse("req-1", "secret plaintext", null)

    private fun decrypted(event: Event, encryptionType: EncryptionType): BunkerResponse = runBlocking {
        val plain = if (encryptionType == EncryptionType.NIP44) client.nip44Decrypt(event.content, event.pubKey) else client.nip04Decrypt(event.content, event.pubKey)
        OptimizedJsonMapper.fromJsonTo<BunkerResponse>(plain)
    }

    @Test
    fun `a reply is a signed kind-24133 event to the client, from the connection key`() = runBlocking {
        val event = nip46ReplyEvent(response, client.pubKey, EncryptionType.NIP44, key)

        assertEquals(NostrConnectEvent.KIND, event.kind)
        assertEquals(connection.pubKey.toHexKey(), event.pubKey)
        assertEquals(listOf("p", client.pubKey), event.tags.single().toList())
        assertTrue(event.verify())
    }

    @Test
    fun `a reply is encrypted the way the request came in`() = runBlocking {
        for (type in listOf(EncryptionType.NIP44, EncryptionType.NIP04)) {
            val event = nip46ReplyEvent(response, client.pubKey, type, key)
            assertFalse(event.content.contains("secret plaintext"))
            val back = decrypted(event, type)
            assertEquals("req-1", back.id)
            assertEquals("secret plaintext", back.result)
        }
    }

    @Test
    fun `each try publishes a freshly built reply until one is accepted, as a relay that refused one event may take the next`() = runBlocking {
        val tried = mutableListOf<Event>()
        val published = publishNip46Reply(response, client.pubKey, EncryptionType.NIP44, key, attempts = 3) { event ->
            tried += event
            tried.size == 2
        }

        assertTrue(published)
        assertEquals(2, tried.size)
        assertEquals(2, tried.map { it.id }.toSet().size)
    }

    @Test
    fun `a reply no relay accepts is reported after the last try`() = runBlocking {
        var tries = 0
        assertFalse(
            publishNip46Reply(response, client.pubKey, EncryptionType.NIP44, key, attempts = UNVERIFIED_REPLY_ATTEMPTS) {
                tries++
                false
            },
        )
        assertEquals(UNVERIFIED_REPLY_ATTEMPTS, tries)
    }

    @Test
    fun `the log line carries the id and error, never the result`() {
        assertEquals("id=req-1 ok", nip46ReplyLog(response))
        assertEquals("id=req-2 error=user rejected", nip46ReplyLog(BunkerResponse("req-2", "", "user rejected")))
    }

    @Test
    fun `byte-array key decrypts, replies, copies input bytes, and wipes its private key`() = runBlocking {
        val raw = connection.privKey!!.copyOf()
        val replyKey = ConnectionReplyKey(raw)
        raw.fill(0)

        val cipherText = client.nip44Encrypt("hello locked bunker", connection.pubKey.toHexKey())
        assertEquals("hello locked bunker", replyKey.decrypt(cipherText, client.pubKey))

        val event = nip46ReplyEvent(response, client.pubKey, EncryptionType.NIP44, replyKey)
        assertTrue(event.verify())
        assertEquals("req-1", decrypted(event, EncryptionType.NIP44).id)

        replyKey.wipe()
        assertTrue(runCatching { nip46ReplyEvent(response, client.pubKey, EncryptionType.NIP44, replyKey) }.isFailure)
    }

    @Test
    fun `selectNip46ReplyTargets confirms on remote relays when request arrived over remote or without incoming relay`() {
        val local = RelayUrlNormalizer.normalizeOrNull("ws://127.0.0.1:7777/")!!
        val remoteA = RelayUrlNormalizer.normalizeOrNull("wss://relay-a.example.com/")!!
        val remoteB = RelayUrlNormalizer.normalizeOrNull("wss://relay-b.example.com/")!!
        val all = setOf(local, remoteA, remoteB)
        val isLocal: (NormalizedRelayUrl) -> Boolean = { it == local }

        val fromRemote = selectNip46ReplyTargets(all, isDead = { false }, isLocal = isLocal, incomingRelay = remoteA)
        assertEquals(setOf(remoteA, remoteB), fromRemote.confirmRelays)
        assertEquals(setOf(local), fromRemote.bestEffortRelays)

        val fromNostrConnect = selectNip46ReplyTargets(all, isDead = { false }, isLocal = isLocal, incomingRelay = null)
        assertEquals(setOf(remoteA, remoteB), fromNostrConnect.confirmRelays)
        assertEquals(setOf(local), fromNostrConnect.bestEffortRelays)
    }

    @Test
    fun `selectNip46ReplyTargets confirms on local relay when request arrived over local relay`() {
        val local = RelayUrlNormalizer.normalizeOrNull("ws://127.0.0.1:7777/")!!
        val remote = RelayUrlNormalizer.normalizeOrNull("wss://relay-a.example.com/")!!
        val all = setOf(local, remote)

        val targets = selectNip46ReplyTargets(all, isDead = { false }, isLocal = { it == local }, incomingRelay = local)
        assertEquals(setOf(local), targets.confirmRelays)
        assertEquals(setOf(remote), targets.bestEffortRelays)
    }

    @Test
    fun `selectNip46ReplyTargets keeps remote confirmation even when all remote relays are marked dead`() {
        val local = RelayUrlNormalizer.normalizeOrNull("ws://127.0.0.1:7777/")!!
        val remoteA = RelayUrlNormalizer.normalizeOrNull("wss://relay-a.example.com/")!!
        val remoteB = RelayUrlNormalizer.normalizeOrNull("wss://relay-b.example.com/")!!
        val all = setOf(local, remoteA, remoteB)

        val allRemotesDead = selectNip46ReplyTargets(
            relays = all,
            isDead = { it != local },
            isLocal = { it == local },
            incomingRelay = remoteA,
        )
        assertEquals(setOf(remoteA, remoteB), allRemotesDead.confirmRelays)
        assertEquals(setOf(local), allRemotesDead.bestEffortRelays)

        val oneRemoteDead = selectNip46ReplyTargets(
            relays = all,
            isDead = { it == remoteA },
            isLocal = { it == local },
            incomingRelay = remoteB,
        )
        assertEquals(setOf(remoteB), oneRemoteDead.confirmRelays)
        assertEquals(setOf(local), oneRemoteDead.bestEffortRelays)
    }

    @Test
    fun `selectNip46ReplyTargets handles local-only, remote-only, and empty relay sets`() {
        val local = RelayUrlNormalizer.normalizeOrNull("ws://127.0.0.1:7777/")!!
        val remote = RelayUrlNormalizer.normalizeOrNull("wss://relay-a.example.com/")!!
        val isLocal: (NormalizedRelayUrl) -> Boolean = { it == local }

        val localOnly = selectNip46ReplyTargets(setOf(local), isDead = { false }, isLocal = isLocal)
        assertEquals(setOf(local), localOnly.confirmRelays)
        assertTrue(localOnly.bestEffortRelays.isEmpty())

        val remoteOnly = selectNip46ReplyTargets(setOf(remote), isDead = { true }, isLocal = isLocal)
        assertEquals(setOf(remote), remoteOnly.confirmRelays)
        assertTrue(remoteOnly.bestEffortRelays.isEmpty())

        val empty = selectNip46ReplyTargets(emptySet(), isDead = { false }, isLocal = isLocal)
        assertTrue(empty.confirmRelays.isEmpty())
        assertTrue(empty.bestEffortRelays.isEmpty())
    }
}
