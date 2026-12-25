package com.greenart7c3.nostrsigner

import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.PermissionLookupDao
import com.greenart7c3.nostrsigner.database.PermissionMaintenanceDao
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.service.AmberUtils
import com.greenart7c3.nostrsigner.service.AutoSignNotificationRequest
import com.greenart7c3.nostrsigner.service.AutoSignNotifier
import com.greenart7c3.nostrsigner.service.NativeAppMetadataCapture
import com.greenart7c3.nostrsigner.service.RemoteBunkerException
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class SignerProviderQueryTest {
    private val context = mockk<Context>(relaxed = true)
    private lateinit var amber: Amber
    private lateinit var dao: PermissionLookupDao
    private lateinit var maintenanceDao: PermissionMaintenanceDao
    private lateinit var appDao: ApplicationDao
    private lateinit var historyDao: HistoryDao
    private lateinit var account: Account

    companion object {
        private const val REQUESTER = "com.attacker.app"
        private const val NPUB = "npub1test000000000000000000000000000000000000000000000000000000"
        private const val WHITELISTED_HOST = "relay.example.com"
        private const val WHITELISTED_URL = "wss://relay.example.com"
        private const val OTHER_URL = "wss://evil.example.com"
        private val HEX = "ab".repeat(32)

        private fun relayAuthJson(relayUrl: String) = """{"kind":22242,"tags":[["relay","$relayUrl"]],"content":""}"""

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, LocalPreferences, AccountStorage, SavedAccounts, AccountPreferences, AmberUtils, NativeAppMetadataCapture)
            mockkConstructor(MatrixCursor::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(MatrixCursor::class)
            unmockkObject(AmberLog, LocalPreferences, AccountStorage, SavedAccounts, AccountPreferences, AmberUtils, NativeAppMetadataCapture)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, LocalPreferences, AccountStorage, SavedAccounts, AccountPreferences, AmberUtils, NativeAppMetadataCapture, answers = true, recordedCalls = true)
        clearConstructorMockk(MatrixCursor::class)
        every { context.filesDir } returns File(System.getProperty("java.io.tmpdir") ?: "/tmp")
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.d(any(), any(), any()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit

        historyDao = mockk<HistoryDao>(relaxed = true)
        val historyDatabase = mockk<HistoryDatabase>()
        every { historyDatabase.dao() } returns historyDao

        dao = mockk()
        every { dao.getSigningCertHash(any()) } returns null
        maintenanceDao = mockk(relaxed = true)
        appDao = mockk(relaxed = true)
        amber = mockk()
        every { amber.settings } returns AmberSettings()
        every { amber.applicationIOScope } returns CoroutineScope(Dispatchers.Unconfined)
        every { amber.accountDatabases.getHistoryDatabase(any()) } returns historyDatabase
        every { amber.accountDatabases.daos(any()) } returns ApplicationDaos(appDao, mockk(), mockk(relaxed = true), dao, mockk(), maintenanceDao)

        account = mockk()
        every { account.npub } returns NPUB
        every { account.hexKey } returns HEX
        every { account.isProxy } returns false

        every { AccountStorage.loadSync(any(), any()) } returns account
        every { SavedAccounts.all(any()) } returns emptyList()
    }

    @After
    fun tearDown() {
        NativeAppMetadataCapture.clear()
    }

    private fun signEventUri(): Uri {
        val uri = mockk<Uri>()
        every { uri.toString() } returns "content://${BuildConfig.APPLICATION_ID}.SIGN_EVENT"
        return uri
    }

    private fun queryRelayAuth(relayUrl: String) = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
        context = context,
        requesterId = REQUESTER,
        callerPackageName = null,
        operationUri = signEventUri(),
        arguments = arrayOf(relayAuthJson(relayUrl), "", NPUB),
    )

    private fun acceptedPermission(relay: String) = ApplicationPermissionsEntity(
        id = 1,
        pkKey = REQUESTER,
        type = "SIGN_EVENT",
        kind = 22242,
        acceptable = true,
        rememberType = 0,
        acceptUntil = TimeUtils.now() + 3600,
        rejectUntil = 0,
        relay = relay,
    )

    private fun stubNoGrants() {
        every { dao.getPermissionForRelay(REQUESTER, "SIGN_EVENT", 22242, WHITELISTED_HOST) } returns null
        every { dao.getWildcardRelayPermission(REQUESTER, "SIGN_EVENT", 22242) } returns null
        every { dao.getSignPolicy(REQUESTER) } returns null
    }

    private fun stubSigning() {
        val signed = Event("cd".repeat(32), HEX, TimeUtils.now(), 22242, arrayOf(arrayOf("relay", WHITELISTED_URL)), "", "ef".repeat(64))
        every { account.signSync<Event>(any(), 22242, any(), any()) } returns signed
    }

    @Test
    fun `whitelisted relay does not auto-accept a requester with no permission`() {
        every { amber.settings } returns AmberSettings(authWhitelist = listOf(WHITELISTED_HOST))
        stubNoGrants()

        val cursor = queryRelayAuth(WHITELISTED_URL)

        assertNull("no silent signing: the caller must surface a user prompt", cursor)
        verify { dao.getPermissionForRelay(REQUESTER, "SIGN_EVENT", 22242, WHITELISTED_HOST) }
        verify(exactly = 0) { account.signSync<Event>(any(), any(), any(), any()) }
    }

    @Test
    fun `whitelisted relay signs silently when the requester holds an accepted relay grant`() {
        every { amber.settings } returns AmberSettings(authWhitelist = listOf(WHITELISTED_HOST))
        every { dao.getPermissionForRelay(REQUESTER, "SIGN_EVENT", 22242, WHITELISTED_HOST) } returns acceptedPermission(WHITELISTED_HOST)
        every { dao.getSignPolicy(REQUESTER) } returns null
        stubSigning()

        queryRelayAuth(WHITELISTED_URL)

        verify { account.signSync<Event>(any(), 22242, any(), any()) }
    }

    @Test
    fun `whitelisted relay signs silently when the requester holds a wildcard relay grant`() {
        every { amber.settings } returns AmberSettings(authWhitelist = listOf(WHITELISTED_HOST))
        every { dao.getPermissionForRelay(REQUESTER, "SIGN_EVENT", 22242, WHITELISTED_HOST) } returns null
        every { dao.getWildcardRelayPermission(REQUESTER, "SIGN_EVENT", 22242) } returns acceptedPermission("*")
        every { dao.getSignPolicy(REQUESTER) } returns null
        stubSigning()

        queryRelayAuth(WHITELISTED_URL)

        verify { account.signSync<Event>(any(), 22242, any(), any()) }
    }

    @Test
    fun `non-whitelisted relay is auto-rejected before any permission lookup`() {
        every { amber.settings } returns AmberSettings(authWhitelist = listOf(WHITELISTED_HOST))

        queryRelayAuth(OTHER_URL)

        verify(exactly = 0) { dao.getPermissionForRelay(any(), any(), any(), any()) }
        verify(exactly = 0) { dao.getWildcardRelayPermission(any(), any(), any()) }
        verify(exactly = 0) { account.signSync<Event>(any(), any(), any(), any()) }
    }

    @Test
    fun `empty whitelist keeps the normal permission flow`() {
        every { amber.settings } returns AmberSettings(authWhitelist = emptyList())
        stubNoGrants()

        val cursor = queryRelayAuth(WHITELISTED_URL)

        assertNull(cursor)
        verify { dao.getPermissionForRelay(REQUESTER, "SIGN_EVENT", 22242, WHITELISTED_HOST) }
        verify(exactly = 0) { account.signSync<Event>(any(), any(), any(), any()) }
    }

    private fun decryptUri(): Uri {
        val uri = mockk<Uri>()
        every { uri.toString() } returns "content://${BuildConfig.APPLICATION_ID}.NIP44_DECRYPT"
        return uri
    }

    private fun queryDecrypt() = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
        context = context,
        requesterId = REQUESTER,
        callerPackageName = null,
        operationUri = decryptUri(),
        arguments = arrayOf("ciphertext", "cd".repeat(32), NPUB),
    )

    private fun decryptRow(type: String, accept: Boolean) = ApplicationPermissionsEntity(
        id = 2,
        pkKey = REQUESTER,
        type = type,
        kind = null,
        acceptable = accept,
        rememberType = 0,
        acceptUntil = if (accept) TimeUtils.now() + 3600 else 0,
        rejectUntil = if (accept) 0 else TimeUtils.now() + 3600,
    )

    private fun stubOnlyDecryptGrants(vararg rows: ApplicationPermissionsEntity) {
        clearMocks(AmberUtils, answers = true, recordedCalls = true)
        every { amber.accountDatabases.getLogDatabase(any()) } returns mockk(relaxed = true)
        every { dao.getSignPolicy(REQUESTER) } returns null
        every { dao.getPermission(REQUESTER, any<String>()) } answers { rows.firstOrNull { it.type == secondArg<String>() } }
        every { dao.getPermission(REQUESTER, any<String>(), any<Int>()) } returns null
        coEvery { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) } returns "plaintext"
    }

    @Test
    fun `a caller holding only rejections is answered without decrypting`() {
        stubOnlyDecryptGrants(decryptRow("DECRYPT_EVENT", accept = false))
        assertNull(queryDecrypt())
        coVerify(exactly = 0) { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a caller with an accepting grant still gets its request decrypted`() {
        stubOnlyDecryptGrants(decryptRow("DECRYPT_CLEAR_TEXT", accept = true))
        queryDecrypt()
        coVerify(exactly = 1) { AmberUtils.encryptOrDecryptData("ciphertext", SignerType.NIP44_DECRYPT, any(), any(), any(), any()) }
    }

    @Test
    fun `every grant the decrypt lookup consults passes the pre-check on its own`() {
        val grants = listOf("NIP44_DECRYPT", "DECRYPT_CLEAR_TEXT", "DECRYPT_EVENT", "DECRYPT_TAG_ARRAY", "DECRYPT_ZAP_EVENT").map { decryptRow(it, accept = true) } +
            decryptRow("NIP", accept = true).copy(kind = 44)
        for (grant in grants) {
            stubOnlyDecryptGrants(grant.takeIf { it.kind == null } ?: decryptRow("none", accept = false))
            if (grant.kind != null) {
                every { dao.getPermission(REQUESTER, "NIP", 44) } returns grant
            }
            queryDecrypt()
            coVerify(exactly = 1) { AmberUtils.encryptOrDecryptData("ciphertext", SignerType.NIP44_DECRYPT, any(), any(), any(), any()) }
        }
    }

    @Test
    fun `a caller without any decrypt grant is answered without decrypting`() {
        stubOnlyDecryptGrants()
        assertNull(queryDecrypt())
        coVerify(exactly = 0) { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) }
    }

    private fun queryV3Decrypt(kind: Int) = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
        context = context,
        requesterId = REQUESTER,
        callerPackageName = null,
        operationUri = mockk<Uri>().also { every { it.toString() } returns "content://${BuildConfig.APPLICATION_ID}.NIP44_V3_DECRYPT" },
        arguments = arrayOf("ciphertext", "cd".repeat(32), NPUB, kind.toString(), "scope"),
    )

    private fun stubRememberedV3DecryptGrantForKind30000() {
        clearMocks(AmberUtils, answers = true, recordedCalls = true)
        val grant = decryptRow("NIP44_V3_DECRYPT", accept = true).copy(kind = 30_000)
        every { amber.accountDatabases.getLogDatabase(any()) } returns mockk(relaxed = true)
        every { dao.getSignPolicy(REQUESTER) } returns null
        every { dao.getPermission(REQUESTER, any<String>()) } answers { grant.takeIf { it.type == secondArg<String>() } }
        every { dao.getPermission(REQUESTER, any<String>(), any<Int>()) } answers { grant.takeIf { it.type == secondArg<String>() && it.kind == thirdArg<Int>() } }
        every { dao.getPermissionAllKinds(REQUESTER, any()) } returns null
        coEvery { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) } returns "plaintext"
    }

    @Test
    fun `a v3 grant for one kind does not let another kind be decrypted`() {
        stubRememberedV3DecryptGrantForKind30000()
        assertNull(queryV3Decrypt(kind = 1))
        coVerify(exactly = 0) { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a v3 grant still decrypts its own kind`() {
        stubRememberedV3DecryptGrantForKind30000()
        queryV3Decrypt(kind = 30_000)
        coVerify(exactly = 1) { AmberUtils.encryptOrDecryptData(any(), SignerType.NIP44_V3_DECRYPT, any(), any(), 30_000, "scope") }
    }

    private inline fun withMockedMatrixCursor(block: () -> Unit) {
        every { anyConstructed<MatrixCursor>().addRow(any<Array<Any>>()) } returns Unit
        try {
            block()
        } finally {
            clearConstructorMockk(MatrixCursor::class)
        }
    }

    private fun providerUri(operation: String): Uri = mockk<Uri>().also {
        every { it.toString() } returns "content://${BuildConfig.APPLICATION_ID}.$operation"
    }

    @Test
    fun `proxy account signs event via content provider without looking up permissions`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        stubSigning()

        val cursor = queryRelayAuth(WHITELISTED_URL)

        assertNotNull(cursor)
        verify(exactly = 1) { account.signSync<Event>(any(), 22242, any(), any()) }
        verify(exactly = 0) { dao.getSignPolicy(any()) }
        verify(exactly = 0) { dao.getPermissionForRelay(any(), any(), any(), any()) }
        verify(exactly = 0) { dao.getWildcardRelayPermission(any(), any(), any()) }
    }

    @Test
    fun `proxy account rejects non-whitelisted relay auth without signing remotely`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        every { amber.settings } returns AmberSettings(authWhitelist = listOf(WHITELISTED_HOST))

        val cursor = queryRelayAuth(OTHER_URL)

        assertNotNull(cursor)
        verify(exactly = 1) { anyConstructed<MatrixCursor>().addRow(match<Array<Any>> { it.contentEquals(arrayOf("true")) }) }
        coVerify(exactly = 1) { historyDao.addHistory(match { it.single().let { entry -> !entry.accepted && entry.kind == 22242 } }, NPUB) }
        verify(exactly = 0) { account.signSync<Event>(any(), any(), any(), any()) }
        verify(exactly = 0) { dao.getSignPolicy(any()) }
        verify(exactly = 0) { dao.getPermissionForRelay(any(), any(), any(), any()) }
    }

    @Test
    fun `proxy account signs whitelisted relay auth without looking up permissions`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        every { amber.settings } returns AmberSettings(authWhitelist = listOf(WHITELISTED_HOST))
        stubSigning()

        val cursor = queryRelayAuth(WHITELISTED_URL)

        assertNotNull(cursor)
        verify(exactly = 1) { account.signSync<Event>(any(), 22242, any(), any()) }
        verify(exactly = 0) { dao.getSignPolicy(any()) }
        verify(exactly = 0) { dao.getPermissionForRelay(any(), any(), any(), any()) }
        verify(exactly = 0) { dao.getWildcardRelayPermission(any(), any(), any()) }
    }

    @Test
    fun `proxy account decrypts via content provider without looking up permissions`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        every { amber.accountDatabases.getLogDatabase(any()) } returns mockk(relaxed = true)
        coEvery { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) } returns "plaintext"

        val cursor = queryDecrypt()

        assertNotNull(cursor)
        coVerify(exactly = 1) { AmberUtils.encryptOrDecryptData("ciphertext", SignerType.NIP44_DECRYPT, account, "cd".repeat(32), null, "") }
        verify(exactly = 0) { dao.getSignPolicy(any()) }
        verify(exactly = 0) { dao.getPermission(any(), any<String>()) }
        verify(exactly = 0) { dao.getPermission(any(), any<String>(), any<Int>()) }
    }

    @Test
    fun `proxy account encrypts via content provider without looking up permissions`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        every { amber.accountDatabases.getLogDatabase(any()) } returns mockk(relaxed = true)
        coEvery { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) } returns "ciphertext"

        val cursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = null,
            operationUri = providerUri("NIP44_ENCRYPT"),
            arguments = arrayOf("plaintext", "cd".repeat(32), NPUB),
        )

        assertNotNull(cursor)
        coVerify(exactly = 1) { AmberUtils.encryptOrDecryptData("plaintext", SignerType.NIP44_ENCRYPT, account, "cd".repeat(32), null, "") }
        verify(exactly = 0) { dao.getSignPolicy(any()) }
        verify(exactly = 0) { dao.getPermission(any(), any<String>()) }
    }

    @Test
    fun `proxy account rejects v3 crypto via content provider without looking up permissions`() = withMockedMatrixCursor {
        every { account.isProxy } returns true

        val cursor = queryV3Decrypt(kind = 30_000)

        assertNotNull(cursor)
        coVerify(exactly = 0) { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) }
        verify(exactly = 0) { dao.getSignPolicy(any()) }
        verify(exactly = 0) { dao.getPermission(any(), any<String>()) }
    }

    @Test
    fun `proxy account signs psbt via content provider without looking up permissions`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        coEvery { account.signPsbt("psbt-hex") } returns "signed-psbt"

        val cursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = null,
            operationUri = providerUri("SIGN_PSBT"),
            arguments = arrayOf("psbt-hex", "", NPUB),
        )

        assertNotNull(cursor)
        coVerify(exactly = 1) { account.signPsbt("psbt-hex") }
        verify(exactly = 0) { dao.getSignPolicy(any()) }
        verify(exactly = 0) { dao.getPermission(any(), any<String>()) }
    }

    @Test
    fun `proxy account answers ping via content provider without looking up permissions`() = withMockedMatrixCursor {
        every { account.isProxy } returns true

        val cursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = null,
            operationUri = providerUri("PING"),
            arguments = arrayOf(NPUB),
        )

        assertNotNull(cursor)
        verify(exactly = 0) { dao.getSignPolicy(any()) }
        verify(exactly = 0) { dao.getPermission(any(), any<String>()) }
    }

    @Test
    fun `proxy account answers ping without npub argument when caller is not saved in db`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        every { AccountStorage.loadSync(any(), null) } returns account

        val cursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = null,
            operationUri = providerUri("PING"),
            arguments = emptyArray(),
        )

        assertNotNull(cursor)
        verify(exactly = 0) { dao.getSignPolicy(any()) }
        verify(exactly = 0) { dao.getPermission(any(), any<String>()) }
    }

    @Test
    fun `proxy account returns rejected cursor on remote bunker failure instead of falling back to intent`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        every { amber.accountDatabases.getLogDatabase(any()) } returns mockk(relaxed = true)
        every { account.signSync<Event>(any(), 22242, any(), any()) } throws RemoteBunkerException("bunker rejected")

        val cursor = queryRelayAuth(WHITELISTED_URL)

        assertNotNull(cursor)
        verify(exactly = 0) { dao.getSignPolicy(any()) }
    }

    @Test
    fun `auto approved sign_event and sign_psbt invoke autoSignNotifier`() = withMockedMatrixCursor {
        every { amber.settings } returns AmberSettings()
        every { dao.getSignPolicy(REQUESTER) } returns 2
        every { dao.getPermission(REQUESTER, any(), any()) } returns null
        every { dao.getPermission(REQUESTER, any()) } returns null
        every { dao.getPermissionAllKinds(REQUESTER, any()) } returns null
        val signedEvent = Event(
            id = "11".repeat(32),
            pubKey = HEX,
            createdAt = 1_700_000_000L,
            kind = 1,
            tags = emptyArray(),
            content = "hello nostr",
            sig = "22".repeat(64),
        )
        every { account.signSync<Event>(any(), 1, any(), "hello nostr") } returns signedEvent
        coEvery { account.signPsbt("psbt-hex") } returns "signed-psbt"

        val recorded = mutableListOf<AutoSignNotificationRequest>()
        val notifier = object : AutoSignNotifier {
            override fun notifyIfConfigured(request: AutoSignNotificationRequest) {
                recorded += request
            }
        }
        val query = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope, notifier)

        assertNotNull(query.query(context, REQUESTER, REQUESTER, signEventUri(), arrayOf("""{"kind":1,"tags":[],"content":"hello nostr"}""", "", NPUB)))
        assertNotNull(query.query(context, REQUESTER, REQUESTER, providerUri("SIGN_PSBT"), arrayOf("psbt-hex", "", NPUB)))

        assertEquals(2, recorded.size)
        assertEquals(SignerType.SIGN_EVENT, recorded[0].type)
        assertEquals(1, recorded[0].kind)
        assertEquals("hello nostr", recorded[0].eventPreview)
        assertEquals(SignerType.SIGN_PSBT, recorded[1].type)
    }

    @Test
    fun `ping and prompt required requests do not invoke autoSignNotifier`() = withMockedMatrixCursor {
        every { amber.settings } returns AmberSettings()
        every { dao.getPermission(REQUESTER, any(), any()) } returns null
        every { dao.getPermission(REQUESTER, any()) } returns null
        every { dao.getPermissionAllKinds(REQUESTER, any()) } returns null

        val recorded = mutableListOf<AutoSignNotificationRequest>()
        val notifier = object : AutoSignNotifier {
            override fun notifyIfConfigured(request: AutoSignNotificationRequest) {
                recorded += request
            }
        }
        val query = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope, notifier)

        every { dao.getSignPolicy(REQUESTER) } returns 2
        assertNotNull(query.query(context, REQUESTER, REQUESTER, providerUri("PING"), arrayOf(NPUB)))

        every { dao.getSignPolicy(REQUESTER) } returns 1
        assertNull(query.query(context, REQUESTER, REQUESTER, signEventUri(), arrayOf("""{"kind":1,"tags":[],"content":"prompt"}""", "", NPUB)))

        assertEquals(0, recorded.size)
    }

    @Test
    fun `auto approved encrypt decrypt and nip44 v3 invoke autoSignNotifier`() = withMockedMatrixCursor {
        every { amber.settings } returns AmberSettings()
        every { dao.getSignPolicy(REQUESTER) } returns 2
        every { dao.getPermission(REQUESTER, any(), any()) } returns null
        every { dao.getPermission(REQUESTER, any()) } returns null
        every { dao.getPermissionAllKinds(REQUESTER, any()) } returns null

        val recorded = mutableListOf<AutoSignNotificationRequest>()
        val notifier = object : AutoSignNotifier {
            override fun notifyIfConfigured(request: AutoSignNotificationRequest) {
                recorded += request
            }
        }
        coEvery { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) } returns "ok"
        val query = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope, notifier)

        assertNotNull(query.query(context, REQUESTER, REQUESTER, providerUri("NIP44_ENCRYPT"), arrayOf("plain", HEX, NPUB)))
        assertNotNull(query.query(context, REQUESTER, REQUESTER, providerUri("NIP44_DECRYPT"), arrayOf("cipher", HEX, NPUB)))
        assertNotNull(query.query(context, REQUESTER, REQUESTER, providerUri("NIP44_V3_ENCRYPT"), arrayOf("plain", HEX, NPUB, "30078", "scope")))
        assertNotNull(query.query(context, REQUESTER, REQUESTER, providerUri("NIP44_V3_DECRYPT"), arrayOf("cipher", HEX, NPUB, "30078", "scope")))

        assertEquals(
            listOf(
                SignerType.NIP44_ENCRYPT to null,
                SignerType.NIP44_DECRYPT to null,
                SignerType.NIP44_V3_ENCRYPT to 30078,
                SignerType.NIP44_V3_DECRYPT to 30078,
            ),
            recorded.map { it.type to it.kind },
        )
    }

    @Test
    fun `rejected sign_event encrypt decrypt and sign_psbt do not invoke autoSignNotifier`() = withMockedMatrixCursor {
        val rejectedPerm = ApplicationPermissionsEntity(
            id = 1,
            pkKey = REQUESTER,
            type = "SIGN_EVENT",
            kind = 1,
            acceptable = false,
            rememberType = 4,
            acceptUntil = 0L,
            rejectUntil = Long.MAX_VALUE / 1000,
        )
        every { amber.settings } returns AmberSettings()
        every { dao.getSignPolicy(REQUESTER) } returns 2
        every { dao.getPermission(REQUESTER, any(), any()) } returns rejectedPerm
        every { dao.getPermission(REQUESTER, any()) } returns rejectedPerm
        every { dao.getPermissionAllKinds(REQUESTER, any()) } returns rejectedPerm

        val recorded = mutableListOf<AutoSignNotificationRequest>()
        val notifier = object : AutoSignNotifier {
            override fun notifyIfConfigured(request: AutoSignNotificationRequest) {
                recorded += request
            }
        }
        coEvery { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) } returns "ok"
        val query = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope, notifier)

        assertNotNull(query.query(context, REQUESTER, REQUESTER, signEventUri(), arrayOf("""{"kind":1,"tags":[],"content":"hi"}""", "", NPUB)))
        assertNotNull(query.query(context, REQUESTER, REQUESTER, providerUri("NIP44_ENCRYPT"), arrayOf("plain", HEX, NPUB)))
        assertNotNull(query.query(context, REQUESTER, REQUESTER, providerUri("NIP44_DECRYPT"), arrayOf("cipher", HEX, NPUB)))
        assertNotNull(query.query(context, REQUESTER, REQUESTER, providerUri("SIGN_PSBT"), arrayOf("psbt-hex", "", NPUB)))

        assertEquals(0, recorded.size)
    }

    @Test
    fun `privacyMode skips background history writes on SignerProviderQuery`() = withMockedMatrixCursor {
        every { amber.settings } returns AmberSettings(privacyMode = true)
        every { dao.getSignPolicy(REQUESTER) } returns 2
        every { dao.getPermission(REQUESTER, any(), any()) } returns null
        every { dao.getPermission(REQUESTER, any()) } returns null
        every { dao.getPermissionForRelay(any(), any(), any(), any()) } returns null
        every { dao.getWildcardRelayPermission(any(), any(), any()) } returns null
        stubSigning()

        val cursor = queryRelayAuth(WHITELISTED_URL)

        assertNotNull(cursor)
        coVerify(exactly = 0) { historyDao.addHistory(any(), any()) }
    }

    @Test
    fun `pingAccount resolves owning account through getByKeySyncRaw without decrypting`() = withMockedMatrixCursor {
        every { SavedAccounts.all(any()) } returns listOf(AccountInfo(NPUB, false))
        every { appDao.getByKeySyncRaw(REQUESTER) } returns mockk<ApplicationWithPermissions>(relaxed = true)
        every { dao.getSignPolicy(REQUESTER) } returns 2
        every { dao.getPermission(REQUESTER, "PING") } returns null

        val cursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = null,
            operationUri = providerUri("PING"),
            arguments = null,
        )

        assertNotNull(cursor)
        verify(exactly = 1) { appDao.getByKeySyncRaw(REQUESTER) }
        verify(exactly = 0) { appDao.getByKeySync(any()) }
    }

    @Test
    fun `captureCallerMetadataOffBinderThread skips launching when metadata is already captured`() = withMockedMatrixCursor {
        NativeAppMetadataCapture.clear()
        every { NativeAppMetadataCapture.launchIfNotCaptured(any(), any(), any(), any(), any(), any()) } returns false
        every { dao.getSignPolicy(REQUESTER) } returns 2
        every { dao.getPermission(REQUESTER, "PING") } returns null

        SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = REQUESTER,
            operationUri = providerUri("PING"),
            arguments = arrayOf(NPUB),
        )

        coVerify(exactly = 0) { NativeAppMetadataCapture.persistClaimed(any(), any(), any(), any()) }
    }

    @Test
    fun `per-kind rejection beats broad NIP allow on content provider sign event`() = withMockedMatrixCursor {
        val nipAllow = ApplicationPermissionsEntity(
            id = 1,
            pkKey = REQUESTER,
            type = "NIP",
            kind = 1,
            acceptable = true,
            rememberType = 4,
            acceptUntil = Long.MAX_VALUE / 1000,
            rejectUntil = 0L,
        )
        val kindDeny = ApplicationPermissionsEntity(
            id = 2,
            pkKey = REQUESTER,
            type = "SIGN_EVENT",
            kind = 1,
            acceptable = false,
            rememberType = 4,
            acceptUntil = 0L,
            rejectUntil = Long.MAX_VALUE / 1000,
        )
        every { dao.getSignPolicy(REQUESTER) } returns 1
        every { dao.getPermission(REQUESTER, "SIGN_EVENT", 1) } returns kindDeny
        every { dao.getPermission(REQUESTER, "NIP", 1) } returns nipAllow

        val cursor = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
            context = context,
            requesterId = REQUESTER,
            callerPackageName = null,
            operationUri = signEventUri(),
            arguments = arrayOf("""{"kind":1,"tags":[],"content":"hi"}""", "", NPUB),
        )

        assertNotNull(cursor)
        verify(exactly = 1) { anyConstructed<MatrixCursor>().addRow(match<Array<Any>> { it.contentEquals(arrayOf("true")) }) }
        verify(exactly = 0) { account.signSync<Event>(any(), any(), any(), any()) }
        verify(exactly = 0) { dao.getPermission(REQUESTER, "NIP", 1) }
    }

    @Test
    fun `empty relay host skips exact relay lookup and falls back to wildcard grant`() = withMockedMatrixCursor {
        val wildcardDeny = ApplicationPermissionsEntity(
            id = 2,
            pkKey = REQUESTER,
            type = "SIGN_EVENT",
            kind = 22242,
            acceptable = false,
            rememberType = 4,
            acceptUntil = 0L,
            rejectUntil = Long.MAX_VALUE / 1000,
            relay = "*",
        )
        every { dao.getSignPolicy(REQUESTER) } returns 1
        every { dao.getWildcardRelayPermission(REQUESTER, "SIGN_EVENT", 22242) } returns wildcardDeny

        val cursor = queryRelayAuth("")

        assertNotNull(cursor)
        verify(exactly = 0) { dao.getPermissionForRelay(any(), any(), any(), any()) }
        verify(exactly = 1) { dao.getWildcardRelayPermission(REQUESTER, "SIGN_EVENT", 22242) }
        verify(exactly = 1) { anyConstructed<MatrixCursor>().addRow(match<Array<Any>> { it.contentEquals(arrayOf("true")) }) }
        verify(exactly = 0) { account.signSync<Event>(any(), any(), any(), any()) }
    }
}
