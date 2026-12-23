package com.greenart7c3.nostrsigner

import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.database.PermissionLookupDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.greenart7c3.nostrsigner.service.AmberUtils
import com.greenart7c3.nostrsigner.service.AutoSignNotifier
import com.greenart7c3.nostrsigner.service.EphemeralPayloadStore
import com.greenart7c3.nostrsigner.service.NativeAppMetadataCapture
import com.greenart7c3.nostrsigner.service.RemoteBunkerException
import com.greenart7c3.nostrsigner.service.consumeUploadBlocking
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.spyk
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class SignerProviderCoverageTest {
    private val appId = BuildConfig.APPLICATION_ID
    private val keyPair = KeyPair()
    private val npub = keyPair.pubKey.toNpub()
    private val peerHex = KeyPair().pubKey.toHexKey()
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var amber: Amber
    private lateinit var ctx: Context
    private lateinit var payloadStore: EphemeralPayloadStore
    private lateinit var warmup: IntentTrampolineWarmup
    private lateinit var settingsStore: SettingsStore
    private lateinit var accountRepository: AccountRepository
    private lateinit var appDao: ApplicationDao
    private lateinit var permDao: PermissionLookupDao
    private lateinit var historyDao: HistoryDao
    private lateinit var logDao: LogDao
    private lateinit var autoSignNotifier: AutoSignNotifier
    private lateinit var account: Account
    private lateinit var proxyAccount: Account

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkStatic(Binder::class, Uri::class)
            mockkStatic("com.greenart7c3.nostrsigner.service.EphemeralPayloadStoreKt")
            mockkObject(AmberLog, AccountStorage, SavedAccounts, AmberUtils, NativeAppMetadataCapture)
            mockkConstructor(MatrixCursor::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic(Binder::class, Uri::class)
            unmockkStatic("com.greenart7c3.nostrsigner.service.EphemeralPayloadStoreKt")
            unmockkObject(AmberLog, AccountStorage, SavedAccounts, AmberUtils, NativeAppMetadataCapture)
            unmockkConstructor(MatrixCursor::class)
        }
    }

    @Before
    fun setUp() {
        clearStaticMockk(Binder::class, Uri::class, Class.forName("com.greenart7c3.nostrsigner.service.EphemeralPayloadStoreKt").kotlin)
        clearMocks(AmberLog, AccountStorage, SavedAccounts, AmberUtils, NativeAppMetadataCapture, answers = true, recordedCalls = true)
        clearConstructorMockk(MatrixCursor::class)

        every { AmberLog.d(any(), any<String>()) } just runs
        every { AmberLog.d(any(), any<String>(), any()) } just runs
        every { AmberLog.w(any(), any<String>()) } just runs
        every { AmberLog.e(any(), any<String>(), any()) } just runs
        every { Binder.getCallingUid() } returns 10042
        every { NativeAppMetadataCapture.launchIfNotCaptured(any(), any(), any(), any(), any(), any()) } returns false
        every { anyConstructed<MatrixCursor>().addRow(any<Array<Any>>()) } just runs
        every { Uri.parse(any()) } answers { uriOf(firstArg()) }

        payloadStore = mockk(relaxed = true) {
            every { inlineThresholdBytes } returns 64 * 1024
        }
        warmup = mockk(relaxed = true)
        appDao = mockk(relaxed = true)
        permDao = mockk(relaxed = true) {
            every { getPermission(any(), any(), any()) } returns null
            every { getPermission(any(), any()) } returns null
            every { getPermissionAllKinds(any(), any()) } returns null
            every { getPermissionForRelay(any(), any(), any(), any()) } returns null
            every { getWildcardRelayPermission(any(), any(), any()) } returns null
            every { getSignPolicy(any()) } returns null
        }
        historyDao = mockk(relaxed = true)
        logDao = mockk(relaxed = true)
        autoSignNotifier = mockk(relaxed = true)

        val historyDb = mockk<HistoryDatabase> { every { dao() } returns historyDao }
        val logDb = mockk<LogDatabase> { every { dao() } returns logDao }
        initRepositoriesAndAccounts(historyDb, logDb)
    }

    private fun initRepositoriesAndAccounts(historyDb: HistoryDatabase, logDb: LogDatabase) {
        accountRepository = mockk(relaxed = true) {
            every { daos(any()) } returns relaxedApplicationDaos(applicationDao = appDao, permissionLookupDao = permDao)
            every { getHistoryDatabase(any()) } returns historyDb
            every { getLogDatabase(any()) } returns logDb
        }
        settingsStore = mockk(relaxed = true) {
            every { settings } returns AmberSettings()
        }
        amber = mockk(relaxed = true) {
            every { this@mockk.payloadStore } returns this@SignerProviderCoverageTest.payloadStore
            every { trampolineWarmup } returns warmup
            every { accountDatabases } returns mockk(relaxed = true) {
                every { daos(any()) } returns relaxedApplicationDaos(applicationDao = appDao, permissionLookupDao = permDao)
                every { getHistoryDatabase(any()) } returns historyDb
                every { getLogDatabase(any()) } returns logDb
            }
            every { applicationIOScope } returns scope
            every { this@mockk.autoSignNotifier } returns this@SignerProviderCoverageTest.autoSignNotifier
            every { settings } returns AmberSettings()
        }
        ctx = mockk<Context>(relaxed = true)
        every { ctx.applicationContext } returns amber
        account = spyk(Account(NostrSignerInternal(keyPair), MutableStateFlow("Alice"), MutableStateFlow(""), 1, true, scope, keyAccessCheck = {}))
        val remoteHex = KeyPair().pubKey.toHexKey()
        proxyAccount = spyk(
            Account(NostrSignerInternal(KeyPair()), MutableStateFlow("Proxy"), MutableStateFlow(""), 2, true, scope, keyAccessCheck = {}, proxy = ProxyAccountMetadata(remoteHex, emptyList(), "Bunker")),
        )
        val proxyNpub = proxyAccount.npub
        every { SavedAccounts.all(any()) } returns listOf(AccountInfo(npub, false))
        every { AccountStorage.loadSync(any(), npub) } returns account
        every { AccountStorage.loadSync(any(), proxyNpub) } returns proxyAccount
    }

    private fun uriOf(raw: String): Uri = mockk<Uri>(relaxed = true).also { u ->
        every { u.toString() } returns raw
    }

    private fun providerWith(context: Context? = ctx, caller: String? = "com.client.app"): SignerProvider = spyk(SignerProvider()) {
        every { getContext() } returns context
        every { callingPackage } returns caller
    }

    @Test
    fun `SignerProvider basic lifecycle delete insert update and openFile paths`() {
        val provider = providerWith()
        assertTrue(provider.onCreate())
        assertNull(provider.getType(uriOf("content://$appId.PING")))
        assertEquals(0, provider.update(uriOf("content://$appId.PING"), null, null, null))

        val token = "a".repeat(32)
        val newToken = "b".repeat(32)
        val payloadUri = uriOf(EphemeralPayloadStore.buildPayloadUri(appId, token))
        val collectionUri = uriOf("content://$appId.PAYLOADS")

        assertEquals(0, providerWith(context = null).delete(payloadUri, null, null))
        assertEquals(0, providerWith(caller = null).delete(payloadUri, null, null))
        assertEquals(0, provider.delete(uriOf("content://$appId.PING"), null, null))
        every { payloadStore.delete(token, 10042, "com.client.app") } returns true
        assertEquals(1, provider.delete(payloadUri, null, null))
        every { payloadStore.delete(token, 10042, "com.client.app") } returns false
        assertEquals(0, provider.delete(payloadUri, null, null))

        assertNull(providerWith(context = null).insert(collectionUri, null))
        assertNull(providerWith(caller = null).insert(collectionUri, null))
        assertNull(provider.insert(uriOf("content://$appId.PING"), null))
        every { payloadStore.allocateUpload(10042, "com.client.app") } returns newToken
        assertNotNull(provider.insert(collectionUri, null))
        every { payloadStore.allocateUpload(10042, "com.client.app") } throws IOException("full")
        assertNull(provider.insert(collectionUri, null))

        assertTrue(runCatching { providerWith(context = null).openFile(payloadUri, "r") }.exceptionOrNull() is FileNotFoundException)
        assertTrue(runCatching { providerWith(caller = null).openFile(payloadUri, "r") }.exceptionOrNull() is SecurityException)
        assertTrue(runCatching { provider.openFile(uriOf("content://$appId.PING"), "r") }.exceptionOrNull() is FileNotFoundException)

        val pfd = mockk<ParcelFileDescriptor>()
        every { payloadStore.openReadPipe(token, 10042, "com.client.app") } returns pfd
        every { payloadStore.openWritePipe(token, 10042, "com.client.app") } returns pfd
        assertSame(pfd, provider.openFile(payloadUri, "r"))
        assertSame(pfd, provider.openFile(payloadUri, "w"))
        assertSame(pfd, provider.openFile(payloadUri, "wt"))
        assertTrue(runCatching { provider.openFile(payloadUri, "rw") }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun `SignerProvider query handles missing caller staged payload errors and retainForIntent`() {
        val pingUri = uriOf("content://$appId.PING")
        assertNull(providerWith(context = null).query(pingUri, null, null, null, null))
        assertNull(providerWith(caller = null).query(pingUri, null, null, null, null))

        val provider = providerWith()
        val stagedUri = uriOf("content://$appId.SIGN_EVENT?payload_in_uri=1&retain_payload=1")
        val token1 = "1".repeat(32)
        val retainedToken = "2".repeat(32)
        val tokenUri = EphemeralPayloadStore.buildPayloadUri(appId, token1)

        assertNull(provider.query(stagedUri, null, null, null, null))
        assertNull(provider.query(stagedUri, arrayOf("invalid-uri"), null, null, null))

        every { payloadStore.consumeUploadBlocking(token1, 10042, "com.client.app") } throws SecurityException("denied")
        assertTrue(runCatching { provider.query(stagedUri, arrayOf(tokenUri), null, null, null) }.exceptionOrNull() is SecurityException)

        every { payloadStore.consumeUploadBlocking(token1, 10042, "com.client.app") } throws OutOfMemoryError("oom")
        assertNull(provider.query(stagedUri, arrayOf(tokenUri), null, null, null))

        every { payloadStore.consumeUploadBlocking(token1, 10042, "com.client.app") } throws IOException("gone")
        assertNull(provider.query(stagedUri, arrayOf(tokenUri), null, null, null))

        every { payloadStore.consumeUploadBlocking(token1, 10042, "com.client.app") } returns """{"kind":1,"content":"hi","tags":[]}""".toByteArray()
        every { payloadStore.retainUpload(10042, "com.client.app", any()) } returns retainedToken
        assertNotNull(provider.query(stagedUri, arrayOf(tokenUri, "", npub), null, null, null))

        every { payloadStore.retainUpload(10042, "com.client.app", any()) } throws IOException("disk full")
        assertNull(provider.query(stagedUri, arrayOf(tokenUri, "", npub), null, null, null))

        every { payloadStore.retainUpload(10042, "com.client.app", any()) } throws OutOfMemoryError("oom")
        assertNull(provider.query(stagedUri, arrayOf(tokenUri, "", npub), null, null, null))

        val normalUri = uriOf("content://$appId.PING")
        every { permDao.getSignPolicy("com.client.app") } throws OutOfMemoryError("oom")
        assertNull(provider.query(normalUri, arrayOf(npub), null, null, null))
    }

    @Test
    fun `SignerProviderQuery covers signEvent error paths proxy errors anon zap and unknown uri`() {
        val query = SignerProviderQuery(settingsStore, accountRepository, scope, autoSignNotifier)
        val signUri = uriOf("content://$appId.SIGN_EVENT")

        assertNull(query.query(ctx, "com.client", "com.client", uriOf("content://$appId.UNKNOWN"), null))
        assertNull(query.query(ctx, "com.client", "com.client", signUri, null))
        assertNull(query.query(ctx, "com.client", "com.client", signUri, arrayOf("{}", "", "not-a-pubkey")))
        every { AccountStorage.loadSync(ctx, npub) } returns null
        assertNull(query.query(ctx, "com.client", "com.client", signUri, arrayOf("{}", "", npub)))
        every { AccountStorage.loadSync(ctx, npub) } returns account
        assertNull(query.query(ctx, "com.client", "com.client", signUri, arrayOf("not-json", "", npub)))

        val ambiguousAuth = """{"kind":22242,"tags":[["relay","wss://a.com"],["relay","wss://b.com"]],"content":""}"""
        assertNotNull(query.query(ctx, "com.client", "com.client", signUri, arrayOf(ambiguousAuth, "", npub)))

        val anonZap = """{"kind":9734,"tags":[["anon",""]],"content":"zap"}"""
        every { permDao.getSignPolicy("com.client") } returns 2
        val signedEvent = Event("e1", keyPair.pubKey.toHexKey(), 1L, 9734, arrayOf(arrayOf("anon", "")), "zap", "sig")
        every { account.signSync<Event>(any(), any(), any(), any()) } returns signedEvent
        assertNotNull(query.query(ctx, "com.client", "com.client", signUri, arrayOf(anonZap, "", npub)))
        verify { autoSignNotifier.notifyIfConfigured(any()) }

        assertNull(query.query(ctx, "com.client", "com.client", signUri, arrayOf(anonZap, "", npub), maxCursorRowBytes = 1))

        val simpleNote = """{"kind":1,"tags":[],"content":"hi"}"""
        every { proxyAccount.signSync<Event>(any(), any(), any(), any()) } throws RemoteBunkerException("remote fail")
        assertNotNull(query.query(ctx, "com.client", "com.client", signUri, arrayOf(simpleNote, "", proxyAccount.npub)))
        coVerify { logDao.insertLogIfEnabled(any()) }

        every { proxyAccount.signSync<Event>(any(), any(), any(), any()) } throws SecurityException("locked")
        assertNotNull(query.query(ctx, "com.client", "com.client", signUri, arrayOf(simpleNote, "", proxyAccount.npub)))

        every { account.signSync<Event>(any(), any(), any(), any()) } throws SecurityException("locked")
        assertNull(query.query(ctx, "com.client", "com.client", signUri, arrayOf(simpleNote, "", npub)))

        every { account.signSync<Event>(any(), any(), any(), any()) } throws OutOfMemoryError("oom")
        assertNull(query.query(ctx, "com.client", "com.client", signUri, arrayOf(simpleNote, "", npub)))
    }

    @Test
    fun `SignerProviderQuery covers crypto v3 psbt and ping fallback branches`() {
        val query = SignerProviderQuery(settingsStore, accountRepository, scope, autoSignNotifier)
        val v3EncryptUri = uriOf("content://$appId.NIP44_V3_ENCRYPT")
        val v3DecryptUri = uriOf("content://$appId.NIP44_V3_DECRYPT")
        val nip04DecryptUri = uriOf("content://$appId.NIP04_DECRYPT")
        val psbtUri = uriOf("content://$appId.SIGN_PSBT")
        val pingUri = uriOf("content://$appId.PING")

        assertNotNull(query.query(ctx, "com.client", "com.client", v3EncryptUri, arrayOf("hello", peerHex, proxyAccount.npub, "1", "scope")))
        assertNotNull(query.query(ctx, "com.client", "com.client", v3EncryptUri, arrayOf("hello", peerHex, npub, "not-an-int", "scope")))

        val acceptV3 = ApplicationPermissionsEntity(
            id = 1,
            pkKey = "com.client",
            type = SignerType.NIP44_V3_ENCRYPT.name,
            kind = 1,
            acceptable = true,
            rememberType = 4,
            acceptUntil = TimeUtils.now() + 3600,
            rejectUntil = 0,
        )
        every { permDao.getPermission("com.client", SignerType.NIP44_V3_ENCRYPT.name, 1) } returns acceptV3
        coEvery { AmberUtils.encryptOrDecryptData(any(), SignerType.NIP44_V3_ENCRYPT, account, peerHex, 1, "scope") } returns "v3-cipher"
        assertNotNull(query.query(ctx, "com.client", "com.client", v3EncryptUri, arrayOf("hello", peerHex, npub, "1", "scope")))

        val acceptV3DecAll = acceptV3.copy(type = SignerType.NIP44_V3_DECRYPT.name, kind = null)
        every { permDao.getPermissionAllKinds("com.client", SignerType.NIP44_V3_DECRYPT.name) } returns acceptV3DecAll
        coEvery { AmberUtils.encryptOrDecryptData(any(), SignerType.NIP44_V3_DECRYPT, account, peerHex, 1, "scope") } throws RuntimeException("bad tag")
        assertNotNull(query.query(ctx, "com.client", "com.client", v3DecryptUri, arrayOf("cipher", peerHex, npub, "1", "scope")))

        val acceptNip4 = acceptV3.copy(type = "NIP", kind = 4)
        every { permDao.getPermission("com.client", "NIP", 4) } returns acceptNip4
        coEvery { AmberUtils.encryptOrDecryptData(any(), SignerType.NIP04_DECRYPT, account, peerHex, null, "") } returns "plain"
        assertNotNull(query.query(ctx, "com.client", "com.client", nip04DecryptUri, arrayOf("cipher", peerHex, npub)))

        assertNull(query.query(ctx, "com.client", "com.client", psbtUri, null))
        every { permDao.getSignPolicy("com.client") } returns 2
        coEvery { account.signPsbt("psbt-hex") } returns "signed-psbt"
        assertNotNull(query.query(ctx, "com.client", "com.client", psbtUri, arrayOf("psbt-hex", "", npub)))
        coEvery { account.signPsbt("psbt-err") } throws RuntimeException("bad psbt")
        assertNull(query.query(ctx, "com.client", "com.client", psbtUri, arrayOf("psbt-err", "", npub)))
        coEvery { proxyAccount.signPsbt("psbt-bunker") } throws RemoteBunkerException("timeout")
        assertNotNull(query.query(ctx, "com.client", "com.client", psbtUri, arrayOf("psbt-bunker", "", proxyAccount.npub)))
        coEvery { proxyAccount.signPsbt("psbt-other") } throws RuntimeException("err")
        assertNotNull(query.query(ctx, "com.client", "com.client", psbtUri, arrayOf("psbt-other", "", proxyAccount.npub)))

        every { appDao.getByKeySyncRaw("com.client") } returns mockk<ApplicationWithPermissions>(relaxed = true)
        assertNotNull(query.query(ctx, "com.client", "com.client", pingUri, null))
        every { appDao.getByKeySyncRaw("com.client") } returns null
        every { AccountStorage.loadSync(ctx) } returns proxyAccount
        assertNotNull(query.query(ctx, "com.client", "com.client", pingUri, null))
        every { AccountStorage.loadSync(ctx) } returns null
        every { SavedAccounts.all(ctx) } returns listOf(AccountInfo(proxyAccount.npub, false))
        assertNotNull(query.query(ctx, "com.client", "com.client", pingUri, null))
    }
}
