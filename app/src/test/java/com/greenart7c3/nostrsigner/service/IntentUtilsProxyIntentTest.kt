package com.greenart7c3.nostrsigner.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Browser
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.RELAY_AUTH_KIND
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_FULLY_TRUST
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_MANUAL
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.HistoryEntity
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.EventEncryptedDataKind
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.PrivateZapEncryptedDataKind
import com.greenart7c3.nostrsigner.models.ReturnType
import com.greenart7c3.nostrsigner.models.TagArrayEncryptedDataKind
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class IntentUtilsProxyIntentTest {
    private val context = mockk<Context>(relaxed = true)
    private lateinit var settingsStore: SettingsStore
    private lateinit var accountRepository: AccountRepository
    private lateinit var applicationDao: ApplicationDao
    private lateinit var permissionWriteDao: PermissionWriteDao
    private lateinit var historyDao: HistoryDao
    private lateinit var proxyAccount: Account
    private lateinit var normalAccount: Account

    companion object {
        private val HEX = "ab".repeat(32)
        private val PROXY_NPUB = HEX.hexToByteArray().toNpub()
        private const val CALLER = "com.amethyst"
        private const val WHITELISTED_HOST = "relay.example.com"
    }

    @Before
    fun setUp() {
        mockkObject(AmberLog)
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.d(any(), any(), any()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any(), any()) } returns Unit

        settingsStore = mockk()
        every { settingsStore.settings } returns AmberSettings()

        historyDao = mockk<HistoryDao>(relaxed = true)
        val historyDatabase = mockk<HistoryDatabase>()
        every { historyDatabase.dao() } returns historyDao

        applicationDao = mockk()
        permissionWriteDao = mockk()
        accountRepository = mockk()
        every { accountRepository.getLogDatabase(any()) } returns mockk(relaxed = true)
        every { accountRepository.getHistoryDatabase(any()) } returns historyDatabase
        every { accountRepository.daos(any()) } returns ApplicationDaos(
            applicationDao = applicationDao,
            applicationListDao = mockk(relaxed = true),
            applicationWriteDao = mockk(relaxed = true),
            permissionLookupDao = mockk(relaxed = true),
            permissionWriteDao = permissionWriteDao,
            permissionMaintenanceDao = mockk(relaxed = true),
        )
        val payloadStore = mockk<EphemeralPayloadStore>(relaxed = true)
        every { payloadStore.inlineThresholdBytes } returns EphemeralPayloadStore.INLINE_THRESHOLD_BYTES
        IntentUtils.install(
            accounts = accountRepository,
            scope = CoroutineScope(Dispatchers.Unconfined),
            payloadStore = payloadStore,
            mainActivity = { null },
        )
        ProxyIntentHandler.install(
            settings = settingsStore,
            accounts = accountRepository,
            scope = CoroutineScope(Dispatchers.Unconfined),
            mainActivity = { null },
        )

        proxyAccount = mockk(relaxed = true)
        every { proxyAccount.isProxy } returns true
        every { proxyAccount.npub } returns PROXY_NPUB
        every { proxyAccount.hexKey } returns HEX
        every { proxyAccount.signPolicy } returns 2

        normalAccount = mockk(relaxed = true)
        every { normalAccount.isProxy } returns false

        coEvery { applicationDao.getByKey(any()) } returns null
    }

    @After
    fun tearDown() {
        ProxyIntentHandler.certResolver = CallerCertVerifier
        IntentUtils.certResolver = CallerCertVerifier
        IntentUtils.clearInvalidIntents()
        IntentUtils.clear()
        unmockkAll()
    }

    private fun mockIntent(
        dataString: String,
        extrasMap: Map<String, String?> = emptyMap(),
    ): Intent {
        val dataUri = mockk<Uri>()
        every { dataUri.toString() } returns dataString
        val bundle = mockk<Bundle>()
        every { bundle.getString(any()) } answers { extrasMap[firstArg<String>()] }
        return mockk(relaxed = true) {
            every { data } returns dataUri
            every { this@mockk.dataString } returns dataString
            every { extras } returns bundle
            every { getStringExtra(any()) } answers { extrasMap[firstArg<String>()] }
        }
    }

    private fun intentData(
        type: SignerType = SignerType.GET_PUBLIC_KEY,
        currentAccount: String = PROXY_NPUB,
        data: String = "",
        callBackUrl: String? = null,
        event: Event? = null,
        encryptedData: com.greenart7c3.nostrsigner.models.EncryptedDataKind? = null,
    ) = IntentData(
        data = data,
        name = "Amethyst",
        type = type,
        pubKey = HEX,
        id = "id-1",
        callBackUrl = callBackUrl,
        compression = CompressionType.NONE,
        returnType = ReturnType.SIGNATURE,
        permissions = null,
        currentAccount = currentAccount,
        route = null,
        event = event,
        encryptedData = encryptedData,
    )

    private fun relayAuthEvent(relayUrl: String, sig: String = "") = Event(
        id = "11".repeat(32),
        pubKey = HEX,
        createdAt = 1_700_000_000L,
        kind = RELAY_AUTH_KIND,
        tags = arrayOf(arrayOf("relay", relayUrl)),
        content = "",
        sig = sig,
    )

    @Test
    fun `proxy get_public_key intent is answered and saves the app`() = runBlocking {
        val captured = slot<ApplicationWithPermissions>()
        coEvery { permissionWriteDao.insertApplicationWithPermissions(capture(captured)) } returns Unit

        val handled = ProxyIntentHandler.handle(context, proxyAccount, intentData(), CALLER)

        assertTrue(handled)
        val saved = captured.captured
        assertEquals(CALLER, saved.application.key)
        assertEquals(HEX, saved.application.pubKey)
        assertEquals(2, saved.application.signPolicy)
        assertTrue(saved.application.isConnected)
        assertTrue(saved.permissions.any { it.type == "GET_PUBLIC_KEY" && it.acceptable })
        coVerify(exactly = 1) { permissionWriteDao.insertApplicationWithPermissions(any()) }
    }

    @Test
    fun `proxy get_public_key targeting another account is not handled`() = runBlocking {
        val handled = ProxyIntentHandler.handle(
            context,
            proxyAccount,
            intentData(currentAccount = "npub1other"),
            CALLER,
        )

        assertFalse(handled)
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
    }

    @Test
    fun `non-proxy account falls through to the approval flow`() = runBlocking {
        val handled = ProxyIntentHandler.handle(context, normalAccount, intentData(), CALLER)

        assertFalse(handled)
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
    }

    @Test
    fun `get_public_key targeting a proxy account is handled even when another account is active`() = runBlocking {
        mockkObject(AccountStorage)
        every { AccountStorage.loadSync(any(), eq(PROXY_NPUB)) } returns proxyAccount
        val captured = slot<ApplicationWithPermissions>()
        coEvery { permissionWriteDao.insertApplicationWithPermissions(capture(captured)) } returns Unit

        val handled = ProxyIntentHandler.handle(context, normalAccount, intentData(), CALLER)

        assertTrue(handled)
        assertEquals(CALLER, captured.captured.application.key)
        assertTrue(captured.captured.permissions.any { it.type == "GET_PUBLIC_KEY" && it.acceptable })
        coVerify(exactly = 1) { permissionWriteDao.insertApplicationWithPermissions(any()) }
    }

    @Test
    fun `request targeting a non-proxy account is not hijacked when a proxy account is active`() = runBlocking {
        val otherNpub = "cd".repeat(32).hexToByteArray().toNpub()
        mockkObject(AccountStorage)
        every { AccountStorage.loadSync(any(), eq(otherNpub)) } returns normalAccount

        val handled = ProxyIntentHandler.handle(
            context,
            proxyAccount,
            intentData(type = SignerType.SIGN_EVENT, currentAccount = otherNpub),
            CALLER,
        )

        assertFalse(handled)
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
    }

    @Test
    fun `web deeplink without package name is not handled by proxy passthrough`() = runBlocking {
        val unsigned = Event("11".repeat(32), HEX, 1_700_000_000L, 1, emptyArray(), "hello", "")
        val request = intentData(
            type = SignerType.SIGN_EVENT,
            callBackUrl = "https://attacker.invalid/cb?sig=",
            event = unsigned,
        )

        assertFalse(ProxyIntentHandler.handle(context, proxyAccount, request, null))
        assertFalse(ProxyIntentHandler.handle(context, proxyAccount, request, "   "))

        verify(exactly = 0) { proxyAccount.signSync<Event>(any(), any(), any(), any()) }
        verify(exactly = 0) { context.startActivity(any()) }
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
    }

    @Test
    fun `proxy intent rejects non-whitelisted relay auth without signing remotely`() = runBlocking {
        every { settingsStore.settings } returns AmberSettings(authWhitelist = listOf(WHITELISTED_HOST))
        val historySlot = slot<List<HistoryEntity>>()
        coEvery { historyDao.addHistory(capture(historySlot), PROXY_NPUB) } returns Unit
        val request = intentData(
            type = SignerType.SIGN_EVENT,
            data = """{"kind":22242,"tags":[["relay","wss://evil.example.com"]],"content":""}""",
            event = relayAuthEvent("wss://evil.example.com"),
        )

        val handled = ProxyIntentHandler.handle(context, proxyAccount, request, CALLER)

        assertTrue(handled)
        verify(exactly = 0) { proxyAccount.signSync<Event>(any(), any(), any(), any()) }
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
        assertEquals(1, historySlot.captured.size)
        assertFalse(historySlot.captured.first().accepted)
        assertEquals(RELAY_AUTH_KIND, historySlot.captured.first().kind)
    }

    @Test
    fun `proxy intent rejection respects privacyMode`() = runBlocking {
        every { settingsStore.settings } returns AmberSettings(
            authWhitelist = listOf(WHITELISTED_HOST),
            privacyMode = true,
        )
        val request = intentData(
            type = SignerType.SIGN_EVENT,
            event = relayAuthEvent("wss://evil.example.com"),
        )

        val handled = ProxyIntentHandler.handle(context, proxyAccount, request, CALLER)

        assertTrue(handled)
        verify(exactly = 0) { proxyAccount.signSync<Event>(any(), any(), any(), any()) }
        coVerify(exactly = 0) { historyDao.addHistory(any(), any()) }
    }

    @Test
    fun `proxy intent signs whitelisted relay auth remotely`() = runBlocking {
        every { settingsStore.settings } returns AmberSettings(authWhitelist = listOf(WHITELISTED_HOST))
        val signed = relayAuthEvent("wss://$WHITELISTED_HOST", sig = "ef".repeat(64))
        every { proxyAccount.signSync<Event>(any(), RELAY_AUTH_KIND, any(), any()) } returns signed
        coEvery { permissionWriteDao.insertApplicationWithPermissions(any()) } returns Unit
        val request = intentData(
            type = SignerType.SIGN_EVENT,
            event = relayAuthEvent("wss://$WHITELISTED_HOST"),
        )

        val handled = ProxyIntentHandler.handle(context, proxyAccount, request, CALLER)

        assertTrue(handled)
        verify(exactly = 1) { proxyAccount.signSync<Event>(any(), RELAY_AUTH_KIND, any(), any()) }
    }

    @Test
    fun `signEventIfNeeded signs unsigned proxy events and leaves signed or local events untouched`() {
        val unsigned = Event("11".repeat(32), HEX, 1_700_000_000L, 1, emptyArray(), "hi", "")
        val signed = Event("11".repeat(32), HEX, 1_700_000_000L, 1, emptyArray(), "hi", "ef".repeat(64))
        every { proxyAccount.signSync<Event>(1_700_000_000L, 1, any(), "hi") } returns signed

        assertSame(signed, signEventIfNeeded(proxyAccount, unsigned))
        assertSame(signed, signEventIfNeeded(proxyAccount, signed))
        assertSame(unsigned, signEventIfNeeded(normalAccount, unsigned))

        verify(exactly = 1) { proxyAccount.signSync<Event>(any(), any(), any(), any()) }
        verify(exactly = 0) { normalAccount.signSync<Event>(any(), any(), any(), any()) }
    }

    @Test
    fun `encryptOrDecryptIfNeeded runs remotely only for proxy requests with empty result`() = runBlocking {
        mockkObject(AmberUtils)
        coEvery { AmberUtils.encryptOrDecryptData("plain", SignerType.NIP44_ENCRYPT, proxyAccount, HEX, null, "") } returns "cipher"
        coEvery { AmberUtils.encryptOrDecryptData("cipher", SignerType.NIP44_DECRYPT, proxyAccount, HEX, null, "") } returns "decrypted"
        coEvery { AmberUtils.encryptOrDecryptData("zap", SignerType.DECRYPT_ZAP_EVENT, proxyAccount, HEX, null, "") } returns "zap-plain"

        val encryptRequest = intentData(
            type = SignerType.NIP44_ENCRYPT,
            data = "plain",
            encryptedData = ClearTextEncryptedDataKind("plain", ""),
        )
        val encrypted = encryptOrDecryptIfNeeded(proxyAccount, encryptRequest)
        assertEquals("cipher", encrypted.encryptedData?.result)
        assertTrue(encrypted.encryptedData is ClearTextEncryptedDataKind)

        val decryptRequest = intentData(type = SignerType.NIP44_DECRYPT, data = "cipher")
        val decrypted = encryptOrDecryptIfNeeded(proxyAccount, decryptRequest)
        assertEquals("decrypted", decrypted.encryptedData?.result)

        val zapRequest = intentData(type = SignerType.DECRYPT_ZAP_EVENT, data = "zap")
        val zapDecrypted = encryptOrDecryptIfNeeded(proxyAccount, zapRequest)
        assertTrue(zapDecrypted.encryptedData is PrivateZapEncryptedDataKind)
        assertEquals("zap-plain", zapDecrypted.encryptedData?.result)

        assertSame(encrypted, encryptOrDecryptIfNeeded(proxyAccount, encrypted))
        assertSame(decryptRequest, encryptOrDecryptIfNeeded(normalAccount, decryptRequest))

        coVerify(exactly = 3) { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `encryptOrDecryptIfNeeded throws RemoteBunkerException when decrypt returns null`() = runBlocking {
        mockkObject(AmberUtils)
        coEvery { AmberUtils.encryptOrDecryptData("zap", SignerType.DECRYPT_ZAP_EVENT, proxyAccount, HEX, null, "") } returns null
        val zapRequest = intentData(type = SignerType.DECRYPT_ZAP_EVENT, data = "zap")

        try {
            encryptOrDecryptIfNeeded(proxyAccount, zapRequest)
            fail("Expected RemoteBunkerException")
        } catch (e: RemoteBunkerException) {
            assertEquals("Could not decrypt the message", e.message)
        }
    }

    @Test
    fun `localEncryptPreviewOf classifies event tag array and clear text without remote calls`() {
        val sealJson = """{"id":"${"11".repeat(32)}","pubkey":"$HEX","created_at":1700000000,"kind":13,"tags":[],"content":"ciphertext","sig":"${"22".repeat(64)}"}"""
        val eventPreview = localEncryptPreviewOf(sealJson, sealJson)
        assertTrue(eventPreview is EventEncryptedDataKind)
        assertEquals("", eventPreview.result)
        assertEquals(null, (eventPreview as EventEncryptedDataKind).sealEncryptedDataKind)

        val tagPreview = localEncryptPreviewOf("""[["p","$HEX"]]""", """[["p","$HEX"]]""")
        assertTrue(tagPreview is TagArrayEncryptedDataKind)
        assertEquals("", tagPreview.result)

        val textPreview = localEncryptPreviewOf("hello", "hello")
        assertTrue(textPreview is ClearTextEncryptedDataKind)
        assertEquals("hello", (textPreview as ClearTextEncryptedDataKind).text)
        assertEquals("", textPreview.result)

        var parseErrorCalled = false
        val malformedPreview = localEncryptPreviewOf("{not json", "{not json") { parseErrorCalled = true }
        assertTrue(parseErrorCalled)
        assertTrue(malformedPreview is ClearTextEncryptedDataKind)
        assertEquals("", malformedPreview.result)
    }

    @Test
    fun `getIntentData drops web proxy ping for both null package and browser application id extra`() = runBlocking {
        val uriIntent = mockIntent(
            dataString = "nostrsigner:?type=ping",
            extrasMap = mapOf("id" to "ping-uri"),
        )
        val browserExtraIntent = mockIntent(
            dataString = "nostrsigner:",
            extrasMap = mapOf(
                "id" to "ping-browser-extra",
                "type" to "ping",
                Browser.EXTRA_APPLICATION_ID to "com.android.chrome",
            ),
        )

        assertNull(IntentUtils.getIntentData(context, uriIntent, null, null, proxyAccount))
        assertNull(IntentUtils.getIntentData(context, browserExtraIntent, "com.android.chrome", null, proxyAccount))
    }

    @Test
    fun `getIntentData rejects web proxy nip44 v3 and keeps native proxy nip44 v3 for ProxyIntentHandler`() = runBlocking {
        val v3BrowserIntent = mockIntent(
            dataString = "nostrsigner:aGVsbG8=",
            extrasMap = mapOf(
                "id" to "v3-web",
                "type" to "nip44v3_encrypt",
                "pubKey" to HEX,
                "kind" to "30078",
                Browser.EXTRA_APPLICATION_ID to "com.android.chrome",
            ),
        )
        val v3NativeIntent = mockIntent(
            dataString = "nostrsigner:aGVsbG8=",
            extrasMap = mapOf(
                "id" to "v3-native",
                "type" to "nip44v3_encrypt",
                "pubKey" to HEX,
                "kind" to "30078",
            ),
        )

        val parsedWeb = IntentUtils.getIntentData(context, v3BrowserIntent, "com.android.chrome", null, proxyAccount)
        val parsedNative = IntentUtils.getIntentData(context, v3NativeIntent, CALLER, null, proxyAccount)

        assertNull(parsedWeb)
        assertEquals(1, IntentUtils.invalidIntents.replayCache.size)
        assertTrue(IntentUtils.invalidIntents.replayCache.first().message.contains("NIP-44 v3"))
        assertNotNull(parsedNative)
        assertEquals(SignerType.NIP44_V3_ENCRYPT, parsedNative?.type)
    }

    @Test
    fun `getIntentData builds local preview for web proxy encrypt and null preview for web proxy decrypt without remote calls`() = runBlocking {
        mockkObject(AmberUtils)
        val encryptIntent = mockIntent(
            dataString = "nostrsigner:hello%20proxy?type=nip44_encrypt&pubKey=$HEX",
            extrasMap = mapOf("id" to "web-enc"),
        )
        val browserExtraEncryptIntent = mockIntent(
            dataString = "nostrsigner:hello",
            extrasMap = mapOf(
                "id" to "browser-extra-enc",
                "type" to "nip44_encrypt",
                "pubKey" to HEX,
                Browser.EXTRA_APPLICATION_ID to "com.android.chrome",
            ),
        )
        val decryptIntent = mockIntent(
            dataString = "nostrsigner:ciphertext?type=nip44_decrypt&pubKey=$HEX",
            extrasMap = mapOf("id" to "web-dec"),
        )

        val encrypted = IntentUtils.getIntentData(context, encryptIntent, null, null, proxyAccount)
        val browserExtraEncrypted = IntentUtils.getIntentData(context, browserExtraEncryptIntent, "com.android.chrome", null, proxyAccount)
        val decrypted = IntentUtils.getIntentData(context, decryptIntent, null, null, proxyAccount)

        assertNotNull(encrypted)
        assertTrue(encrypted?.encryptedData is ClearTextEncryptedDataKind)
        assertEquals("", encrypted?.encryptedData?.result)
        assertNotNull(browserExtraEncrypted)
        assertTrue(browserExtraEncrypted?.encryptedData is ClearTextEncryptedDataKind)
        assertEquals("hello", (browserExtraEncrypted?.encryptedData as ClearTextEncryptedDataKind).text)
        assertEquals("", browserExtraEncrypted.encryptedData.result)
        assertNotNull(decrypted)
        assertNull(decrypted?.encryptedData)
        coVerify(exactly = 0) { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `IntentUtils removeAll removes queued intent by queueKey even when encryptedData changed`() {
        val original = intentData(type = SignerType.NIP44_DECRYPT, data = "cipher").copy(owner = "owner-1")
        val resolvedCopy = original.copy(encryptedData = ClearTextEncryptedDataKind("cipher", "plain"))

        IntentUtils.addAll(listOf(original))
        assertEquals(1, IntentUtils.intents.value.size)

        IntentUtils.removeAll(listOf(resolvedCopy))
        assertTrue(IntentUtils.intents.value.isEmpty())
    }

    @Test
    fun `ProxyIntentHandler blocks silent passthrough on cert mismatch for pinned proxy app`() = runBlocking {
        val certA = "aa".repeat(32)
        val certB = "bb".repeat(32)
        val existing = ApplicationWithPermissions(
            application = ApplicationEntity.empty().copy(
                key = CALLER,
                pubKey = HEX,
                signPolicy = SIGN_POLICY_FULLY_TRUST,
                signingCertHash = certA,
            ),
            permissions = mutableListOf(),
        )
        coEvery { applicationDao.getByKey(CALLER) } returns existing
        coEvery { applicationDao.getByKeyRaw(any()) } returns null
        ProxyIntentHandler.certResolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(certB))
        }

        val handled = ProxyIntentHandler.handle(context, proxyAccount, intentData(type = SignerType.SIGN_EVENT, event = relayAuthEvent("wss://relay.nostr.band")), CALLER)

        assertFalse(handled)
        verify(exactly = 0) { proxyAccount.signSync<Event>(any(), any(), any(), any()) }
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
    }

    @Test
    fun `ProxyIntentHandler rejects PING on cert mismatch without crashing or overwriting pin`() = runBlocking {
        val certA = "aa".repeat(32)
        val certB = "bb".repeat(32)
        val existing = ApplicationWithPermissions(
            application = ApplicationEntity.empty().copy(
                key = CALLER,
                pubKey = HEX,
                signPolicy = SIGN_POLICY_FULLY_TRUST,
                signingCertHash = certA,
            ),
            permissions = mutableListOf(),
        )
        coEvery { applicationDao.getByKey(CALLER) } returns existing
        coEvery { applicationDao.getByKeyRaw(any()) } returns null
        ProxyIntentHandler.certResolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(certB))
        }

        val handled = ProxyIntentHandler.handle(context, proxyAccount, intentData(type = SignerType.PING), CALLER)

        assertTrue(handled)
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }
    }

    @Test
    fun `ProxyIntentHandler TOFU-pins pre-upgrade proxy app on first verified request`() = runBlocking {
        val certA = "aa".repeat(32)
        val existing = ApplicationWithPermissions(
            application = ApplicationEntity.empty().copy(
                key = CALLER,
                pubKey = HEX,
                signPolicy = SIGN_POLICY_FULLY_TRUST,
                signingCertHash = "",
            ),
            permissions = mutableListOf(),
        )
        val captured = slot<ApplicationWithPermissions>()
        coEvery { applicationDao.getByKey(CALLER) } returns existing
        coEvery { applicationDao.getByKeyRaw(any()) } returns null
        coEvery { permissionWriteDao.insertApplicationWithPermissions(capture(captured)) } returns Unit
        ProxyIntentHandler.certResolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(certA))
        }

        val handled = ProxyIntentHandler.handle(context, proxyAccount, intentData(), CALLER)

        assertTrue(handled)
        assertEquals(certA, captured.captured.application.signingCertHash)
    }

    @Test
    fun `IntentUtils sendResult clears old grants and re-pins on cert mismatch while sendRejection preserves original pin`() = runBlocking {
        mockkConstructor(Intent::class)
        every { anyConstructed<Intent>().putExtra(any<String>(), any<String>()) } answers { self as Intent }
        every { anyConstructed<Intent>().putExtra(any<String>(), any<Boolean>()) } answers { self as Intent }
        every { normalAccount.npub } returns PROXY_NPUB
        every { normalAccount.hexKey } returns HEX
        every { normalAccount.signPolicy } returns SIGN_POLICY_FULLY_TRUST

        val certA = "aa".repeat(32)
        val certB = "bb".repeat(32)
        val existing = ApplicationWithPermissions(
            application = ApplicationEntity.empty().copy(
                key = CALLER,
                pubKey = HEX,
                signPolicy = SIGN_POLICY_FULLY_TRUST,
                signingCertHash = certA,
            ),
            permissions = mutableListOf(
                ApplicationPermissionsEntity(1, CALLER, "SIGN_EVENT", 1, true, 4, Long.MAX_VALUE / 1000, 0L),
            ),
        )
        coEvery { applicationDao.getByKey(CALLER) } returns existing
        coEvery { applicationDao.getByKeyRaw(any()) } returns null
        IntentUtils.certResolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(certB))
        }

        val rejectionDone = java.util.concurrent.CountDownLatch(1)
        IntentUtils.sendRejection(
            key = CALLER,
            account = normalAccount,
            intentData = intentData(type = SignerType.SIGN_PSBT, data = "psbt"),
            appName = "Amethyst",
            rememberType = RememberType.ALWAYS,
            onLoading = {},
            onRemoveIntentData = { _, _ -> rejectionDone.countDown() },
            context = context,
        )
        assertTrue(rejectionDone.await(5, java.util.concurrent.TimeUnit.SECONDS))
        coVerify(exactly = 0) { permissionWriteDao.insertApplicationWithPermissions(any()) }

        val captured = slot<ApplicationWithPermissions>()
        coEvery { permissionWriteDao.insertApplicationWithPermissions(capture(captured)) } returns Unit

        IntentUtils.sendResult(
            context = context,
            account = normalAccount,
            reply = IntentReply(intentData(type = SignerType.SIGN_PSBT, data = "psbt"), CALLER, "signed", "signed"),
            approval = IntentApproval(RememberType.NEVER),
            copyToClipboard = { _, _ -> },
            onLoading = {},
            onRemoveIntentData = { _, _ -> },
        )

        coVerify(timeout = 5_000, exactly = 1) { permissionWriteDao.insertApplicationWithPermissions(any()) }
        assertEquals(certB, captured.captured.application.signingCertHash)
        assertEquals(SIGN_POLICY_MANUAL, captured.captured.application.signPolicy)
        assertTrue(captured.captured.permissions.isEmpty())
    }
}
