package com.greenart7c3.nostrsigner.service

import android.content.Context
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.ReturnType
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class IntentUtilsProxyIntentTest {
    private val context = mockk<Context>(relaxed = true)
    private lateinit var accountRepository: AccountRepository
    private lateinit var applicationDao: ApplicationDao
    private lateinit var permissionWriteDao: PermissionWriteDao
    private lateinit var proxyAccount: Account
    private lateinit var normalAccount: Account

    companion object {
        private val HEX = "ab".repeat(32)
        private val PROXY_NPUB = HEX.hexToByteArray().toNpub()
        private const val CALLER = "com.amethyst"
    }

    @Before
    fun setUp() {
        mockkObject(AmberLog)
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.d(any(), any(), any()) } returns Unit
        every { AmberLog.e(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any(), any()) } returns Unit

        val historyDao = mockk<HistoryDao>(relaxed = true)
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
        IntentUtils.install(
            accounts = accountRepository,
            scope = CoroutineScope(Dispatchers.Unconfined),
            payloadStore = mockk(relaxed = true),
            mainActivity = { null },
        )
        ProxyIntentHandler.install(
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
        unmockkAll()
    }

    private fun intentData(
        type: SignerType = SignerType.GET_PUBLIC_KEY,
        currentAccount: String = PROXY_NPUB,
    ) = IntentData(
        data = "",
        name = "Amethyst",
        type = type,
        pubKey = HEX,
        id = "id-1",
        callBackUrl = null,
        compression = CompressionType.NONE,
        returnType = ReturnType.SIGNATURE,
        permissions = null,
        currentAccount = currentAccount,
        route = null,
        event = null,
        encryptedData = null,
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
}
