package com.greenart7c3.nostrsigner.ui.components

import com.greenart7c3.nostrsigner.common.EncryptionType
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.service.BunkerResponder
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BunkerSingleEventViewModelTest {
    private val clientKey = "ab".repeat(32)
    private val saved = ApplicationWithPermissions(ApplicationEntity.empty().copy(key = clientKey, name = "Damus"), mutableListOf())
    private val dao = mockk<ApplicationDao>(relaxed = true)
    private val accountRepository = mockk<AccountRepository> { every { daos(any()).applicationDao } returns dao }
    private val responder = mockk<BunkerResponder>(relaxed = true)
    private val account = mockk<Account> { every { npub } returns "npub1" }
    private val approval = ConnectApproval(null, 0, true, RememberType.ALWAYS, null, account)

    private fun connect(secret: String? = null, isNostrConnectUri: Boolean = true) = AmberBunkerRequest(
        request = BunkerRequestConnect(id = "1", remoteKey = clientKey, secret = secret),
        localKey = clientKey,
        relays = emptyList(),
        currentAccount = "npub1",
        nostrConnectSecret = "",
        closeApplication = true,
        name = "",
        signedEvent = null,
        encryptedData = null,
        encryptionType = EncryptionType.NIP44,
        isNostrConnectUri = isNostrConnectUri,
    )

    private fun viewModel() = BunkerSingleEventViewModel(accountRepository, responder, CoroutineScope(Dispatchers.Unconfined))

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a connect with a secret loads the app saved under that secret`() = runBlocking {
        coEvery { dao.getBySecret("s3cret") } returns saved
        val request = connect(secret = "s3cret")
        val viewModel = viewModel()

        viewModel.load(request, "npub1")

        val loaded = withTimeout(5_000) { viewModel.loaded.first { it?.request === request } }!!
        assertSame(request, loaded.request)
        assertEquals("Damus", loaded.application?.application?.name)
        coVerify(exactly = 1) { dao.getBySecret("s3cret") }
        coVerify(exactly = 0) { dao.getByKey(any()) }
    }

    @Test
    fun `a later request reusing the JSON-RPC id is judged on the grants saved now, not on the first load`() = runBlocking {
        coEvery { dao.getByKey(clientKey) } returns saved
        val first = connect(isNostrConnectUri = false)
        val viewModel = viewModel()
        viewModel.load(first, "npub1")
        withTimeout(5_000) { viewModel.loaded.first { it?.request === first } }

        coEvery { dao.getByKey(clientKey) } returns null
        val second = connect(isNostrConnectUri = false)
        viewModel.load(second, "npub1")

        val loaded = withTimeout(5_000) { viewModel.loaded.first { it?.request === second } }!!
        coVerify(exactly = 2) { dao.getByKey(clientKey) }
        assertSame(second, loaded.request)
        assertNull(loaded.application)
    }

    @Test
    fun `a connect replacing nothing is answered at once`() {
        coEvery { dao.getByKey(any()) } returns null
        coEvery { dao.getByName(any()) } returns null
        val request = connect()
        val viewModel = viewModel()

        viewModel.approveConnect(BunkerSingleRequest(request, account, null), approval, onLoading = {})

        verify(timeout = 5_000) { responder.sendResult(oldKey = "", account = account, key = clientKey, response = "ack", bunkerRequest = any(), kind = null, onLoading = any(), permissions = null, appName = any(), signPolicy = 0, shouldCloseApplication = true, rememberType = RememberType.ALWAYS, deleteAfter = null) }
        assertNull(viewModel.replacePrompt.value)
    }

    @Test
    fun `an explicit deleteAfter override is forwarded on connect approval`() {
        coEvery { dao.getByKey(any()) } returns null
        coEvery { dao.getByName(any()) } returns null
        val request = connect()
        val viewModel = viewModel()
        val explicit = ConnectApproval(null, 1, true, RememberType.ALWAYS, 1_800_000_000L, account)

        viewModel.approveConnect(BunkerSingleRequest(request, account, null), explicit, onLoading = {})

        verify(timeout = 5_000) { responder.sendResult(oldKey = "", account = account, key = clientKey, response = "ack", bunkerRequest = any(), kind = null, onLoading = any(), permissions = null, appName = any(), signPolicy = 1, shouldCloseApplication = true, rememberType = RememberType.ALWAYS, deleteAfter = 1_800_000_000L) }
    }

    @Test
    fun `a nostrconnect URI reusing a saved key asks before replacing it`() = runBlocking {
        coEvery { dao.getByKey(clientKey) } returns saved
        val request = connect()
        val viewModel = viewModel()

        viewModel.approveConnect(BunkerSingleRequest(request, account, null), approval, onLoading = {})

        val prompt = withTimeout(5_000) { viewModel.replacePrompt.filterNotNull().first() }
        coVerify(exactly = 1) { dao.getByKey(clientKey) }
        assertEquals("Damus", prompt.existingName)
        assertFalse(prompt.canCreateNew)
        verify(exactly = 0) { responder.sendResult(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }

        viewModel.replaceConnection(onLoading = {})

        verify { responder.sendResult(oldKey = clientKey, account = account, key = clientKey, response = "ack", bunkerRequest = any(), kind = null, onLoading = any(), permissions = null, appName = any(), signPolicy = 0, shouldCloseApplication = true, rememberType = RememberType.ALWAYS, deleteAfter = null) }
        assertNull("an answered prompt never comes back", viewModel.replacePrompt.value)
    }
}
