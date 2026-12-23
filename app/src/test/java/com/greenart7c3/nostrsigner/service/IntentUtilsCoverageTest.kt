package com.greenart7c3.nostrsigner.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.EXTRA_MALFORMED_EXTRAS
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.IntentResultType
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.greenart7c3.nostrsigner.models.ReturnType
import com.greenart7c3.nostrsigner.ui.RememberType
import com.greenart7c3.nostrsigner.ui.ToastManager
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestPing
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.File
import kotlin.io.encoding.Base64
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class IntentUtilsCoverageTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var activity: Activity
    private lateinit var accountRepository: AccountRepository
    private lateinit var logDao: LogDao
    private lateinit var historyDao: HistoryDao
    private lateinit var autoSignNotifier: AutoSignNotifier
    private lateinit var payloadStore: EphemeralPayloadStore

    companion object {
        private const val STRINGS_KT = "com.greenart7c3.nostrsigner.commonsui.StringsKt"
        private const val DELIVERY_KT = "com.greenart7c3.nostrsigner.service.IntentPayloadDeliveryKt"

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, AccountStorage, SavedAccounts, ToastManager)
            mockkStatic(STRINGS_KT, DELIVERY_KT)
            mockkStatic(Uri::class)
            mockkConstructor(Intent::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(Intent::class)
            unmockkStatic(Uri::class)
            unmockkStatic(STRINGS_KT, DELIVERY_KT)
            unmockkObject(AmberLog, AccountStorage, SavedAccounts, ToastManager)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, AccountStorage, SavedAccounts, ToastManager, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName(STRINGS_KT).kotlin,
            Class.forName(DELIVERY_KT).kotlin,
            Uri::class,
        )
        clearConstructorMockk(Intent::class)

        IntentUtils.clear()
        IntentUtils.clearInvalidIntents()
        IntentUtils.clearNativeAppMetadataCache()
        BunkerRequestUtils.clearRequests()

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { getStringBlocking(any(), *anyVararg()) } returns "msg"
        every { ToastManager.toast(any(), any(), any()) } returns Unit
        every { SavedAccounts.all(any()) } returns emptyList()
        every { Uri.parse(any()) } answers {
            val raw = firstArg<String>()
            mockk<Uri>(relaxed = true) {
                every { host } returns runCatching { java.net.URI(raw).host }.getOrNull()
                every { scheme } returns runCatching { java.net.URI(raw).scheme }.getOrNull()
                every { this@mockk.toString() } returns raw
            }
        }
        every { anyConstructed<Intent>().putExtra(any<String>(), any<String>()) } answers { self as Intent }
        every { anyConstructed<Intent>().putExtra(any<String>(), any<Boolean>()) } answers { self as Intent }

        val pm = mockk<PackageManager>(relaxed = true)
        val appInfo = mockk<ApplicationInfo>(relaxed = true)
        every { pm.getApplicationInfo(any<String>(), any<Int>()) } returns appInfo
        every { pm.getApplicationLabel(appInfo) } returns "CallerApp"
        context = mockk(relaxed = true) {
            every { packageManager } returns pm
            every { cacheDir } returns File(tempFolder.root, "cache").apply { mkdirs() }
            every { filesDir } returns File(tempFolder.root, "files").apply { mkdirs() }
        }
        activity = mockk(relaxed = true)
        logDao = mockk(relaxed = true)
        historyDao = mockk(relaxed = true)
        val logDb = mockk<LogDatabase>(relaxed = true) { every { dao() } returns logDao }
        val historyDb = mockk<HistoryDatabase>(relaxed = true) { every { dao() } returns historyDao }
        accountRepository = mockk(relaxed = true) {
            every { getLogDatabase(any()) } returns logDb
            every { getHistoryDatabase(any()) } returns historyDb
            every { daos(any()) } returns relaxedApplicationDaos()
        }
        autoSignNotifier = mockk(relaxed = true)
        payloadStore = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        IntentUtils.clear()
        IntentUtils.clearInvalidIntents()
        BunkerRequestUtils.clearRequests()
    }

    private fun install(scope: TestScope, activeActivity: Activity? = activity) {
        IntentUtils.install(
            accounts = accountRepository,
            scope = scope,
            payloadStore = payloadStore,
            autoSignNotifier = autoSignNotifier,
            mainActivity = { activeActivity },
        )
    }

    private fun fakeIntent(
        dataString: String? = "nostrsigner:",
        strings: Map<String, String> = emptyMap(),
        booleans: Map<String, Boolean> = emptyMap(),
        browsable: Boolean = false,
        brokenExtras: Boolean = false,
    ): Intent {
        val map = strings.toMutableMap()
        val bundle = mockk<Bundle>(relaxed = true)
        if (brokenExtras) {
            every { bundle.getString(any()) } throws RuntimeException("bad parcel")
        } else {
            every { bundle.getString(any()) } answers { map[firstArg()] }
        }
        val uri = dataString?.let { raw ->
            mockk<Uri>(relaxed = true) {
                every { this@mockk.toString() } returns raw
            }
        }
        return mockk(relaxed = true) {
            every { this@mockk.data } returns uri
            every { this@mockk.dataString } returns dataString
            every { extras } returns bundle
            every { getStringExtra(any()) } answers { map[firstArg()] }
            every { getBooleanExtra(any(), any()) } answers { booleans[firstArg()] ?: secondArg() }
            every { hasCategory(Intent.CATEGORY_BROWSABLE) } returns browsable
            every { putExtra(any<String>(), any<String>()) } answers {
                map[firstArg()] = secondArg()
                self as Intent
            }
        }
    }

    @Test
    fun `queue operations and getUnsignedEvent populate missing pubKey and id`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val item1 = IntentData("d1", "n1", SignerType.PING, "", "id1", null, CompressionType.NONE, ReturnType.SIGNATURE, emptyList(), acc.npub, null, null, null)
        val item2 = item1.copy(id = "id2")

        IntentUtils.addAll(listOf(item1, item1, item2))
        assertEquals(2, IntentUtils.intents.value.size)

        IntentUtils.removeAll(listOf(item1))
        assertEquals(listOf("id2"), IntentUtils.intents.value.map { it.id })

        IntentUtils.clear()
        assertTrue(IntentUtils.intents.value.isEmpty())

        val unsigned = IntentUtils.getUnsignedEvent("""{"kind":1,"created_at":123,"tags":[],"content":"hi"}""", acc)
        assertEquals(acc.hexKey, unsigned.pubKey)
        assertTrue(unsigned.id.isNotBlank())
    }

    @Test
    fun `getIntentData rejects malformed extras null data wake-up while bunker waits and duplicate id`() = runTest {
        install(this)
        val acc = newTestAccount(backgroundScope)

        assertNull(IntentUtils.getIntentData(context, fakeIntent(brokenExtras = true), "pkg", null, acc))
        assertNull(IntentUtils.getIntentData(context, fakeIntent(booleans = mapOf(EXTRA_MALFORMED_EXTRAS to true)), "pkg", null, acc))
        assertNull(IntentUtils.getIntentData(context, fakeIntent(dataString = null), "pkg", null, acc))

        val bunkerReq = AmberBunkerRequest(BunkerRequestPing("bp"), "lk", emptyList(), acc.npub, "", false, "n", null, null, EncryptionType.NIP44, false)
        BunkerRequestUtils.addRequest(bunkerReq)
        assertNull(IntentUtils.getIntentData(context, fakeIntent(dataString = "nostrsigner:"), "pkg", null, acc))
        BunkerRequestUtils.clearRequests()

        val existing = IntentData("d", "n", SignerType.PING, "", "dup-id", null, CompressionType.NONE, ReturnType.SIGNATURE, emptyList(), acc.npub, null, null, null)
        IntentUtils.addAll(listOf(existing))
        assertNull(IntentUtils.getIntentData(context, fakeIntent(dataString = "nostrsigner:", strings = mapOf("id" to "dup-id", "type" to "get_public_key")), "pkg", null, acc))
    }

    @Test
    fun `getIntentData parses native sign_event encrypt decrypt nip44v3 get_public_key psbt and proxy ping`() = runTest {
        install(this)
        val acc = newTestAccount(backgroundScope)
        val peerPub = KeyPair().pubKey.toHexKey()

        val signJson = """{"kind":1,"created_at":100,"tags":[],"content":"hello"}"""
        val signIntent = fakeIntent("nostrsigner:$signJson", mapOf("type" to "sign_event", "id" to "s1", "callbackUrl" to "https://app.example/cb"))
        val signData = IntentUtils.getIntentData(context, signIntent, "com.client", "route", acc)
        assertNotNull(signData)
        assertEquals("app.example", signData?.name)
        assertEquals(acc.hexKey, signData?.event?.pubKey)

        val multiRelayAuth = """{"kind":22242,"created_at":100,"tags":[["relay","wss://r1.com"],["relay","wss://r2.com"]],"content":""}"""
        assertNull(IntentUtils.getIntentData(context, fakeIntent("nostrsigner:$multiRelayAuth", mapOf("type" to "sign_event", "id" to "s2")), "com.client", null, acc))

        val encData = IntentUtils.getIntentData(context, fakeIntent("nostrsigner:hello", mapOf("type" to "nip44_encrypt", "pubKey" to peerPub, "id" to "e1")), "com.client", null, acc)
        assertNotNull(encData?.encryptedData)

        val plainB64 = Base64.encode("secret".toByteArray())
        val v3Enc = IntentUtils.getIntentData(
            context,
            fakeIntent("nostrsigner:$plainB64", mapOf("type" to "nip44v3_encrypt", "pubKey" to peerPub, "kind" to "4", "scope" to "dm", "id" to "v3e")),
            "com.client",
            null,
            acc,
        )
        assertTrue(v3Enc?.encryptedData is ClearTextEncryptedDataKind)

        val v3Bad = IntentUtils.getIntentData(
            context,
            fakeIntent("nostrsigner:not-valid-cipher", mapOf("type" to "nip44v3_decrypt", "pubKey" to peerPub, "kind" to "4", "scope" to "dm", "id" to "v3d")),
            "com.client",
            null,
            acc,
        )
        assertNull(v3Bad)

        val pkData = IntentUtils.getIntentData(context, fakeIntent("nostrsigner:", mapOf("type" to "get_public_key", "pubKey" to peerPub, "id" to "pk1")), "com.client", null, acc)
        assertTrue(pkData?.currentAccount?.startsWith("npub1") == true)

        val psbtData = IntentUtils.getIntentData(context, fakeIntent("nostrsigner:70736274ff", mapOf("type" to "sign_psbt", "id" to "ps1")), "com.client", null, acc)
        assertEquals(SignerType.SIGN_PSBT, psbtData?.type)

        val proxyAcc = Account(
            signer = NostrSignerInternal(KeyPair()),
            name = MutableStateFlow("Proxy"),
            picture = MutableStateFlow(""),
            signPolicy = 0,
            didBackup = false,
            scope = backgroundScope,
            proxy = ProxyAccountMetadata("aa".repeat(32), listOf(NormalizedRelayUrl("wss://r.test/")), "Bunker", "bb".repeat(32)),
            keyAccessCheck = {},
        )
        val pingData = IntentUtils.getIntentData(context, fakeIntent("nostrsigner:", mapOf("type" to "ping", "id" to "pg1")), "com.client", null, proxyAcc)
        assertNull(pingData)
        val proxySign = IntentUtils.getIntentData(context, fakeIntent("nostrsigner:$signJson", mapOf("type" to "sign_event", "id" to "ps2")), "com.client", null, proxyAcc)
        assertEquals(SignerType.SIGN_EVENT, proxySign?.type)
        val proxyEnc = IntentUtils.getIntentData(context, fakeIntent("nostrsigner:hi", mapOf("type" to "nip44_encrypt", "pubKey" to peerPub, "id" to "pe2")), "com.client", null, proxyAcc)
        assertEquals(SignerType.NIP44_ENCRYPT, proxyEnc?.type)
    }

    @Test
    fun `getIntentData handles web URI nostrconnect and parse error logging`() = runTest {
        install(this)
        val acc = newTestAccount(backgroundScope)
        every { SavedAccounts.all(context) } returns listOf(AccountInfo(acc.npub, false))

        val webIntent = fakeIntent("nostrsigner:?type=get_public_key&callbackUrl=https://web.test/", browsable = true)
        val webData = IntentUtils.getIntentData(context, webIntent, null, null, acc)
        assertEquals(SignerType.GET_PUBLIC_KEY, webData?.type)

        val ncPub = KeyPair().pubKey.toHexKey()
        val ncIntent = fakeIntent("nostrconnect://$ncPub?relay=wss%3A%2F%2Frelay.test&secret=sec1&name=MyApp&perms=sign_event:1")
        assertNull(IntentUtils.getIntentData(context, ncIntent, "com.client", null, acc))
        assertEquals(1, BunkerRequestUtils.getBunkerRequests().size)

        val badNcIntent = fakeIntent("nostrconnect://not-a-hex-key")
        NostrConnectUtils.getIntentFromNostrConnect(badNcIntent, acc, accountRepository, this)
        advanceUntilIdle()
        coVerify(atLeast = 1) { logDao.insertLogIfEnabled(match { it.type == "nostrconnect" }) }

        val badJsonIntent = fakeIntent("nostrsigner:not-json", mapOf("type" to "sign_event", "id" to "bad1"))
        assertNull(IntentUtils.getIntentData(context, badJsonIntent, "com.client", null, acc))
        advanceUntilIdle()
        coVerify(atLeast = 1) { logDao.insertLogIfEnabled(match { it.url == "IntentUtils" }) }
    }

    @Test
    fun `sendResult persists approval history autoSign notification and handles OutOfMemoryError`() = runTest {
        install(this)
        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        coEvery { daos.applicationDao.getByKey(any()) } returns null
        every { accountRepository.daos(acc.npub) } returns daos
        coEvery { deliverIntentResult(any(), any(), any(), any(), any(), any()) } returns true
        every { finishActivitySafely(any(), any(), any(), any()) } returns Unit

        val signed = acc.signSync<Event>(100L, 1, emptyArray(), "note body")
        val signIntentData = IntentData("d", "CallerApp", SignerType.SIGN_EVENT, "", "id-sr", null, CompressionType.NONE, ReturnType.SIGNATURE, emptyList(), acc.npub, null, signed, null)
        var removed = emptyList<IntentData>()
        IntentUtils.sendResult(
            context = context,
            account = acc,
            reply = IntentReply(signIntentData, "com.caller", signed.toJson(), signed.sig),
            approval = IntentApproval(
                rememberType = RememberType.ALWAYS,
                kind = 1,
                signPolicy = 1,
                permissions = listOf(Permission("sign_event", 1, checked = true)),
                shouldCloseApplication = true,
                autoApproved = true,
            ),
            copyToClipboard = { _, _ -> },
            onLoading = {},
            onRemoveIntentData = { list, _ -> removed = list },
        )
        advanceUntilIdle()
        assertEquals(1, removed.size)
        coVerify(atLeast = 1) { daos.permissionWriteDao.insertApplicationWithPermissions(any()) }
        coVerify(atLeast = 1) { historyDao.addHistory(any(), acc.npub) }
        verify(exactly = 1) { autoSignNotifier.notifyIfConfigured(match { it.type == SignerType.SIGN_EVENT && it.eventPreview != null }) }

        val pkIntentData = signIntentData.copy(type = SignerType.GET_PUBLIC_KEY, id = "id-pk", event = null)
        IntentUtils.sendResult(
            context = context,
            account = acc,
            reply = IntentReply(pkIntentData, "com.caller", "", acc.npub),
            approval = IntentApproval(rememberType = RememberType.NEVER, shouldCloseApplication = false),
            copyToClipboard = { _, _ -> },
            onLoading = {},
            onRemoveIntentData = { _, _ -> },
        )
        advanceUntilIdle()

        coEvery { deliverIntentResult(any(), any(), any(), any(), any(), any()) } throws OutOfMemoryError("oom")
        every { showResponseErrorDialog(any(), any()) } returns Unit
        IntentUtils.sendResult(
            context = context,
            account = acc,
            reply = IntentReply(signIntentData, "com.caller", signed.toJson(), signed.sig),
            approval = IntentApproval(rememberType = RememberType.NEVER),
            copyToClipboard = { _, _ -> },
            onLoading = {},
            onRemoveIntentData = { _, _ -> },
        )
        advanceUntilIdle()
        verify(exactly = 1) { activity.setResult(Activity.RESULT_CANCELED) }
        verify(exactly = 1) { showResponseErrorDialog(any(), any()) }
    }

    @Test
    fun `sendRejection stores rejection for package handles null key and safeReferrer catches exceptions`() = runTest {
        install(this)
        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        coEvery { daos.applicationDao.getByKey(any()) } returns null
        every { accountRepository.daos(acc.npub) } returns daos

        val data = IntentData("d", "App", SignerType.SIGN_EVENT, "", "rej1", null, CompressionType.NONE, ReturnType.SIGNATURE, emptyList(), acc.npub, null, null, null)
        var removedCount = 0
        IntentUtils.sendRejection("com.caller", acc, data, "App", RememberType.ALWAYS, {}, { list, type ->
            if (type == IntentResultType.REMOVE) removedCount += list.size
        }, kind = 1)
        coVerify(timeout = 3_000, atLeast = 1) { historyDao.addHistory(any(), acc.npub) }

        IntentUtils.sendRejection("null", acc, data.copy(id = "rej2"), "App", RememberType.NEVER, {}, { list, _ -> removedCount += list.size })
        verify(timeout = 3_000, atLeast = 2) { activity.finishAndRemoveTask() }
        assertTrue(removedCount >= 1)

        val refUri = mockk<Uri>()
        every { activity.referrer } returns refUri
        assertEquals(refUri, activity.safeReferrer())
        every { activity.referrer } throws SecurityException("denied")
        assertNull(activity.safeReferrer())
    }
}
