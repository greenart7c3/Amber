package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.DeleteAfterType
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.approveNow
import com.greenart7c3.nostrsigner.desktop.core.createBunkerConnection
import com.greenart7c3.nostrsigner.desktop.ui.RequestChoices
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BunkerConnectDeleteAfterTest {
    @get:Rule
    @Suppress("unused")
    val cleanup = DesktopSingletonCleanupRule()

    private val relay = RelayUrlNormalizer.normalizeOrNull("wss://relay.invalid/")!!
    private val background = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @After
    fun tearDown() {
        background.cancel()
        RequestChoices.connectChoices.value = emptyMap()
    }

    private data class QueuedBunkerConnect(
        val npub: String,
        val secret: String,
        val clientHex: String,
        val card: PendingBunkerRequest,
    )

    private suspend fun queueBunkerConnect(name: String, deleteAfter: Long): QueuedBunkerConnect {
        val account = AccountManager.addAccount(KeyPair(), name = name, signPolicy = 1)
        val uri = AmberDesktop.engine.createBunkerConnection(account, name, listOf(relay), deleteAfter = deleteAfter)
        val connectionHex = uri.substringAfter("bunker://").substringBefore("?")
        val secret = uri.substringAfter("secret=")

        val clientKp = KeyPair()
        val clientHex = clientKp.pubKey.toHexKey()
        val clientSigner = NostrSignerInternal(clientKp)
        val json = """{"id":"c-$name","method":"connect","params":["$connectionHex","$secret"]}"""
        val encrypted = clientSigner.nip44Encrypt(json, connectionHex)
        val event: Event = clientSigner.signerSync.sign(TimeUtils.now(), 24133, arrayOf(arrayOf("p", connectionHex)), encrypted)
        background.launch { AmberDesktop.engine.consume(event, relay) }

        val card = withTimeout(20.seconds) {
            while (AmberDesktop.engine.pending.value.none { it.localKey == clientHex && it.type == SignerType.CONNECT }) {
                delay(50.milliseconds)
            }
            AmberDesktop.engine.pending.value.first { it.localKey == clientHex && it.type == SignerType.CONNECT }
        }
        return QueuedBunkerConnect(account.npub, secret, clientHex, card)
    }

    @Test
    fun bunkerConnectPreservesPreconfiguredDeleteAfterByDefault(): Unit = runBlocking {
        withReplyPublishResult(delivered = true) {
            val configuredExpiry = DeleteAfterType.ONE_HOUR.deleteAt()
            val queued = queueBunkerConnect("keep-expiry", configuredExpiry)

            assertEquals(configuredExpiry, queued.card.existingDeleteAfter)
            assertNull(RequestChoices.connectChoiceFor(queued.card).deleteAfter)

            RequestChoices.approve(queued.card)
            val connected = withTimeout(10.seconds) {
                while (AmberDesktop.store(queued.npub).lookup.getByKey(queued.clientHex)?.app?.isConnected != true) {
                    delay(50.milliseconds)
                }
                AmberDesktop.store(queued.npub).lookup.getByKey(queued.clientHex)!!
            }
            assertEquals(configuredExpiry, connected.app.deleteAfter)
        }
    }

    @Test
    fun bunkerConnectAllowsExplicitOverrideToNeverOrNewDuration(): Unit = runBlocking {
        withReplyPublishResult(delivered = true) {
            val configuredExpiry = DeleteAfterType.FIVE_MINUTES.deleteAt()
            val clearQueued = queueBunkerConnect("clear-expiry", configuredExpiry)
            val clearChoice = RequestChoices.connectChoiceFor(clearQueued.card).copy(deleteAfter = DeleteAfterType.NEVER)
            RequestChoices.setConnectChoice(clearQueued.card.queueKey, clearChoice)
            RequestChoices.approve(clearQueued.card)
            val cleared = withTimeout(10.seconds) {
                while (AmberDesktop.store(clearQueued.npub).lookup.getByKey(clearQueued.clientHex)?.app?.isConnected != true) {
                    delay(50.milliseconds)
                }
                AmberDesktop.store(clearQueued.npub).lookup.getByKey(clearQueued.clientHex)!!
            }
            assertEquals(0L, cleared.app.deleteAfter)

            val extendQueued = queueBunkerConnect("extend-expiry", configuredExpiry)
            val extendChoice = RequestChoices.connectChoiceFor(extendQueued.card).copy(deleteAfter = DeleteAfterType.ONE_DAY)
            RequestChoices.setConnectChoice(extendQueued.card.queueKey, extendChoice)
            val beforeApprove = TimeUtils.now()
            RequestChoices.approve(extendQueued.card)
            val extended = withTimeout(10.seconds) {
                while (AmberDesktop.store(extendQueued.npub).lookup.getByKey(extendQueued.clientHex)?.app?.isConnected != true) {
                    delay(50.milliseconds)
                }
                AmberDesktop.store(extendQueued.npub).lookup.getByKey(extendQueued.clientHex)!!
            }
            assertTrue(extended.app.deleteAfter >= beforeApprove + 86400 - 5)
            assertTrue(extended.app.deleteAfter > configuredExpiry)
        }
    }

    @Test
    fun bunkerConnectCreatedWithNeverDefaultsChoiceToNever(): Unit = runBlocking {
        val queued = queueBunkerConnect("never-expiry", deleteAfter = 0L)
        assertEquals(0L, queued.card.existingDeleteAfter)
        assertEquals(DeleteAfterType.NEVER, RequestChoices.connectChoiceFor(queued.card).deleteAfter)
    }

    @Test
    fun failedBunkerConnectReplyRevertsPlaceholderWithOriginalDeleteAfter(): Unit = runBlocking {
        withReplyPublishResult(delivered = false) {
            val configuredExpiry = DeleteAfterType.ONE_HOUR.deleteAt()
            val queued = queueBunkerConnect("revert-expiry", configuredExpiry)

            AmberDesktop.engine.approveNow(queued.card, RememberType.ALWAYS)

            val restored = AmberDesktop.store(queued.npub).lookup.getByKey(queued.secret)
            assertNotNull(restored)
            assertFalse(restored!!.app.isConnected)
            assertEquals(configuredExpiry, restored.app.deleteAfter)
        }
    }
}
