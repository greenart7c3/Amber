package com.greenart7c3.nostrsigner.ui

import android.content.Context
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.database.AppDatabase
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.ApplicationWriteDao
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditConfigurationViewModelTest {
    private val appContext = mockk<Context>(relaxed = true)
    private val appDao = mockk<ApplicationDao>(relaxed = true)
    private val appWriteDao = mockk<ApplicationWriteDao>(relaxed = true)
    private val permissionWriteDao = mockk<PermissionWriteDao>(relaxed = true)
    private val historyDao = mockk<HistoryDao>(relaxed = true)
    private val relayClient = mockk<RelayClient>(relaxed = true)
    private val accountRepository = mockk<AccountRepository> {
        every { getDatabase(any()) } returns mockk<AppDatabase> { every { dao() } returns appDao }
        every { getHistoryDatabase(any()) } returns mockk<HistoryDatabase> { every { dao() } returns historyDao }
        every { daos(any()) } returns ApplicationDaos(
            applicationDao = appDao,
            applicationListDao = mockk(),
            applicationWriteDao = appWriteDao,
            permissionLookupDao = mockk(),
            permissionWriteDao = permissionWriteDao,
            permissionMaintenanceDao = mockk(),
        )
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `connected nip46 app loads editable relays and blocks saving empty relay list`() = runBlocking {
        val relay1 = NormalizedRelayUrl("wss://relay1.example.com")
        val relay2 = NormalizedRelayUrl("wss://relay2.example.com")
        val entity = ApplicationEntity.empty().copy(
            key = "app-key",
            name = "Ditto",
            relays = listOf(relay1, relay2),
            isConnected = true,
            secret = "sec",
        )
        coEvery { appDao.getByKey("app-key") } returns ApplicationWithPermissions(entity, mutableListOf())

        val viewModel = EditConfigurationViewModel(appContext, accountRepository, relayClient)
        val config = viewModel.load("npub1test", "app-key")

        assertTrue(config?.showRelays == true)
        assertTrue(config?.isConnected == true)

        var emptyTriggered = false
        var doneTriggered = false
        viewModel.update(
            npub = "npub1test",
            name = "Ditto",
            relays = emptyList(),
            closeApplication = true,
            onEmptyRelays = { emptyTriggered = true },
            onDone = { doneTriggered = true },
        )

        assertTrue(emptyTriggered)
        assertEquals(false, doneTriggered)
        coVerify(exactly = 0) { appWriteDao.delete(any<ApplicationEntity>()) }
        coVerify(exactly = 0) { relayClient.checkForNewRelaysAndUpdateAllFilters(any()) }
    }

    @Test
    fun `update and delete persist changes and refresh relay filters`() = runBlocking {
        val relay1 = NormalizedRelayUrl("wss://relay1.example.com")
        val relay2 = NormalizedRelayUrl("wss://relay2.example.com")
        val entity = ApplicationEntity.empty().copy(
            key = "app-key",
            name = "Ditto",
            relays = listOf(relay1, relay2),
            isConnected = true,
        )
        coEvery { appDao.getByKey("app-key") } returns ApplicationWithPermissions(entity, mutableListOf())

        val viewModel = EditConfigurationViewModel(appContext, accountRepository, relayClient)
        viewModel.load("npub1test", "app-key")

        val inserted = slot<ApplicationWithPermissions>()
        coEvery { permissionWriteDao.insertApplicationWithPermissions(capture(inserted)) } returns Unit

        val updateDone = kotlinx.coroutines.CompletableDeferred<Unit>()
        viewModel.update(
            npub = "npub1test",
            name = "Ditto",
            relays = listOf(relay2),
            closeApplication = false,
            onDone = { updateDone.complete(Unit) },
        )
        updateDone.await()

        assertEquals(listOf(relay2), inserted.captured.application.relays)
        coVerify(exactly = 1) { relayClient.checkForNewRelaysAndUpdateAllFilters(any()) }

        val deleteDone = kotlinx.coroutines.CompletableDeferred<Unit>()
        viewModel.delete("npub1test") { deleteDone.complete(Unit) }
        deleteDone.await()

        coVerify(exactly = 2) { relayClient.checkForNewRelaysAndUpdateAllFilters(any()) }
    }
}
