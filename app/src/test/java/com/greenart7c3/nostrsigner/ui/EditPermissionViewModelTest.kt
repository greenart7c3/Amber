package com.greenart7c3.nostrsigner.ui

import com.greenart7c3.nostrsigner.common.SIGN_POLICY_FULLY_TRUST
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_MANUAL
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationDaos
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.PermissionLookupDao
import com.greenart7c3.nostrsigner.database.PermissionMaintenanceDao
import com.greenart7c3.nostrsigner.database.PermissionWriteDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditPermissionViewModelTest {
    private val appDao = mockk<ApplicationDao>(relaxed = true)
    private val permissionLookupDao = mockk<PermissionLookupDao>(relaxed = true)
    private val permissionWriteDao = mockk<PermissionWriteDao>(relaxed = true)
    private val permissionMaintenanceDao = mockk<PermissionMaintenanceDao>(relaxed = true)
    private val accountRepository = mockk<AccountRepository> {
        every { daos(any()) } returns ApplicationDaos(
            applicationDao = appDao,
            applicationListDao = mockk(relaxed = true),
            applicationWriteDao = mockk(relaxed = true),
            permissionLookupDao = permissionLookupDao,
            permissionWriteDao = permissionWriteDao,
            permissionMaintenanceDao = permissionMaintenanceDao,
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
    fun `load returns application signPolicy and grants`() = runBlocking {
        val entity = ApplicationEntity.empty().copy(
            key = "app-1",
            isConnected = true,
            signPolicy = SIGN_POLICY_FULLY_TRUST,
        )
        val grant = ApplicationPermissionsEntity(1, "app-1", "SIGN_EVENT", 5, false, 4, 0L, Long.MAX_VALUE / 1000)
        coEvery { appDao.getByKey("app-1") } returns ApplicationWithPermissions(entity, mutableListOf(grant))
        coEvery { permissionLookupDao.getAllByKey("app-1") } returns listOf(grant)

        val viewModel = EditPermissionViewModel(accountRepository)
        val loaded = viewModel.load("npub1test", "app-1")

        assertEquals(SIGN_POLICY_FULLY_TRUST, loaded?.second?.signPolicy)
        assertEquals(1, loaded?.first?.size)
        assertEquals(5, loaded?.first?.first()?.kind)
    }

    @Test
    fun `load returns null when application does not exist`() = runBlocking {
        coEvery { appDao.getByKey("missing") } returns null

        val viewModel = EditPermissionViewModel(accountRepository)
        assertNull(viewModel.load("npub1test", "missing"))
    }

    @Test
    fun `removeAll revokes signPolicy to manual before deleting permissions`() = runBlocking {
        val viewModel = EditPermissionViewModel(accountRepository)
        val done = CompletableDeferred<Unit>()

        viewModel.removeAll("npub1test", "app-1") { done.complete(Unit) }
        done.await()

        coVerifyOrder {
            permissionMaintenanceDao.updateSignPolicy("app-1", SIGN_POLICY_MANUAL)
            permissionWriteDao.deletePermissions("app-1")
        }
    }

    @Test
    fun `updateSignPolicy delegates and evicts cached signPolicy`() = runBlocking {
        val raw = relaxedApplicationDaos()
        val cached = ApplicationDaos.cached(raw)
        var storedPolicy = SIGN_POLICY_FULLY_TRUST
        every { raw.permissionLookupDao.getSignPolicy("app-1") } answers { storedPolicy }
        val updated = CompletableDeferred<Unit>()
        coEvery { raw.permissionMaintenanceDao.updateSignPolicy("app-1", SIGN_POLICY_MANUAL) } answers {
            storedPolicy = SIGN_POLICY_MANUAL
            updated.complete(Unit)
        }
        val repo = mockk<AccountRepository> {
            every { daos("npub1test") } returns cached
        }

        assertEquals(SIGN_POLICY_FULLY_TRUST, cached.permissionLookupDao.getSignPolicy("app-1"))

        val viewModel = EditPermissionViewModel(repo)
        viewModel.updateSignPolicy("npub1test", "app-1", SIGN_POLICY_MANUAL)
        updated.await()

        coVerify(timeout = 5_000, exactly = 1) { raw.permissionMaintenanceDao.updateSignPolicy("app-1", SIGN_POLICY_MANUAL) }
        assertEquals(SIGN_POLICY_MANUAL, cached.permissionLookupDao.getSignPolicy("app-1"))
    }
}
