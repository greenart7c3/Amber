package com.greenart7c3.nostrsigner.ui.components

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryEntity
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.service.BunkerRequestUtils
import com.greenart7c3.nostrsigner.service.BunkerResponder
import com.greenart7c3.nostrsigner.service.MultiEventScreenIntents
import com.greenart7c3.nostrsigner.service.newTestAccount
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestSign
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BunkerMultiEventViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val account = newTestAccount(scope)
    private val dao = mockk<ApplicationDao>(relaxed = true)
    private val permissionWriteDao = mockk<PermissionWriteDao>(relaxed = true)
    private val historyDao = mockk<HistoryDao>(relaxed = true)
    private val accountRepository = mockk<AccountRepository> {
        every { daos(any()) } returns relaxedApplicationDaos(applicationDao = dao, permissionWriteDao = permissionWriteDao)
        every { getHistoryDatabase(any()).dao() } returns historyDao
    }
    private val settingsStore = object : SettingsStore {
        override var settings = AmberSettings()
        override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
    }
    private val bunkerResponder = mockk<BunkerResponder>(relaxed = true)
    private val relayClient = mockk<RelayClient>(relaxed = true)
    private val notificationManager = mockk<NotificationManager>(relaxed = true)
    private val appContext = mockk<Context> {
        every { getSystemService(NotificationManager::class.java) } returns notificationManager
    }
    private val activity = mockk<Activity>(relaxed = true)

    private val savedApplication = ApplicationWithPermissions(
        application = ApplicationEntity(
            "client-key",
            "",
            listOf(),
            "",
            "",
            "",
            account.hexKey,
            true,
            "",
            false,
            account.signPolicy,
            true,
            0L,
            lastUsed = TimeUtils.now(),
        ),
        permissions = mutableListOf(),
    )

    private fun signRequest(id: String, content: String, localKey: String = "client-key") = AmberBunkerRequest(
        request = BunkerRequestSign(
            id = id,
            event = EventTemplate(createdAt = 1735689600, kind = 1, tags = arrayOf(arrayOf("t", "amber")), content = content),
        ),
        localKey = localKey,
        relays = listOf(),
        currentAccount = "",
        nostrConnectSecret = "",
        closeApplication = false,
        name = "",
        signedEvent = Event(
            id = "0".repeat(64),
            pubKey = "11".repeat(32),
            createdAt = 1735689600,
            kind = 1,
            tags = arrayOf(arrayOf("t", "amber")),
            content = content,
            sig = "77".repeat(64),
        ),
        encryptedData = null,
        encryptionType = EncryptionType.NIP44,
        isNostrConnectUri = false,
    )

    private fun relayAuthRequest(id: String, relayTag: String?): AmberBunkerRequest {
        val tags = if (relayTag != null) {
            arrayOf(arrayOf("relay", relayTag), arrayOf("challenge", "abc"))
        } else {
            arrayOf(arrayOf("challenge", "abc"))
        }
        return AmberBunkerRequest(
            request = BunkerRequestSign(
                id = id,
                event = EventTemplate(createdAt = 1735689600, kind = 22242, tags = tags, content = ""),
            ),
            localKey = "client-key",
            relays = listOf(),
            currentAccount = "",
            nostrConnectSecret = "",
            closeApplication = false,
            name = "",
            signedEvent = Event(
                id = "1".repeat(64),
                pubKey = "11".repeat(32),
                createdAt = 1735689600,
                kind = 22242,
                tags = tags,
                content = "",
                sig = "77".repeat(64),
            ),
            encryptedData = null,
            encryptionType = EncryptionType.NIP44,
            isNostrConnectUri = false,
        )
    }

    private fun viewModel() = BunkerMultiEventViewModel(appContext, settingsStore, accountRepository, relayClient, bunkerResponder, scope, account)

    private fun response(id: String): BunkerResponse {
        val slot = slot<BunkerResponse>()
        coVerify(timeout = 5_000) {
            bunkerResponder.sendBunkerResponse(any(), any(), capture(slot), any(), any(), any(), any())
        }
        assertEquals(id, slot.captured.id)
        return slot.captured
    }

    @Before
    fun setUp() {
        MultiEventScreenIntents.checkedStates.clear()
        BunkerRequestUtils.clearRequests()
        savedApplication.permissions.clear()
        coEvery { dao.getByKey(any()) } returns savedApplication
    }

    @After
    fun tearDown() {
        BunkerRequestUtils.clearRequests()
        unmockkAll()
    }

    @Test
    fun `confirming an approved sign request returns the signed event, saves the app and writes history`() {
        val viewModel = viewModel()
        val request = signRequest("id-1", "Hello Nostr!")
        viewModel.initChoices(listOf(request))

        viewModel.confirm(listOf(request), activity, {})

        val sent = response("id-1")
        assertNull(sent.error)
        assertEquals(request.signedEvent!!.toJson(), sent.result)
        verify(timeout = 5_000) { activity.intent = null }
        verify { notificationManager.cancel(request.queueKey.hashCode()) }
        coVerify(timeout = 5_000) { permissionWriteDao.insertApplicationWithPermissions(savedApplication) }
        val history = slot<List<HistoryEntity>>()
        coVerify(timeout = 5_000) { historyDao.addHistory(capture(history), account.npub) }
        assertEquals(listOf(true), history.captured.map { it.accepted })
        assertEquals("SIGN_EVENT", history.captured.single().type)
        val onlyTheAppRowSinceRememberDefaultsToNever = 1
        coVerify(exactly = onlyTheAppRowSinceRememberDefaultsToNever) { permissionWriteDao.insertApplicationWithPermissions(savedApplication) }
    }

    @Test
    fun `confirming a denied sign request answers with an error and records the rejection`() {
        val viewModel = viewModel()
        val request = signRequest("id-2", "deny me")
        viewModel.initChoices(listOf(request))
        MultiEventScreenIntents.checkedStates[request.queueKey] = false

        viewModel.confirm(listOf(request), activity, {})

        val sent = response("id-2")
        assertEquals("user rejected", sent.error)
        val history = slot<List<HistoryEntity>>()
        coVerify(timeout = 5_000) { historyDao.addHistory(capture(history), account.npub) }
        assertEquals(listOf(false), history.captured.map { it.accepted })
    }

    @Test
    fun `a request whose app was revoked while queued answers with an error and saves nothing`() {
        coEvery { dao.getByKey(any()) } returns null
        val viewModel = viewModel()
        val request = signRequest("id-3", "revoked app")
        viewModel.initChoices(listOf(request))

        viewModel.confirm(listOf(request), activity, {})

        assertEquals("user rejected", response("id-3").error)
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
        coVerify(exactly = 0) { historyDao.addHistory(any(), any()) }
    }

    @Test
    fun `a remembered sign grant keeps its chosen duration`() {
        val viewModel = viewModel()
        val request = signRequest("id-4", "remember me an hour")
        viewModel.choices.setRememberType(AppRequestGroupKey(request.appKey, request.requestGroupKey()), RememberType.ONE_HOUR)
        viewModel.initChoices(listOf(request))

        viewModel.confirm(listOf(request), activity, {})

        response("id-4")
        coVerify(timeout = 5_000) { permissionWriteDao.insertApplicationWithPermissions(any()) }
        val saved = mutableListOf<ApplicationWithPermissions>()
        coVerify { permissionWriteDao.insertApplicationWithPermissions(capture(saved)) }
        val grant = saved.last().permissions.single { it.type == "SIGN_EVENT" }
        assertEquals(1, grant.kind)
        assertEquals(RememberType.ONE_HOUR.screenCode, grant.rememberType)
        assertTrue(grant.acceptUntil > TimeUtils.now())
    }

    @Test
    fun `relay auth remembers per relay, but a blank relay stays just this time`() {
        val viewModel = viewModel()
        val withRelay = relayAuthRequest("id-5", "wss://relay.example.com")
        val withoutRelay = relayAuthRequest("id-6", null)
        viewModel.choices.setRememberType(AppRequestGroupKey(withRelay.appKey, withRelay.requestGroupKey()), RememberType.ALWAYS)
        viewModel.initChoices(listOf(withRelay, withoutRelay))

        viewModel.confirm(listOf(withRelay, withoutRelay), activity, {})

        coVerify(timeout = 5_000, atLeast = 2) {
            bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 2) {
            bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any())
        }
        val replies = repliesCapturedAfterTheWait()
        assertEquals(listOf("id-5", "id-6"), replies.map { it.id })
        val appRowThenGrantForEachOfTwoRequests = 4
        coVerify(timeout = 5_000, atLeast = appRowThenGrantForEachOfTwoRequests) { permissionWriteDao.insertApplicationWithPermissions(savedApplication) }
        coVerify(exactly = appRowThenGrantForEachOfTwoRequests) { permissionWriteDao.insertApplicationWithPermissions(savedApplication) }
        val remembered = savedApplication.permissions.single { it.relay == "relay.example.com" }
        assertEquals(RememberType.ALWAYS.screenCode, remembered.rememberType)
        val downgraded = savedApplication.permissions.single { it.kind == 22242 && it.relay.isEmpty() }
        assertEquals(
            "a blank relay-auth relay is the DAO's all-relays wildcard: remembering it would grant every relay",
            RememberType.NEVER.screenCode,
            downgraded.rememberType,
        )
    }

    private fun repliesCapturedAfterTheWait(): List<BunkerResponse> {
        val replies = mutableListOf<BunkerResponse>()
        coVerify { bunkerResponder.sendBunkerResponse(any(), any(), capture(replies), any(), any(), any(), any()) }
        return replies
    }

    @Test
    fun `mid-review arrival defaults to denied without overwriting remembered allow grant`() {
        val viewModel = viewModel()
        val initial = signRequest("id-initial", "Reviewed note")
        val arrival = signRequest("id-arrival", "Sneaky arrival")
        val groupKey = AppRequestGroupKey(initial.appKey, initial.requestGroupKey())
        viewModel.syncBatch(listOf(initial))
        viewModel.choices.setRememberType(groupKey, RememberType.ALWAYS)
        viewModel.syncBatch(listOf(initial, arrival))

        assertEquals(true, MultiEventScreenIntents.checkedStates[initial.queueKey])
        assertEquals(false, MultiEventScreenIntents.checkedStates[arrival.queueKey])

        viewModel.confirm(listOf(initial, arrival), activity, {})

        coVerify(timeout = 5_000, exactly = 2) {
            bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any())
        }
        val repliesById = repliesCapturedAfterTheWait().associateBy { it.id }
        assertNull(repliesById["id-initial"]?.error)
        assertEquals("user rejected", repliesById["id-arrival"]?.error)
        val grant = savedApplication.permissions.single { it.type == "SIGN_EVENT" && it.kind == 1 }
        assertTrue("auto-denied mid-review arrival must not overwrite the group's remembered Allow grant", grant.acceptable)
    }

    @Test
    fun `explicitly approving a mid-review arrival signs it on confirm`() {
        val viewModel = viewModel()
        val initial = signRequest("id-initial-2", "First")
        val arrival = signRequest("id-arrival-2", "Second")
        viewModel.syncBatch(listOf(initial))
        viewModel.syncBatch(listOf(initial, arrival))
        viewModel.setItemApproved(arrival, true)

        assertEquals(true, MultiEventScreenIntents.checkedStates[arrival.queueKey])

        viewModel.confirm(listOf(initial, arrival), activity, {})

        coVerify(timeout = 5_000, exactly = 2) {
            bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any())
        }
        val replies = repliesCapturedAfterTheWait()
        assertTrue(replies.all { it.error == null })
    }

    @Test
    fun `unseeded request arriving at confirm stays queued and keeps activity open`() {
        val viewModel = viewModel()
        val initial = signRequest("id-seeded", "Initial").copy(closeApplication = true)
        val postConfirm = signRequest("id-post", "Arrived at confirm")
        BunkerRequestUtils.addRequest(initial)
        BunkerRequestUtils.addRequest(postConfirm)
        viewModel.syncBatch(listOf(initial))

        viewModel.confirm(listOf(initial, postConfirm), activity, {})

        val sent = response("id-seeded")
        assertNull(sent.error)
        coVerify(exactly = 1) {
            bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any())
        }
        assertEquals(listOf("id-post"), BunkerRequestUtils.getBunkerRequests().map { it.request.id })
        assertFalse(postConfirm.queueKey in MultiEventScreenIntents.checkedStates)
        verify(exactly = 0) { activity.finishAndRemoveTask() }
    }

    @Test
    fun `confirm skips expired items in a mixed batch and signs only fresh requests`() {
        val viewModel = viewModel()
        val now = TimeUtils.now()
        val expired = signRequest("id-expired", "Too late").copy(expiresAt = now - 5)
        val fresh = signRequest("id-fresh", "Still valid").copy(expiresAt = now + 300)
        BunkerRequestUtils.state.value = kotlinx.collections.immutable.persistentListOf(expired, fresh)
        viewModel.initChoices(listOf(expired, fresh))

        viewModel.confirm(listOf(expired, fresh), activity, {})

        val sent = response("id-fresh")
        assertNull(sent.error)
        coVerify(exactly = 1) {
            bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any())
        }
        assertTrue(BunkerRequestUtils.state.value.isEmpty())
        assertFalse(expired.queueKey in MultiEventScreenIntents.checkedStates)
        verify { notificationManager.cancel(expired.queueKey.hashCode()) }
    }

    @Test
    fun `confirm sends nothing and closes activity when all batch items have expired`() {
        val viewModel = viewModel()
        val expired = signRequest("id-all-expired", "Expired").copy(closeApplication = true, expiresAt = TimeUtils.now() - 5)
        BunkerRequestUtils.state.value = kotlinx.collections.immutable.persistentListOf(expired)
        viewModel.initChoices(listOf(expired))

        viewModel.confirm(listOf(expired), activity, {})

        coVerify(exactly = 0) {
            bunkerResponder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any())
        }
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
        assertTrue(BunkerRequestUtils.state.value.isEmpty())
        verify(exactly = 1) { activity.finishAndRemoveTask() }
    }
}
