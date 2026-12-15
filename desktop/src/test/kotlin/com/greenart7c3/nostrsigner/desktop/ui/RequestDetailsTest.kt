package com.greenart7c3.nostrsigner.desktop.ui

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.EncryptedContent
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.openSealForPreview
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.BitcoinTransaction
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.OutPoint
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.Psbt
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.TxIn
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.TxOut
import com.vitorpamplona.quartz.nipBCOnchainZaps.psbt.setInputWitnessUtxo
import com.vitorpamplona.quartz.nipBCOnchainZaps.taproot.TaprootAddress
import com.vitorpamplona.quartz.utils.Hex
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class RequestDetailsTest {
    companion object {
        private lateinit var account: DesktopAccount

        @JvmStatic
        @BeforeClass
        fun setUp() {
            val tmp = File.createTempFile("amber-details", "").apply {
                delete()
                mkdirs()
                deleteOnExit()
            }
            System.setProperty("user.home", tmp.absolutePath)
            account = runBlocking { AccountManager.addAccount(KeyPair()) }
        }
    }

    @Before
    fun reset() {
        AmberDesktop.engine.pending.value = emptyList()
        UiState.selectedRequestId.value = null
        UiState.detailsRequestId.value = null
    }

    private fun req(
        type: SignerType,
        preview: String = "",
        result: String = "",
        sealPreview: String = "",
        id: String = type.name,
    ) = PendingBunkerRequest(
        request = BunkerRequest(id, type.name.lowercase(), arrayOf()),
        type = type,
        account = account,
        localKey = "k$id",
        relays = emptyList(),
        preview = preview,
        result = result,
        sealPreview = sealPreview,
        encryptedContent = EncryptedContent.classify(preview),
    )

    private val note = """{"kind":1,"content":"gm nostr","tags":[["t","amber"],["p","abc"]],"created_at":1700000000}"""

    @Test
    fun signEventShowsTheContentAndDetailsTheSignedEvent() {
        val signed = """{"id":"00","pubkey":"${account.hexKey}","created_at":1700000000,"kind":1,"tags":[["t","amber"]],"content":"gm nostr","sig":"00"}"""
        val details = RequestDetails.of(req(SignerType.SIGN_EVENT, preview = note, result = signed))
        assertTrue(details is RequestDetails.OfEvent)
        assertEquals("gm nostr", details!!.summary())
        val event = (details as RequestDetails.OfEvent).event
        assertEquals(account.hexKey, event.pubKey)
        assertEquals(1700000000L, event.createdAt)
        assertEquals(listOf(listOf("t", "amber")), event.tags)
    }

    @Test
    fun authEventsSummarizeTheRelay() {
        val auth = """{"kind":22242,"content":"","tags":[["relay","wss://relay.example"],["challenge","x"]],"created_at":1700000000}"""
        assertEquals("wss://relay.example", RequestDetails.of(req(SignerType.SIGN_EVENT, preview = auth))!!.summary())
    }

    @Test
    fun encryptedPayloadsAreShownByWhatTheyHold() {
        val event = RequestDetails.of(req(SignerType.NIP44_DECRYPT, preview = note))
        assertTrue(event is RequestDetails.OfEvent)
        assertEquals("gm nostr", event!!.summary())

        val tags = RequestDetails.of(req(SignerType.NIP04_ENCRYPT, preview = """[["p","abc"],["e","def"]]"""))
        assertTrue(tags is RequestDetails.OfTags)
        assertEquals("""["p", "abc"], ["e", "def"]""", tags!!.summary())

        val text = RequestDetails.of(req(SignerType.NIP44_V3_ENCRYPT, preview = "hello"))
        assertEquals(RequestDetails.OfText("hello"), text)
    }

    @Test
    fun requestsWithoutContentHaveNoDetails() {
        assertNull(RequestDetails.of(req(SignerType.CONNECT)))
        assertNull(RequestDetails.of(req(SignerType.GET_PUBLIC_KEY, preview = account.npub)))
    }

    @Test
    fun detailsShortcutOpensOnlyForRequestsWithDetails() {
        val connect = req(SignerType.CONNECT)
        val sign = req(SignerType.SIGN_EVENT, preview = note)
        AmberDesktop.engine.pending.value = listOf(connect)
        UiState.selectedRequestId.value = connect.queueKey
        assertFalse("a connect has no details", RequestKeyboard.showSelectedDetails())
        assertNull(UiState.detailsRequestId.value)

        AmberDesktop.engine.pending.value = listOf(connect, sign)
        assertFalse("the sign request waits behind the connect", RequestKeyboard.showSelectedDetails())

        AmberDesktop.engine.pending.value = listOf(sign)
        UiState.selectedRequestId.value = sign.queueKey
        assertTrue(RequestKeyboard.showSelectedDetails())
        assertEquals(sign.queueKey, UiState.detailsRequestId.value)

        UiState.pruneRequestState(emptyList())
        assertNull("a request answered elsewhere closes its dialog", UiState.detailsRequestId.value)
    }

    private fun taprootScript(xOnly: ByteArray) = TaprootAddress.outputKeyToScriptPubKey(TaprootAddress.tweakOutputKey(xOnly))

    @Test
    fun signPsbtShowsWhatTheTransactionPays() {
        val tx = BitcoinTransaction(
            version = 2,
            inputs = listOf(TxIn(OutPoint("11".repeat(32), 0))),
            outputs = listOf(TxOut(60_000, taprootScript(KeyPair().pubKey)), TxOut(39_000, taprootScript(Hex.decode(account.hexKey)))),
            lockTime = 0,
        )
        val psbt = Psbt.fromUnsignedTx(tx).apply { setInputWitnessUtxo(0, TxOut(100_000, taprootScript(Hex.decode(account.hexKey)))) }.toHex()

        val details = RequestDetails.of(req(SignerType.SIGN_PSBT, preview = psbt))

        assertTrue(details is RequestDetails.OfPsbt)
        assertEquals("Sending: 60000 sats · Change: 39000 sats · Fee: 1000 sats", details!!.summary())
    }

    @Test
    fun anUndecodablePsbtSaysSo() {
        val details = RequestDetails.of(req(SignerType.SIGN_PSBT, preview = "not a psbt"))

        assertTrue(details!!.summary().startsWith("Could not decode PSBT"))
    }

    @Test
    fun aSealShowsTheEventItHolds() {
        val rumor = """{"kind":14,"content":"secret dm","tags":[["p","abc"]],"created_at":1700000001}"""
        val seal = runBlocking {
            """{"kind":13,"content":"${account.nip44Encrypt(rumor, account.hexKey)}","tags":[],"created_at":1700000000}"""
        }
        val opened = runBlocking { openSealForPreview(seal, account) }
        assertEquals(rumor, opened)

        val details = RequestDetails.of(req(SignerType.NIP44_ENCRYPT, preview = seal, sealPreview = opened))
        assertEquals(14, (details as RequestDetails.OfEvent).event.kind)
        assertEquals("secret dm", details.summary())
    }

    @Test
    fun aSealThatDoesNotOpenShowsTheSealItself() {
        val seal = """{"kind":13,"content":"not a ciphertext","tags":[],"created_at":1700000000}"""
        val opened = runBlocking { openSealForPreview(seal, account) }
        assertEquals("not a ciphertext", opened)

        val details = RequestDetails.of(req(SignerType.NIP04_DECRYPT, preview = seal, sealPreview = opened))
        assertEquals(13, (details as RequestDetails.OfEvent).event.kind)
    }

    @Test
    fun onlyASealIsOpened() {
        assertEquals("", runBlocking { openSealForPreview(note, account) })
        assertEquals("", runBlocking { openSealForPreview("plain text", account) })
    }

    @Test
    fun anUnnamedKindUsesItsAltTag() {
        val unnamed = DetailEvent(kind = 39999, pubKey = "", createdAt = 0, content = "", tags = listOf(listOf("alt", "A custom thing")))
        assertEquals("A custom thing", unnamed.kindName())
        val named = DetailEvent(kind = 1, pubKey = "", createdAt = 0, content = "", tags = listOf(listOf("alt", "ignored")))
        assertFalse(named.kindName() == "ignored")
    }

    @Test
    fun eventSummaryPrefersAltAndFallsBackToIdentifyingTags() {
        val reaction = """{"kind":7,"content":"+","tags":[["k","30617"],["alt","Star repository amber"]],"created_at":1700000000}"""
        assertEquals("Star repository amber", RequestDetails.of(req(SignerType.SIGN_EVENT, preview = reaction))!!.summary())

        val repoState = """{"kind":30618,"content":"","tags":[["d","amber"]],"created_at":1700000000}"""
        assertEquals("amber", RequestDetails.of(req(SignerType.SIGN_EVENT, preview = repoState))!!.summary())
    }
}
