package com.greenart7c3.nostrsigner.ui

import com.greenart7c3.nostrsigner.AccountPreferences
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.service.ApplicationBackup
import com.greenart7c3.nostrsigner.service.ApplicationBackupRestore
import com.greenart7c3.nostrsigner.service.RestoreResult
import com.greenart7c3.nostrsigner.service.newTestAccount
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountStateViewModelRestoreTest {
    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            mockkObject(
                BuildFlavorChecker,
                LocalPreferences,
                AccountStorage,
                SavedAccounts,
                AccountPreferences,
                ApplicationBackup,
                ApplicationBackupRestore,
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            unmockkObject(
                BuildFlavorChecker,
                LocalPreferences,
                AccountStorage,
                SavedAccounts,
                AccountPreferences,
                ApplicationBackup,
                ApplicationBackupRestore,
            )
        }
    }

    private val callingThreadScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val amber = mockk<Amber>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        clearMocks(
            BuildFlavorChecker,
            LocalPreferences,
            AccountStorage,
            SavedAccounts,
            AccountPreferences,
            ApplicationBackup,
            ApplicationBackupRestore,
            answers = true,
            recordedCalls = true,
            childMocks = false,
        )
        every { BuildFlavorChecker.isOfflineFlavor() } returns false

        every { SavedAccounts.current(any()) } returns null
        every { SavedAccounts.all(any()) } returns emptyList()
        coEvery { AccountStorage.all(any()) } returns emptyList()
        every { AccountStorage.loadSync(any(), any()) } returns null
        coEvery { AccountStorage.load(any(), any()) } returns null
        val publishConsentAfterLogoutWipedThePrefs = false
        every { AccountPreferences.getBackupApplications(any(), any()) } returns publishConsentAfterLogoutWipedThePrefs

        val dao = mockk<ApplicationDao>(relaxed = true)
        coEvery { dao.getAll(any()) } returns emptyList()
        every { amber.applicationIOScope } returns callingThreadScope
        every { amber.accountDatabases.daos(any()) } returns relaxedApplicationDaos(applicationDao = dao)

        coEvery { ApplicationBackup.resolveReadRelays(any(), any(), any()) } returns setOf(mockk())
        coEvery { ApplicationBackup.fetchLatestBackupEvent(any(), any(), any()) } returns null
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `maybeOfferRestore reaches relay fetch even with backup publishing disabled`() {
        val viewModel = newViewModel()
        val account = newTestAccount(callingThreadScope)

        viewModel.maybeOfferRestore(account)

        coVerify {
            ApplicationBackup.resolveReadRelays(account, any(), any())
            ApplicationBackup.fetchLatestBackupEvent(account, any(), any())
        }
        assertNull(viewModel.restorePrompt.value)
    }

    @Test
    fun `acceptRestore restores only the selected applications`() {
        val viewModel = newViewModel()
        val account = newTestAccount(callingThreadScope)
        val kept = backupApp("kept")
        val payload = BackupPayload(applications = listOf(kept, backupApp("unchecked")))
        viewModel.restorePrompt.value = RestorePromptState.Found(account, payload, createdAt = 0)
        val restored = slot<BackupPayload>()
        coEvery { ApplicationBackupRestore.restoreFromPayload(any(), capture(restored), any(), any()) } returns RestoreResult.Success(1, 0)

        viewModel.acceptRestore(listOf(kept)) { }

        assertEquals(listOf(kept), restored.captured.applications)
        assertNull(viewModel.restorePrompt.value)
    }

    @Test
    fun `consumeRoute clears pendingRoute only for matching account without replacing LoggedIn state`() {
        val viewModel = newViewModel()
        val account = newTestAccount(callingThreadScope)

        viewModel.startUI(account, "EditConfiguration/app-key")
        val stateBefore = viewModel.accountContent.value
        assertEquals(PendingAccountRoute(account.npub, "EditConfiguration/app-key"), viewModel.pendingRoute.value)

        viewModel.consumeRoute("npub1otheraccount")
        assertEquals(PendingAccountRoute(account.npub, "EditConfiguration/app-key"), viewModel.pendingRoute.value)

        viewModel.consumeRoute(account.npub)

        assertNull(viewModel.pendingRoute.value)
        assertSame(stateBefore, viewModel.accountContent.value)
    }

    @Test
    fun `openFirstImportedAccount skips relay restore only when that account already restored embedded apps`() = runBlocking {
        val viewModel = newViewModel()
        val firstAccount = newTestAccount(callingThreadScope)
        val otherAccount = newTestAccount(callingThreadScope)
        coEvery { AccountStorage.all(any()) } returns listOf(firstAccount, otherAccount)
        coEvery { AccountStorage.load(any(), firstAccount.npub) } returns firstAccount

        viewModel.openFirstImportedAccount(restoredAppsNpubs = setOf(firstAccount.npub))
        coVerify(exactly = 0) { ApplicationBackup.fetchLatestBackupEvent(firstAccount, any(), any()) }

        viewModel.openFirstImportedAccount(restoredAppsNpubs = setOf(otherAccount.npub))
        coVerify(exactly = 1) { ApplicationBackup.fetchLatestBackupEvent(firstAccount, any(), any()) }
    }

    private fun newViewModel() = AccountStateViewModel(
        npub = null,
        appContext = amber,
        settingsStore = amber,
        accountRepository = amber.accountDatabases,
        relayClient = amber.relayClient,
        appScope = callingThreadScope,
    )

    private fun backupApp(key: String) = BackupApplication(
        key = key,
        name = key,
        relays = emptyList(),
        url = "",
        icon = "",
        description = "",
        pubKey = "",
        isConnected = true,
        secret = "",
        useSecret = false,
        signPolicy = 1,
        closeApplication = true,
        deleteAfter = 0,
        lastUsed = 0,
        permissions = emptyList(),
    )
}
