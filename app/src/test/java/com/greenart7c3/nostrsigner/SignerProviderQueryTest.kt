package com.greenart7c3.nostrsigner

import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.PermissionLookupDao
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.service.AmberUtils
import com.greenart7c3.nostrsigner.service.RemoteBunkerException
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.utils.TimeUtils
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class SignerProviderQueryTest {
    private val context = mockk<Context>(relaxed = true)
    private lateinit var amber: Amber
    private lateinit var dao: PermissionLookupDao
    private lateinit var account: Account

    companion object {
        private const val REQUESTER = "com.attacker.app"
        private const val NPUB = "npub1test000000000000000000000000000000000000000000000000000000"
        private const val WHITELISTED_HOST = "relay.example.com"
        private const val WHITELISTED_URL = "wss://relay.example.com"
        private const val OTHER_URL = "wss://evil.example.com"
        private val HEX = "ab".repeat(32)

        private fun relayAuthJson(relayUrl: String) = """{"kind":22242,"tags":[["relay","$relayUrl"]],"content":""}"""
    }

    @Before
    fun setUp() {
        mockkObject(AmberLog)
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.d(any(), any(), any()) } returns Unit

        val historyDao = mockk<HistoryDao>(relaxed = true)
        val historyDatabase = mockk<HistoryDatabase>()
        every { historyDatabase.dao() } returns historyDao

        dao = mockk()
        amber = mockk()
        every { amber.applicationIOScope } returns CoroutineScope(Dispatchers.Unconfined)
        every { amber.accountDatabases.getHistoryDatabase(any()) } returns historyDatabase
        every { amber.accountDatabases.daos(any()) } returns ApplicationDaos(mockk(), mockk(), mockk(), dao, mockk(), mockk())

        account = mockk()
        every { account.npub } returns NPUB
        every { account.hexKey } returns HEX
        every { account.isProxy } returns false

        mockkObject(LocalPreferences, AccountStorage, SavedAccounts, AccountPreferences)
        every { AccountStorage.loadSync(any(), any()) } returns account
        every { SavedAccounts.all(any()) } returns emptyList()
    }

    @After
    fun tearDown() {
        unmockkObject(LocalPreferences, AccountStorage, SavedAccounts, AccountPreferences)
        unmockkObject(AmberLog)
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
        every { amber.accountDatabases.getLogDatabase(any()) } returns mockk(relaxed = true)
        every { dao.getSignPolicy(REQUESTER) } returns null
        every { dao.getPermission(REQUESTER, any<String>()) } answers { rows.firstOrNull { it.type == secondArg<String>() } }
        every { dao.getPermission(REQUESTER, any<String>(), any<Int>()) } returns null
        mockkObject(AmberUtils)
        coEvery { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) } returns "plaintext"
    }

    @Test
    fun `a caller holding only rejections is answered without decrypting`() {
        stubOnlyDecryptGrants(decryptRow("DECRYPT_EVENT", accept = false))
        try {
            assertNull(queryDecrypt())
            coVerify(exactly = 0) { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) }
        } finally {
            unmockkObject(AmberUtils)
        }
    }

    @Test
    fun `a caller with an accepting grant still gets its request decrypted`() {
        stubOnlyDecryptGrants(decryptRow("DECRYPT_CLEAR_TEXT", accept = true))
        try {
            queryDecrypt()
            coVerify(exactly = 1) { AmberUtils.encryptOrDecryptData("ciphertext", SignerType.NIP44_DECRYPT, any(), any(), any(), any()) }
        } finally {
            unmockkObject(AmberUtils)
        }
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
            try {
                queryDecrypt()
                coVerify(exactly = 1) { AmberUtils.encryptOrDecryptData("ciphertext", SignerType.NIP44_DECRYPT, any(), any(), any(), any()) }
            } finally {
                unmockkObject(AmberUtils)
            }
        }
    }

    @Test
    fun `a caller without any decrypt grant is answered without decrypting`() {
        stubOnlyDecryptGrants()
        try {
            assertNull(queryDecrypt())
            coVerify(exactly = 0) { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) }
        } finally {
            unmockkObject(AmberUtils)
        }
    }

    private fun queryV3Decrypt(kind: Int) = SignerProviderQuery(amber, amber.accountDatabases, amber.applicationIOScope).query(
        context = context,
        requesterId = REQUESTER,
        callerPackageName = null,
        operationUri = mockk<Uri>().also { every { it.toString() } returns "content://${BuildConfig.APPLICATION_ID}.NIP44_V3_DECRYPT" },
        arguments = arrayOf("ciphertext", "cd".repeat(32), NPUB, kind.toString(), "scope"),
    )

    private fun stubRememberedV3DecryptGrantForKind30000() {
        val grant = decryptRow("NIP44_V3_DECRYPT", accept = true).copy(kind = 30_000)
        every { amber.accountDatabases.getLogDatabase(any()) } returns mockk(relaxed = true)
        every { dao.getSignPolicy(REQUESTER) } returns null
        every { dao.getPermission(REQUESTER, any<String>()) } answers { grant.takeIf { it.type == secondArg<String>() } }
        every { dao.getPermission(REQUESTER, any<String>(), any<Int>()) } answers { grant.takeIf { it.type == secondArg<String>() && it.kind == thirdArg<Int>() } }
        every { dao.getPermissionAllKinds(REQUESTER, any()) } returns null
        mockkObject(AmberUtils)
        coEvery { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) } returns "plaintext"
    }

    @Test
    fun `a v3 grant for one kind does not let another kind be decrypted`() {
        stubRememberedV3DecryptGrantForKind30000()
        try {
            assertNull(queryV3Decrypt(kind = 1))
            coVerify(exactly = 0) { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) }
        } finally {
            unmockkObject(AmberUtils)
        }
    }

    @Test
    fun `a v3 grant still decrypts its own kind`() {
        stubRememberedV3DecryptGrantForKind30000()
        try {
            queryV3Decrypt(kind = 30_000)
            coVerify(exactly = 1) { AmberUtils.encryptOrDecryptData(any(), SignerType.NIP44_V3_DECRYPT, any(), any(), 30_000, "scope") }
        } finally {
            unmockkObject(AmberUtils)
        }
    }

    private inline fun withMockedMatrixCursor(block: () -> Unit) {
        mockkConstructor(MatrixCursor::class)
        every { anyConstructed<MatrixCursor>().addRow(any<Array<Any>>()) } returns Unit
        try {
            block()
        } finally {
            unmockkConstructor(MatrixCursor::class)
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
    fun `proxy account decrypts via content provider without looking up permissions`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        every { amber.accountDatabases.getLogDatabase(any()) } returns mockk(relaxed = true)
        mockkObject(AmberUtils)
        coEvery { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) } returns "plaintext"
        try {
            val cursor = queryDecrypt()

            assertNotNull(cursor)
            coVerify(exactly = 1) { AmberUtils.encryptOrDecryptData("ciphertext", SignerType.NIP44_DECRYPT, account, "cd".repeat(32), null, "") }
            verify(exactly = 0) { dao.getSignPolicy(any()) }
            verify(exactly = 0) { dao.getPermission(any(), any<String>()) }
            verify(exactly = 0) { dao.getPermission(any(), any<String>(), any<Int>()) }
        } finally {
            unmockkObject(AmberUtils)
        }
    }

    @Test
    fun `proxy account encrypts via content provider without looking up permissions`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        every { amber.accountDatabases.getLogDatabase(any()) } returns mockk(relaxed = true)
        mockkObject(AmberUtils)
        coEvery { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) } returns "ciphertext"
        try {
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
        } finally {
            unmockkObject(AmberUtils)
        }
    }

    @Test
    fun `proxy account rejects v3 crypto via content provider without looking up permissions`() = withMockedMatrixCursor {
        every { account.isProxy } returns true
        mockkObject(AmberUtils)
        try {
            val cursor = queryV3Decrypt(kind = 30_000)

            assertNotNull(cursor)
            coVerify(exactly = 0) { AmberUtils.encryptOrDecryptData(any(), any(), any(), any(), any(), any()) }
            verify(exactly = 0) { dao.getSignPolicy(any()) }
            verify(exactly = 0) { dao.getPermission(any(), any<String>()) }
        } finally {
            unmockkObject(AmberUtils)
        }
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
}
