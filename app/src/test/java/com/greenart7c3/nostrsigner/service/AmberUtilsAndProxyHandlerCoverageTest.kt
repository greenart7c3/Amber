package com.greenart7c3.nostrsigner.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.core.graphics.drawable.toBitmap
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.BoundedBackgroundWriter
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AccountCrypto
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.ReturnType
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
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
import kotlin.io.encoding.Base64
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class AmberUtilsAndProxyHandlerCoverageTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var pm: PackageManager
    private lateinit var activity: Activity
    private lateinit var accountRepository: AccountRepository
    private lateinit var historyDao: HistoryDao
    private lateinit var logDao: LogDao

    companion object {
        private const val DRAWABLE_KT = "androidx.core.graphics.drawable.DrawableKt"

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, AccountStorage)
            mockkStatic(DRAWABLE_KT)
            mockkStatic(Uri::class)
            mockkConstructor(Intent::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(Intent::class)
            unmockkStatic(Uri::class)
            unmockkStatic(DRAWABLE_KT)
            unmockkObject(AmberLog, AccountStorage)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, AccountStorage, answers = true, recordedCalls = true)
        clearStaticMockk(
            Class.forName(DRAWABLE_KT).kotlin,
            Uri::class,
        )
        clearConstructorMockk(Intent::class)
        NativeAppMetadataCapture.clear()

        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { Uri.encode(any()) } answers { firstArg() }
        every { Uri.parse(any()) } returns mockk(relaxed = true)
        every { anyConstructed<Intent>().putExtra(any<String>(), any<String>()) } answers { self as Intent }
        every { anyConstructed<Intent>().putExtra(any<String>(), any<Boolean>()) } answers { self as Intent }
        every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().setData(any()) } answers { self as Intent }

        pm = mockk(relaxed = true)
        val appInfo = mockk<ApplicationInfo>(relaxed = true)
        every { pm.getApplicationInfo(any<String>(), any<Int>()) } returns appInfo
        every { pm.getApplicationLabel(any()) } returns "ProxyApp"
        context = mockk(relaxed = true)
        every { context.packageManager } returns pm
        every { context.filesDir } returns tempFolder.root
        activity = mockk(relaxed = true)
        historyDao = mockk(relaxed = true)
        logDao = mockk(relaxed = true)
        val historyDb = mockk<HistoryDatabase>(relaxed = true) { every { dao() } returns historyDao }
        val logDb = mockk<LogDatabase>(relaxed = true) { every { dao() } returns logDao }
        accountRepository = mockk(relaxed = true) {
            every { getHistoryDatabase(any()) } returns historyDb
            every { getLogDatabase(any()) } returns logDb
            every { daos(any()) } returns relaxedApplicationDaos()
        }
    }

    @After
    fun tearDown() {
        NativeAppMetadataCapture.clear()
        LocalKeyAccountIndex.replaceAll(emptyMap())
    }

    @Test
    fun `AmberUtils encryptOrDecryptData covers all algorithms and missing kind errors`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val peer = KeyPair().pubKey.toHexKey()

        val c04 = AmberUtils.encryptOrDecryptData("hello04", SignerType.NIP04_ENCRYPT, acc, peer)!!
        assertEquals("hello04", AmberUtils.encryptOrDecryptData(c04, SignerType.NIP04_DECRYPT, acc, peer))

        val c44 = AmberUtils.encryptOrDecryptData("hello44", SignerType.NIP44_ENCRYPT, acc, peer)!!
        assertEquals("hello44", AmberUtils.encryptOrDecryptData(c44, SignerType.NIP44_DECRYPT, acc, peer))

        val plainB64 = Base64.encode("v3secret".toByteArray())
        val cV3 = AmberUtils.encryptOrDecryptData(plainB64, SignerType.NIP44_V3_ENCRYPT, acc, peer, nip44v3Kind = 4, nip44v3Scope = "dm")!!
        assertEquals(plainB64, AmberUtils.encryptOrDecryptData(cV3, SignerType.NIP44_V3_DECRYPT, acc, peer, nip44v3Kind = 4, nip44v3Scope = "dm"))

        assertTrue(runCatching { AmberUtils.encryptOrDecryptData(plainB64, SignerType.NIP44_V3_ENCRYPT, acc, peer) }.isFailure)
        assertTrue(runCatching { AmberUtils.encryptOrDecryptData(cV3, SignerType.NIP44_V3_DECRYPT, acc, peer) }.isFailure)

        val mockAcc = mockk<Account>(relaxed = true) {
            coEvery { decryptZapEvent("zap") } returns "decrypted-zap"
        }
        assertEquals("decrypted-zap", AmberUtils.encryptOrDecryptData("zap", SignerType.DECRYPT_ZAP_EVENT, mockAcc, peer))
    }

    @Test
    fun `AmberUtils sendBunkerError permissions helpers and whitelist checks work`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val responder = mockk<BunkerResponder>(relaxed = true)
        val req = AmberBunkerRequest(BunkerRequestPing("e1"), "lk", emptyList(), acc.npub, "", false, "App", null, null, EncryptionType.NIP44, false)
        val relay = NormalizedRelayUrl("wss://r.test/")

        coEvery { responder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any()) } answers { arg<(Boolean) -> Unit>(5)(true) }
        AmberUtils.sendBunkerError(responder, acc, req, listOf(relay), closeApplication = true, onLoading = {})
        verify(exactly = 1) { responder.finishRequest(req, true, true) }

        var loading = true
        coEvery { responder.sendBunkerResponse(any(), any(), any(), any(), any(), any(), any()) } answers { arg<(Boolean) -> Unit>(5)(false) }
        AmberUtils.sendBunkerError(responder, acc, req, listOf(relay), closeApplication = false, onLoading = { loading = it })
        assertFalse(loading)

        val daos = relaxedApplicationDaos()
        val app = ApplicationWithPermissions(
            ApplicationEntity("k", "App", emptyList(), "", "", "", acc.hexKey, true, "", false, 0, true, 0L, 0L),
            mutableListOf(),
        )
        AmberUtils.configureSignPolicy(app, 1, "k", listOf(Permission("sign_event", 1, checked = true)))
        assertEquals(1, app.application.signPolicy)
        AmberUtils.acceptPermission(app, "k", SignerType.PING, null, RememberType.ALWAYS)
        AmberUtils.acceptOrRejectPermission(app, "k", SignerType.SIGN_EVENT, 1, false, RememberType.ONE_MINUTE, "", null, dao = daos.permissionWriteDao)
        coVerify(exactly = 1) { daos.permissionWriteDao.insertApplicationWithPermissions(app) }

        assertEquals("short", "short".toShortenHex())
        assertEquals("01234567:89abcdef", "012345670000000089abcdef".toShortenHex())
        assertTrue(isPrivateEvent(9734, arrayOf(arrayOf("anon", "1"))))
        assertFalse(isPrivateEvent(1, emptyArray()))
        assertFalse(isCrossAccountSignEvent("", acc.hexKey, 1, emptyArray(), emptyList()))
        assertTrue(isCrossAccountSignEvent("aa".repeat(32), acc.hexKey, 1, emptyArray(), emptyList()))
        assertEquals(RememberType.ALWAYS, signRememberType(1, false, "", RememberType.ALWAYS))
        assertEquals(RememberType.NEVER, signRememberType(22242, false, "", RememberType.ALWAYS))
        assertEquals(RememberType.ALWAYS, relayAuthRememberType(true, "", RememberType.ALWAYS))
        assertFalse(isBlockedByAuthWhitelist(null, listOf("allowed.test")))
        val authEv = Event("id", acc.hexKey, 1L, 22242, arrayOf(arrayOf("relay", "wss://blocked.test")), "", "")
        assertTrue(isBlockedByAuthWhitelist(authEv, listOf("allowed.test")))
    }

    @Test
    fun `ProxyIntentHandler forwards all supported operations handles callbacks errors and rejections`() = runTest {
        ProxyIntentHandler.install(accountRepository, this) { activity }
        IntentUtils.install(accountRepository, this, mockk(relaxed = true)) { activity }
        val daos = relaxedApplicationDaos()
        coEvery { daos.applicationDao.getByKey(any()) } returns null
        every { accountRepository.daos(any()) } returns daos

        val nonProxy = newTestAccount(backgroundScope)
        val baseIntent = IntentData("payload", "App", SignerType.PING, "peer", "id1", null, CompressionType.NONE, ReturnType.SIGNATURE, emptyList(), "", null, null, null)
        assertFalse(ProxyIntentHandler.handle(context, nonProxy, baseIntent, "com.app"))

        val crypto = mockk<AccountCrypto>(relaxed = true) {
            coEvery { nip04Encrypt(any(), any()) } returns "enc04"
            coEvery { nip44Encrypt(any(), any()) } returns "enc44"
            coEvery { nip04Decrypt(any(), any()) } returns "dec04"
            coEvery { nip44Decrypt(any(), any()) } returns "dec44"
        }
        val signedEv = Event("sid", "aa".repeat(32), 10L, 1, emptyArray(), "hi", "sig123")
        val proxyAcc = mockk<Account>(relaxed = true) {
            every { isProxy } returns true
            every { npub } returns "npub1proxy"
            every { hexKey } returns "aa".repeat(32)
            every { this@mockk.crypto } returns crypto
            every { signSync<Event>(any(), any(), any(), any()) } returns signedEv
            coEvery { signPsbt(any()) } returns "signed-psbt"
            coEvery { decryptZapEvent(any()) } returns "zap-plain"
        }

        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.NIP44_V3_ENCRYPT), "com.app"))
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.GET_PUBLIC_KEY), "com.app"))
        assertFalse(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.GET_PUBLIC_KEY, currentAccount = nonProxy.npub), "com.app"))
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.PING), "com.app"))
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.SIGN_EVENT, event = signedEv), "com.app"))
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.SIGN_PSBT), "com.app"))
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.NIP04_ENCRYPT), "com.app"))
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.NIP44_ENCRYPT), "com.app"))
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.NIP04_DECRYPT), "com.app"))
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.NIP44_DECRYPT), "com.app"))
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.DECRYPT_ZAP_EVENT), "com.app"))
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.PING, callBackUrl = "https://cb.test/?r="), null))
        verify(atLeast = 1) { context.startActivity(any()) }

        coEvery { proxyAcc.signPsbt(any()) } throws IllegalStateException("remote down")
        assertTrue(ProxyIntentHandler.handle(context, proxyAcc, baseIntent.copy(type = SignerType.SIGN_PSBT), "com.app"))
        advanceUntilIdle()
        coVerify(atLeast = 1) { logDao.insertLogIfEnabled(match { it.type == "bunker proxy intent" }) }
        coVerify(atLeast = 1) { historyDao.addHistory(any(), "npub1proxy") }
    }

    @Test
    fun `NativeAppMetadataCapture AppIconStore ApplicationNameCache LocalKeyAccountIndex and MultiEventScreenIntents`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val daos = relaxedApplicationDaos()
        val entity = ApplicationEntity("com.test", "", emptyList(), "", "", "", acc.hexKey, true, "", false, 0, true, 0L, 0L)
        coEvery { daos.applicationDao.getByKeyRaw("com.test") } returns ApplicationWithPermissions(entity, mutableListOf())
        every { accountRepository.daos(acc.npub) } returns daos

        val bitmap = mockk<Bitmap>(relaxed = true) {
            every { compress(any(), any(), any()) } returns true
        }
        val drawable = mockk<Drawable>(relaxed = true)
        every { pm.getApplicationIcon("com.test") } returns drawable
        every { drawable.toBitmap(any(), any(), any()) } returns bitmap

        val limiter = BoundedBackgroundWriter(4)
        assertFalse(NativeAppMetadataCapture.isCapturedOrInFlight(acc.npub, "com.test"))
        assertTrue(NativeAppMetadataCapture.launchIfNotCaptured(this, limiter, accountRepository, context, acc, "com.test"))
        advanceUntilIdle()
        assertTrue(NativeAppMetadataCapture.isCapturedOrInFlight(acc.npub, "com.test"))
        coVerify(exactly = 1) { daos.applicationWriteDao.updateNameAndIcon("com.test", "ProxyApp", any()) }

        val iconPath = AppIconStore.resolveIconPath(context, "com.test")
        assertNotNull(iconPath)
        assertTrue(AppIconStore.isStoredIcon(context, iconPath!!))
        assertFalse(AppIconStore.isStoredIcon(context, "/etc/passwd"))

        ApplicationNameCache["${acc.npub}-k1"] = "App1"
        ApplicationNameCache["other-k2"] = "App2"
        assertEquals("App1", ApplicationNameCache["${acc.npub}-k1"])
        ApplicationNameCache.clearForAccount(acc.npub)
        assertNull(ApplicationNameCache["${acc.npub}-k1"])
        assertEquals("App2", ApplicationNameCache["other-k2"])

        LocalKeyAccountIndex.replaceAll(mapOf("pub1" to LocalKeyAccountIndex.Match("npub1", "priv1")))
        assertEquals("npub1", LocalKeyAccountIndex.lookup("pub1")?.npub)
        assertEquals(setOf("pub1"), LocalKeyAccountIndex.localPubKeys())

        MultiEventScreenIntents.checkedStates["k"] = true
        MultiEventScreenIntents.rememberType = RememberType.ALWAYS
        assertEquals(true, MultiEventScreenIntents.checkedStates["k"])
        assertEquals(RememberType.ALWAYS, MultiEventScreenIntents.rememberType)
    }
}
