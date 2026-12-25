package com.greenart7c3.nostrsigner.desktop

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AppRecord
import com.greenart7c3.nostrsigner.desktop.core.AppWithPermissions
import com.greenart7c3.nostrsigner.desktop.core.DeleteAfterType
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.DesktopMasterKey
import com.greenart7c3.nostrsigner.desktop.core.EncryptionScope
import com.greenart7c3.nostrsigner.desktop.core.OsCredentialStore
import com.greenart7c3.nostrsigner.desktop.core.PasswordStore
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.pruneExpired
import com.greenart7c3.nostrsigner.desktop.ui.BatchDecisions
import com.greenart7c3.nostrsigner.desktop.ui.RequestChoices
import com.greenart7c3.nostrsigner.desktop.ui.RequestKeyboard
import com.greenart7c3.nostrsigner.desktop.ui.UiState
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequest
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test

private class UiStateMemoryPasswordStore : PasswordStore {
    private var value: String? = null
    override val description: String = "ui-state test store"

    override fun load(): String? = value

    override fun store(secret: String): Boolean {
        value = secret
        return true
    }

    override fun delete() {
        value = null
    }
}

class UiStateTest {
    @get:Rule
    val cleanup = DesktopSingletonCleanupRule()

    companion object {
        private val masterKeyStore = UiStateMemoryPasswordStore()

        @JvmStatic
        @BeforeClass
        fun isolateDataDir() {
            val tmp = File.createTempFile("amber-uistate", "").apply {
                delete()
                mkdirs()
                deleteOnExit()
            }
            System.setProperty("user.home", tmp.absolutePath)
            DesktopMasterKey.osCredentialStoreFactory = { masterKeyStore }
        }

        @JvmStatic
        @AfterClass
        fun restoreDefaults() {
            DesktopMasterKey.osCredentialStoreFactory = ::OsCredentialStore
        }
    }

    @Before
    fun reset() {
        AmberDesktop.engine.pending.value = emptyList()
        UiState.selectedRequestId.value = null
        RequestChoices.rememberChoices.value = emptyMap()
        RequestChoices.scopeChoices.value = emptyMap()
        BatchDecisions.batchApproved.value = emptyMap()
        BatchDecisions.autoDeniedKeys.value = emptySet()
    }

    @Test
    fun scopeShortcutTogglesEncryptionScope() = runBlocking {
        val account = com.greenart7c3.nostrsigner.desktop.core.AccountManager.addAccount(
            com.vitorpamplona.quartz.nip01Core.crypto.KeyPair(),
        )
        fun req(id: String, type: SignerType) = PendingBunkerRequest(
            request = BunkerRequest(id, type.name.lowercase(), arrayOf()),
            type = type,
            account = account,
            localKey = "k$id",
            relays = emptyList(),
        )
        val v2 = req("v2", SignerType.NIP44_DECRYPT)
        val v3 = req("v3", SignerType.NIP44_V3_ENCRYPT)
        val sign = req("sign", SignerType.SIGN_EVENT)
        AmberDesktop.engine.pending.value = listOf(v2, v3, sign)

        assertEquals("NIP-04 and NIP-44 default to all methods, as on Android", EncryptionScope.ALL, RequestChoices.scopeChoiceFor(v2))
        assertEquals("NIP-44 v3 defaults to this kind only, as on Android", EncryptionScope.SPECIFIC, RequestChoices.scopeChoiceFor(v3))

        UiState.selectedRequestId.value = v2.queueKey
        assertTrue(RequestKeyboard.toggleSelectedScope())
        assertEquals(EncryptionScope.SPECIFIC, RequestChoices.scopeChoiceFor(v2))
        assertTrue(RequestKeyboard.toggleSelectedScope())
        assertEquals(EncryptionScope.ALL, RequestChoices.scopeChoiceFor(v2))

        UiState.selectedRequestId.value = v3.queueKey
        assertTrue(RequestKeyboard.toggleSelectedScope())
        assertEquals(EncryptionScope.ALL, RequestChoices.scopeChoiceFor(v3))

        UiState.selectedRequestId.value = sign.queueKey
        assertFalse("the scope key leaves a request that is not encrypt or decrypt alone", RequestKeyboard.toggleSelectedScope())
    }

    @Test
    fun pruneExpiredDropsOnlyStaleRequests() = runBlocking {
        val account = com.greenart7c3.nostrsigner.desktop.core.AccountManager.addAccount(
            com.vitorpamplona.quartz.nip01Core.crypto.KeyPair(),
        )
        fun req(id: String, expiresAt: Long?) = PendingBunkerRequest(
            request = BunkerRequest(id, "sign_event", arrayOf()),
            type = SignerType.SIGN_EVENT,
            account = account,
            localKey = "k$id",
            relays = emptyList(),
            expiresAt = expiresAt,
        )
        AmberDesktop.engine.pending.value = listOf(req("stale", 100), req("fresh", 200), req("uri", null))

        AmberDesktop.engine.pruneExpired(now = 150)

        assertEquals(
            "the expired relay request goes, the unexpired and the never-expiring nostrconnect one stay",
            listOf("fresh", "uri"),
            AmberDesktop.engine.pending.value.map { it.request.id },
        )
    }

    @Test
    fun upDownSelectionClampsAtEnds() = runBlocking {
        val account = com.greenart7c3.nostrsigner.desktop.core.AccountManager.addAccount(
            com.vitorpamplona.quartz.nip01Core.crypto.KeyPair(),
        )
        val reqs = listOf("a", "b", "c").map {
            PendingBunkerRequest(
                request = BunkerRequest(it, "sign_event", arrayOf()),
                type = SignerType.SIGN_EVENT,
                account = account,
                localKey = "k$it",
                relays = emptyList(),
            )
        }
        AmberDesktop.engine.pending.value = reqs
        UiState.selectedRequestId.value = reqs[0].queueKey

        UiState.moveRequestSelection(1)
        assertEquals(reqs[1].queueKey, UiState.selectedRequestId.value)
        UiState.moveRequestSelection(1)
        assertEquals(reqs[2].queueKey, UiState.selectedRequestId.value)
        UiState.moveRequestSelection(1)
        assertEquals("clamps at the last item", reqs[2].queueKey, UiState.selectedRequestId.value)
        UiState.moveRequestSelection(-5)
        assertEquals("clamps at the first item", reqs[0].queueKey, UiState.selectedRequestId.value)
    }

    @Test
    fun rememberChoiceCyclesAndWrapsForNonConnect() = runBlocking {
        val account = com.greenart7c3.nostrsigner.desktop.core.AccountManager.addAccount(
            com.vitorpamplona.quartz.nip01Core.crypto.KeyPair(),
        )
        val req = PendingBunkerRequest(
            request = BunkerRequest("x", "sign_event", arrayOf()),
            type = SignerType.SIGN_EVENT,
            account = account,
            localKey = "kx",
            relays = emptyList(),
        )
        AmberDesktop.engine.pending.value = listOf(req)
        UiState.selectedRequestId.value = req.queueKey

        assertEquals(RememberType.NEVER, RequestChoices.rememberChoiceFor(req.queueKey))
        RequestKeyboard.cycleRememberChoice(1)
        assertEquals(RememberType.FIVE_MINUTES, RequestChoices.rememberChoiceFor(req.queueKey))
        RequestChoices.setRememberChoice(req.queueKey, RememberType.NEVER)
        RequestKeyboard.cycleRememberChoice(-1)
        assertEquals("wraps backwards from the first entry to the last", RememberType.ALWAYS, RequestChoices.rememberChoiceFor(req.queueKey))
    }

    @Test
    fun connectRequestsIgnoreRememberCycling() = runBlocking {
        val account = com.greenart7c3.nostrsigner.desktop.core.AccountManager.addAccount(
            com.vitorpamplona.quartz.nip01Core.crypto.KeyPair(),
        )
        val req = PendingBunkerRequest(
            request = BunkerRequest("c", "connect", arrayOf()),
            type = SignerType.CONNECT,
            account = account,
            localKey = "kc",
            relays = emptyList(),
        )
        AmberDesktop.engine.pending.value = listOf(req)
        UiState.selectedRequestId.value = req.queueKey

        RequestKeyboard.cycleRememberChoice(1)
        assertEquals("a connect's remember choice stays unchanged", RememberType.NEVER, RequestChoices.rememberChoiceFor(req.queueKey))
    }

    @Test
    fun connectDeleteAfterCyclingIncludesExistingExpiryWhenPresent() = runBlocking {
        val account = com.greenart7c3.nostrsigner.desktop.core.AccountManager.addAccount(
            com.vitorpamplona.quartz.nip01Core.crypto.KeyPair(),
        )
        val timed = PendingBunkerRequest(
            request = BunkerRequest("c-timed", "connect", arrayOf()),
            type = SignerType.CONNECT,
            account = account,
            localKey = "k-timed",
            relays = emptyList(),
            existingDeleteAfter = 1_800_003_600L,
        )
        AmberDesktop.engine.pending.value = listOf(timed)
        UiState.selectedRequestId.value = timed.queueKey

        assertNull(RequestChoices.connectChoiceFor(timed).deleteAfter)
        RequestKeyboard.cycleRememberChoice(1)
        assertEquals(DeleteAfterType.NEVER, RequestChoices.connectChoiceFor(timed).deleteAfter)
        RequestKeyboard.cycleRememberChoice(1)
        assertEquals(DeleteAfterType.FIVE_MINUTES, RequestChoices.connectChoiceFor(timed).deleteAfter)
        RequestKeyboard.cycleRememberChoice(-2)
        assertNull(RequestChoices.connectChoiceFor(timed).deleteAfter)
        RequestKeyboard.cycleRememberChoice(-1)
        assertEquals(DeleteAfterType.ONE_WEEK, RequestChoices.connectChoiceFor(timed).deleteAfter)
        RequestKeyboard.cycleRememberChoice(1)
        assertNull(RequestChoices.connectChoiceFor(timed).deleteAfter)

        val plain = PendingBunkerRequest(
            request = BunkerRequest("c-plain", "connect", arrayOf()),
            type = SignerType.CONNECT,
            account = account,
            localKey = "k-plain",
            relays = emptyList(),
            existingDeleteAfter = 0L,
        )
        AmberDesktop.engine.pending.value = listOf(plain)
        UiState.selectedRequestId.value = plain.queueKey

        assertEquals(DeleteAfterType.NEVER, RequestChoices.connectChoiceFor(plain).deleteAfter)
        RequestKeyboard.cycleRememberChoice(1)
        assertEquals(DeleteAfterType.FIVE_MINUTES, RequestChoices.connectChoiceFor(plain).deleteAfter)
        RequestKeyboard.cycleRememberChoice(-2)
        assertEquals(DeleteAfterType.ONE_WEEK, RequestChoices.connectChoiceFor(plain).deleteAfter)
    }

    private class BatchRequests(private val account: DesktopAccount) {
        private fun req(id: String, type: SignerType, localKey: String, kind: Int? = null) = PendingBunkerRequest(
            request = BunkerRequest(id, type.name.lowercase(), arrayOf()),
            type = type,
            account = account,
            localKey = localKey,
            relays = emptyList(),
            kind = kind,
        )

        val note = req("n1", SignerType.SIGN_EVENT, "app1", kind = 1)
        val decrypt = req("d1", SignerType.NIP44_DECRYPT, "app1")
        val note2 = req("n2", SignerType.SIGN_EVENT, "app1", kind = 1)
        val other = req("o1", SignerType.SIGN_EVENT, "app2", kind = 7)
        val connect = req("c1", SignerType.CONNECT, "app3")

        fun queueWithoutConnect() {
            AmberDesktop.engine.pending.value = listOf(decrypt, note, other, note2)
        }
    }

    private suspend fun batchRequests() = BatchRequests(
        com.greenart7c3.nostrsigner.desktop.core.AccountManager.addAccount(
            com.vitorpamplona.quartz.nip01Core.crypto.KeyPair(),
        ),
    )

    @Test
    fun connectOrOnlyRequestIsShownAloneElseBatched() = runBlocking {
        val r = batchRequests()

        assertTrue(com.greenart7c3.nostrsigner.desktop.ui.singleRequest(listOf(r.note)) === r.note)
        assertNull(com.greenart7c3.nostrsigner.desktop.ui.singleRequest(listOf(r.note, r.decrypt)))
        assertTrue(
            "a connect is never batched, it is shown alone first",
            com.greenart7c3.nostrsigner.desktop.ui.singleRequest(listOf(r.note, r.connect, r.decrypt)) === r.connect,
        )
    }

    @Test
    fun `a batch groups per app in arrival order then per type with sign before decrypt and kinds together`() = runBlocking {
        val r = batchRequests()

        val apps = com.greenart7c3.nostrsigner.desktop.ui.batchApps(listOf(r.decrypt, r.note, r.other, r.note2, r.connect))
        assertEquals(2, apps.size)
        assertEquals(listOf(listOf(r.note, r.note2), listOf(r.decrypt)), apps[0].groups.map { it.requests })
        assertEquals(listOf(r.other), apps[1].requests)
    }

    @Test
    fun `in a batch the remember shortcut sets the selected request's whole group only`() = runBlocking {
        val r = batchRequests()
        r.queueWithoutConnect()
        UiState.selectedRequestId.value = r.note2.queueKey

        RequestKeyboard.cycleRememberChoice(1)

        assertEquals(RememberType.FIVE_MINUTES, RequestChoices.rememberChoiceFor(r.note.queueKey))
        assertEquals(RememberType.FIVE_MINUTES, RequestChoices.rememberChoiceFor(r.note2.queueKey))
        assertEquals(RememberType.NEVER, RequestChoices.rememberChoiceFor(r.decrypt.queueKey))
    }

    @Test
    fun `moving down in a batch follows the screen order note note2 decrypt other`() = runBlocking {
        val r = batchRequests()
        r.queueWithoutConnect()
        UiState.selectedRequestId.value = r.note2.queueKey

        UiState.moveRequestSelection(1)

        assertEquals(r.decrypt.queueKey, UiState.selectedRequestId.value)
    }

    @Test
    fun `only shown batch requests get a decision and Space flips the selected one`() = runBlocking {
        val r = batchRequests()
        r.queueWithoutConnect()
        UiState.selectedRequestId.value = r.decrypt.queueKey

        assertFalse("a request the batch screen has not shown gets no decision", RequestKeyboard.toggleSelectedBatchApproval())
        BatchDecisions.seedBatch(listOf(r.decrypt, r.note))
        assertTrue(RequestKeyboard.toggleSelectedBatchApproval())
        assertEquals(mapOf(r.decrypt.queueKey to false, r.note.queueKey to true), BatchDecisions.batchApproved.value)
    }

    @Test
    fun `Shift+Space approves a partly denied section, then denies it all, leaving other sections untouched`() = runBlocking {
        val r = batchRequests()
        r.queueWithoutConnect()
        BatchDecisions.seedBatch(listOf(r.decrypt, r.note, r.other, r.note2))
        BatchDecisions.setBatchApproved(listOf(r.decrypt), false)
        BatchDecisions.setBatchApproved(listOf(r.note), false)
        UiState.selectedRequestId.value = r.note2.queueKey

        assertTrue(RequestKeyboard.toggleSelectedBatchApproval(wholeGroup = true))
        assertTrue(BatchDecisions.batchApproved.value[r.note.queueKey] == true && BatchDecisions.batchApproved.value[r.note2.queueKey] == true)
        assertTrue(RequestKeyboard.toggleSelectedBatchApproval(wholeGroup = true))
        assertTrue(BatchDecisions.batchApproved.value[r.note.queueKey] == false && BatchDecisions.batchApproved.value[r.note2.queueKey] == false)
        assertEquals("other section untouched", false, BatchDecisions.batchApproved.value[r.decrypt.queueKey])
    }

    @Test
    fun `mid-review arrivals seed as denied and Space toggles them to approved`() = runBlocking {
        val r = batchRequests()
        r.queueWithoutConnect()
        BatchDecisions.seedBatch(listOf(r.note, r.note2))
        BatchDecisions.seedBatch(listOf(r.note, r.note2, r.decrypt))

        assertEquals(true, BatchDecisions.batchApproved.value[r.note.queueKey])
        assertEquals(true, BatchDecisions.batchApproved.value[r.note2.queueKey])
        assertEquals(false, BatchDecisions.batchApproved.value[r.decrypt.queueKey])
        assertEquals(setOf(r.decrypt.queueKey), BatchDecisions.autoDeniedKeys.value)

        UiState.selectedRequestId.value = r.decrypt.queueKey
        assertTrue(RequestKeyboard.toggleSelectedBatchApproval())
        assertEquals(true, BatchDecisions.batchApproved.value[r.decrypt.queueKey])
        assertTrue(BatchDecisions.autoDeniedKeys.value.isEmpty())
    }

    @Test
    fun `confirmBatch denies mid-review arrivals without overwriting remember grant and leaves unseeded arrivals queued`() = runBlocking {
        val account = com.greenart7c3.nostrsigner.desktop.core.AccountManager.addAccount(
            com.vitorpamplona.quartz.nip01Core.crypto.KeyPair(),
        )
        AmberDesktop.store(account.npub).upsert(
            AppWithPermissions(
                app = AppRecord(key = "app1", name = "Client", pubKey = account.hexKey, isConnected = true, signPolicy = 1),
            ),
        )
        val replies = CopyOnWriteArrayList<BunkerResponse>()
        val replied = CountDownLatch(4)
        fun req(id: String, kind: Int = 1) = PendingBunkerRequest(
            request = BunkerRequest(id, "sign_event", arrayOf()),
            type = SignerType.SIGN_EVENT,
            account = account,
            localKey = "app1",
            relays = emptyList(),
            kind = kind,
            result = """{"id":"$id","sig":"sig-$id"}""",
            responder = {
                replies += it
                replied.countDown()
            },
        )
        val first = req("r1", kind = 1)
        val second = req("r2", kind = 1)
        val midReviewSameKind = req("r3", kind = 1)
        val midReviewDelete = req("r4", kind = 5)
        val postConfirm = req("r5", kind = 6)
        AmberDesktop.engine.pending.value = listOf(first, second, midReviewSameKind, midReviewDelete, postConfirm)

        BatchDecisions.seedBatch(listOf(first, second))
        RequestChoices.setGroupRemember(listOf(first, second, midReviewSameKind), RememberType.ALWAYS)
        BatchDecisions.seedBatch(listOf(first, second, midReviewSameKind, midReviewDelete))

        assertTrue(BatchDecisions.confirmBatch())
        assertEquals("unseeded post-confirm arrival stays queued", listOf(postConfirm.queueKey), AmberDesktop.engine.pending.value.map { it.queueKey })
        assertTrue(BatchDecisions.batchApproved.value.isEmpty())
        assertTrue(BatchDecisions.autoDeniedKeys.value.isEmpty())

        assertTrue("all 4 batch replies should be delivered sequentially without race", replied.await(10, TimeUnit.SECONDS))
        val byId = replies.associateBy { it.id }
        assertNull(byId["r1"]?.error)
        assertNull(byId["r2"]?.error)
        assertEquals("user rejected", byId["r3"]?.error)
        assertEquals("user rejected", byId["r4"]?.error)
        assertNull(byId["r5"])

        val storedApp = AmberDesktop.store(account.npub).lookup.getByKey("app1")!!
        val grant = storedApp.permissions.single { it.type == "SIGN_EVENT" && it.kind == 1 }
        assertTrue("auto-denied mid-review arrival must not overwrite remembered Allow grant", grant.acceptable)
        assertTrue("auto-denied kind-5 must not persist a Reject grant", storedApp.permissions.none { it.kind == 5 })
    }

    @Test
    fun `pruning drops the batch decisions of answered requests`() = runBlocking {
        val r = batchRequests()
        r.queueWithoutConnect()
        BatchDecisions.seedBatch(listOf(r.decrypt, r.note))
        BatchDecisions.seedBatch(listOf(r.decrypt, r.note, r.other, r.note2))
        BatchDecisions.setBatchApproved(listOf(r.note), false)

        UiState.pruneRequestState(listOf(r.note, r.other))

        assertEquals(mapOf(r.note.queueKey to false, r.other.queueKey to false), BatchDecisions.batchApproved.value)
        assertEquals(setOf(r.other.queueKey), BatchDecisions.autoDeniedKeys.value)
    }

    @Test
    fun pruneDropsStaleSelectionAndChoices() {
        UiState.selectedRequestId.value = "gone"
        RequestChoices.rememberChoices.value = mapOf("gone" to RememberType.ALWAYS)
        UiState.pruneRequestState(emptyList())
        assertNull(UiState.selectedRequestId.value)
        assertEquals(emptyMap<String, RememberType>(), RequestChoices.rememberChoices.value)
    }

    @Test
    fun collidingClientIdsKeepSelectionAndChoicesSeparate() = runBlocking {
        val account = com.greenart7c3.nostrsigner.desktop.core.AccountManager.addAccount(
            com.vitorpamplona.quartz.nip01Core.crypto.KeyPair(),
        )
        fun req(localKey: String) = PendingBunkerRequest(
            request = BunkerRequest("shared-id", "sign_event", arrayOf()),
            type = SignerType.SIGN_EVENT,
            account = account,
            localKey = localKey,
            relays = emptyList(),
        )
        val clientA = req("conn-a")
        val clientB = req("conn-b")
        assertTrue("both cards carry the same client-chosen id", clientA.request.id == clientB.request.id)
        assertTrue("but their queue keys differ", clientA.queueKey != clientB.queueKey)
        assertTrue(clientA.queueKey.endsWith("|shared-id"))
        AmberDesktop.engine.pending.value = listOf(clientA, clientB)

        UiState.selectedRequestId.value = clientB.queueKey
        assertTrue("both entries are addressable even though their request ids match", UiState.selectedRequest() === clientB)

        RequestChoices.setRememberChoice(clientB.queueKey, RememberType.ALWAYS)
        assertEquals("a remember choice set on B's card never applies to A's", RememberType.NEVER, RequestChoices.rememberChoiceFor(clientA.queueKey))
        assertEquals(RememberType.ALWAYS, RequestChoices.rememberChoiceFor(clientB.queueKey))

        UiState.moveRequestSelection(-1)
        assertEquals("keyboard selection moves between the two distinct entries", clientA.queueKey, UiState.selectedRequestId.value)
        assertEquals(clientA, UiState.selectedRequest())

        UiState.pruneRequestState(listOf(clientA, clientB))
        assertEquals("pruning keeps choices whose queue key still exists", RememberType.ALWAYS, RequestChoices.rememberChoiceFor(clientB.queueKey))
    }
}
