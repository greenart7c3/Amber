package com.greenart7c3.nostrsigner.ui.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_FULLY_TRUST
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_MANUAL
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.response_too_large_for_intent
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryEntity
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.IntentResultType
import com.greenart7c3.nostrsigner.models.Result
import com.greenart7c3.nostrsigner.models.ReturnType
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.service.AmberUtils
import com.greenart7c3.nostrsigner.service.CallerCertResolver
import com.greenart7c3.nostrsigner.service.InstalledSigners
import com.greenart7c3.nostrsigner.service.MAX_INLINE_INTENT_PARCEL_BYTES
import com.greenart7c3.nostrsigner.service.MultiEventScreenIntents
import com.greenart7c3.nostrsigner.service.RemoteBunkerException
import com.greenart7c3.nostrsigner.service.newTestAccount
import com.greenart7c3.nostrsigner.service.showResponseErrorDialog
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class IntentMultiEventViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val account = newTestAccount(scope)
    private val dao = mockk<ApplicationDao>(relaxed = true) { coEvery { getByKey(any()) } returns null }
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
    private val activity = mockk<Activity>(relaxed = true)

    private fun intent(id: String, type: SignerType, result: String? = null, event: Event? = null) = IntentData(
        data = "data-$id",
        name = "",
        type = type,
        pubKey = "",
        id = id,
        callBackUrl = null,
        compression = CompressionType.NONE,
        returnType = ReturnType.SIGNATURE,
        permissions = null,
        currentAccount = "",
        route = null,
        event = event,
        encryptedData = result?.let { ClearTextEncryptedDataKind("ciphertext", it) },
    )

    @Before
    fun setUp() {
        stubResultIntentPutExtraTheJvmAndroidStubsLack()
        MultiEventScreenIntents.checkedStates.clear()
    }

    private fun stubResultIntentPutExtraTheJvmAndroidStubsLack() {
        mockkConstructor(Intent::class)
        every { anyConstructed<Intent>().putExtra(any<String>(), any<String>()) } answers { self as Intent }
    }

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `each request returns its result, a rejection, or nothing when encryption failed`() {
        val event = mockk<Event> { every { sig } returns "sig-1" }

        assertEquals("sig-1", batchResult(intent("1", SignerType.SIGN_EVENT, event = event), approved = true)?.signature)
        assertEquals("plain", batchResult(intent("2", SignerType.NIP44_DECRYPT, result = "plain"), approved = true)?.result)
        assertNull(batchResult(intent("3", SignerType.NIP44_DECRYPT), approved = true))
        assertEquals(true, batchResult(intent("4", SignerType.NIP44_DECRYPT, result = "plain"), approved = false)?.rejected)
    }

    @Test
    fun `confirming saves the remembered grant and the history, returns the results and closes`() {
        val viewModel = IntentMultiEventViewModel(mockk<Context>(relaxed = true), settingsStore, accountRepository, scope, "com.example.app", account)
        val approved = intent("1", SignerType.NIP44_DECRYPT, result = "plain")
        val denied = intent("2", SignerType.NIP04_DECRYPT, result = "other")
        viewModel.initChoices(listOf(approved, denied))
        MultiEventScreenIntents.checkedStates[denied.queueKey] = false
        val groupKey = requestGroupKey(approved.type, null, approved.encryptedData, null)
        viewModel.choices.setRememberType(groupKey, RememberType.ALWAYS)
        val removed = mutableListOf<IntentResultType>()
        val saved = slot<ApplicationWithPermissions>()
        val history = slot<List<HistoryEntity>>()

        viewModel.confirm(listOf(approved, denied), activity, { _, type -> removed += type }, {})

        awaitTheActivityCloseThatEndsConfirming()
        coVerify { permissionWriteDao.insertApplicationWithPermissions(capture(saved)) }
        assertTrue(saved.captured.permissions.any { it.type == "NIP44_DECRYPT" && it.acceptable })
        coVerify { historyDao.addHistory(capture(history), account.npub) }
        assertEquals(listOf(true, false), history.captured.map { it.accepted })
        verify { activity.setResult(Activity.RESULT_OK, any()) }
        assertEquals(listOf(IntentResultType.REMOVE), removed)
    }

    private fun awaitTheActivityCloseThatEndsConfirming() {
        verify(timeout = 5_000) { activity.finishAndRemoveTask() }
    }

    @Test
    fun `a remembered sign grant keeps its chosen duration`() {
        val viewModel = IntentMultiEventViewModel(mockk<Context>(relaxed = true), settingsStore, accountRepository, scope, "com.example.app", account)
        val event = Event(
            id = "2".repeat(64),
            pubKey = "11".repeat(32),
            createdAt = 1735689600,
            kind = 1,
            tags = arrayOf(arrayOf("t", "amber")),
            content = "remember an hour",
            sig = "77".repeat(64),
        )
        val approved = intent("10", SignerType.SIGN_EVENT, event = event)
        viewModel.initChoices(listOf(approved))
        viewModel.choices.setRememberType(requestGroupKey(SignerType.SIGN_EVENT, 1, null, null), RememberType.ONE_HOUR)

        viewModel.confirm(listOf(approved), activity, { _, _ -> }, {})

        val saved = slot<ApplicationWithPermissions>()
        coVerify(timeout = 5_000) { permissionWriteDao.insertApplicationWithPermissions(capture(saved)) }
        val grant = saved.captured.permissions.single { it.type == "SIGN_EVENT" }
        assertEquals(RememberType.ONE_HOUR.screenCode, grant.rememberType)
        assertTrue(grant.acceptUntil > TimeUtils.now())
    }

    @Test
    fun `confirming an oversized inline batch reply shows a dialog, skips history and grants, and closes on dismiss`() {
        mockkObject(AmberLog)
        every { AmberLog.w(any(), any<String>()) } returns Unit
        mockkStatic("com.greenart7c3.nostrsigner.service.IntentPayloadDeliveryKt")
        val onDismiss = slot<() -> Unit>()
        every { showResponseErrorDialog(Res.string.response_too_large_for_intent, capture(onDismiss)) } returns Unit

        val viewModel = IntentMultiEventViewModel(mockk<Context>(relaxed = true), settingsStore, accountRepository, scope, "com.example.app", account)
        val hugeResult = "x".repeat(MAX_INLINE_INTENT_PARCEL_BYTES / 2)
        val approved = intent("oversized", SignerType.NIP44_DECRYPT, result = hugeResult)
        viewModel.initChoices(listOf(approved))

        viewModel.confirm(listOf(approved), activity, { _, _ -> }, {})

        verify(timeout = 5_000, atLeast = 1) { showResponseErrorDialog(Res.string.response_too_large_for_intent, any()) }
        verify(exactly = 1) { showResponseErrorDialog(Res.string.response_too_large_for_intent, any()) }
        verify { activity.setResult(Activity.RESULT_CANCELED) }
        verify(exactly = 0) { activity.setResult(Activity.RESULT_OK, any()) }
        verify(exactly = 0) { activity.finishAndRemoveTask() }
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
        coVerify(exactly = 0) { historyDao.addHistory(any(), any()) }

        onDismiss.captured.invoke()
        verify(exactly = 1) { activity.finishAndRemoveTask() }
    }

    @Test
    fun `confirming batched proxy intents resolves remote sign and crypto and rejects failed items`() {
        mockkObject(AmberLog, AmberUtils)
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        val hex = "ab".repeat(32)
        val proxyNpub = hex.hexToByteArray().toNpub()
        val proxyAccount = mockk<Account>(relaxed = true)
        every { proxyAccount.isProxy } returns true
        every { proxyAccount.npub } returns proxyNpub
        every { proxyAccount.hexKey } returns hex
        every { proxyAccount.signPolicy } returns 2

        val unsignedOk = Event("1".repeat(64), hex, 1_700_000_000L, 1, emptyArray(), "ok", "")
        val signedOk = Event("1".repeat(64), hex, 1_700_000_000L, 1, emptyArray(), "ok", "aa".repeat(64))
        val unsignedFail = Event("2".repeat(64), hex, 1_700_000_001L, 1, emptyArray(), "fail", "")
        every { proxyAccount.signSync<Event>(1_700_000_000L, 1, any(), "ok") } returns signedOk
        every { proxyAccount.signSync<Event>(1_700_000_001L, 1, any(), "fail") } throws RemoteBunkerException("offline")
        coEvery { AmberUtils.encryptOrDecryptData("data-dec", SignerType.NIP44_DECRYPT, proxyAccount, "", null, "") } returns "decrypted-text"

        var resultsJson: String? = null
        every { anyConstructed<Intent>().putExtra("results", any<String>()) } answers {
            resultsJson = secondArg()
            self as Intent
        }

        val viewModel = IntentMultiEventViewModel(mockk<Context>(relaxed = true), settingsStore, accountRepository, scope, "com.example.app", proxyAccount)
        val signOk = intent("ok", SignerType.SIGN_EVENT, event = unsignedOk)
        val signFail = intent("fail", SignerType.SIGN_EVENT, event = unsignedFail)
        val decryptOk = intent("dec", SignerType.NIP44_DECRYPT, result = null)
        val batch = listOf(signOk, signFail, decryptOk)
        viewModel.initChoices(batch)

        viewModel.confirm(batch, activity, { _, _ -> }, {})

        awaitTheActivityCloseThatEndsConfirming()
        val decoded = AmberJson.decode<List<Result>>(resultsJson!!)
        assertEquals(3, decoded.size)
        assertEquals("aa".repeat(64), decoded[0].signature)
        assertNull(decoded[0].rejected)
        assertEquals(true, decoded[1].rejected)
        assertNull(decoded[1].signature)
        assertEquals("decrypted-text", decoded[2].result)
        assertNull(decoded[2].rejected)

        val history = slot<List<HistoryEntity>>()
        coVerify { historyDao.addHistory(capture(history), proxyNpub) }
        assertEquals(listOf(true, false, true), history.captured.map { it.accepted })
        assertTrue(history.captured[0].content.contains("aa".repeat(64)))
        assertEquals("decrypted-text", history.captured[2].content)
    }

    @Test
    fun `mid-review and unseeded intent arrivals default to denied without overwriting remembered allow grant`() {
        var resultsJson: String? = null
        every { anyConstructed<Intent>().putExtra("results", any<String>()) } answers {
            resultsJson = secondArg()
            self as Intent
        }
        val viewModel = IntentMultiEventViewModel(mockk<Context>(relaxed = true), settingsStore, accountRepository, scope, "com.example.app", account)
        val initial = intent("1", SignerType.NIP44_DECRYPT, result = "plain-1")
        val midReview = intent("2", SignerType.NIP44_DECRYPT, result = "plain-2")
        val unseeded = intent("3", SignerType.NIP44_DECRYPT, result = "plain-3")
        val groupKey = requestGroupKey(initial.type, null, initial.encryptedData, null)
        viewModel.syncBatch(listOf(initial))
        viewModel.choices.setRememberType(groupKey, RememberType.ALWAYS)
        viewModel.syncBatch(listOf(initial, midReview))

        assertEquals(true, MultiEventScreenIntents.checkedStates[initial.queueKey])
        assertEquals(false, MultiEventScreenIntents.checkedStates[midReview.queueKey])
        assertNull(MultiEventScreenIntents.checkedStates[unseeded.queueKey])

        viewModel.confirm(listOf(initial, midReview, unseeded), activity, { _, _ -> }, {})

        awaitTheActivityCloseThatEndsConfirming()
        val decoded = AmberJson.decode<List<Result>>(resultsJson!!)
        assertEquals(3, decoded.size)
        assertEquals("plain-1", decoded[0].result)
        assertNull(decoded[0].rejected)
        assertEquals(true, decoded[1].rejected)
        assertNull(decoded[1].result)
        assertEquals(true, decoded[2].rejected)
        assertNull(decoded[2].result)

        val saved = slot<ApplicationWithPermissions>()
        coVerify { permissionWriteDao.insertApplicationWithPermissions(capture(saved)) }
        val grant = saved.captured.permissions.single { it.type == "NIP44_DECRYPT" }
        assertTrue("auto-denied arrivals must not overwrite the group's remembered Allow grant", grant.acceptable)
    }

    @Test
    fun `explicitly approving a mid-review intent delivers its result on confirm`() {
        var resultsJson: String? = null
        every { anyConstructed<Intent>().putExtra("results", any<String>()) } answers {
            resultsJson = secondArg()
            self as Intent
        }
        val viewModel = IntentMultiEventViewModel(mockk<Context>(relaxed = true), settingsStore, accountRepository, scope, "com.example.app", account)
        val initial = intent("1", SignerType.NIP44_DECRYPT, result = "plain-1")
        val midReview = intent("2", SignerType.NIP44_DECRYPT, result = "plain-2")
        viewModel.syncBatch(listOf(initial))
        viewModel.syncBatch(listOf(initial, midReview))
        viewModel.setItemApproved(midReview, true)

        viewModel.confirm(listOf(initial, midReview), activity, { _, _ -> }, {})

        awaitTheActivityCloseThatEndsConfirming()
        val decoded = AmberJson.decode<List<Result>>(resultsJson!!)
        assertEquals(listOf("plain-1", "plain-2"), decoded.map { it.result })
    }

    @Test
    fun `approving a batch after certificate mismatch clears old grants resets signPolicy and re-pins`() {
        val certA = "aa".repeat(32)
        val certB = "bb".repeat(32)
        val existing = ApplicationWithPermissions(
            application = ApplicationEntity.empty().copy(
                key = "com.example.app",
                pubKey = account.hexKey,
                signPolicy = SIGN_POLICY_FULLY_TRUST,
                signingCertHash = certA,
            ),
            permissions = mutableListOf(
                ApplicationPermissionsEntity(1, "com.example.app", "SIGN_EVENT", 1, true, 4, Long.MAX_VALUE / 1000, 0L),
            ),
        )
        coEvery { dao.getByKey("com.example.app") } returns existing
        val resolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(certB))
        }
        val viewModel = IntentMultiEventViewModel(
            mockk<Context>(relaxed = true),
            settingsStore,
            accountRepository,
            scope,
            "com.example.app",
            account,
            callerCertResolver = resolver,
        )
        val item = intent("1", SignerType.NIP44_DECRYPT, result = "plain")
        viewModel.syncBatch(listOf(item))
        viewModel.checkCertificateStatus(listOf(item))

        val saved = slot<ApplicationWithPermissions>()
        viewModel.confirm(listOf(item), activity, { _, _ -> }, {})

        awaitTheActivityCloseThatEndsConfirming()
        coVerify(exactly = 1) { permissionWriteDao.insertApplicationWithPermissions(capture(saved)) }
        assertEquals(certB, saved.captured.application.signingCertHash)
        assertEquals(SIGN_POLICY_MANUAL, saved.captured.application.signPolicy)
        assertTrue(saved.captured.permissions.isEmpty())
    }

    @Test
    fun `denying all items in a batch after certificate mismatch preserves original pin and grants`() {
        val certA = "aa".repeat(32)
        val certB = "bb".repeat(32)
        val existing = ApplicationWithPermissions(
            application = ApplicationEntity.empty().copy(
                key = "com.example.app",
                pubKey = account.hexKey,
                signPolicy = SIGN_POLICY_FULLY_TRUST,
                signingCertHash = certA,
            ),
            permissions = mutableListOf(
                ApplicationPermissionsEntity(1, "com.example.app", "SIGN_EVENT", 1, true, 4, Long.MAX_VALUE / 1000, 0L),
            ),
        )
        coEvery { dao.getByKey("com.example.app") } returns existing
        val resolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(certB))
        }
        val viewModel = IntentMultiEventViewModel(
            mockk<Context>(relaxed = true),
            settingsStore,
            accountRepository,
            scope,
            "com.example.app",
            account,
            callerCertResolver = resolver,
        )
        val item = intent("1", SignerType.NIP44_DECRYPT, result = "plain")
        viewModel.syncBatch(listOf(item))
        viewModel.setItemApproved(item, false)

        viewModel.confirm(listOf(item), activity, { _, _ -> }, {})

        awaitTheActivityCloseThatEndsConfirming()
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
    }
}
