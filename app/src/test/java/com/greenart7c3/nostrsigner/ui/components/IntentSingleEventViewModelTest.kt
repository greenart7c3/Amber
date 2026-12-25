package com.greenart7c3.nostrsigner.ui.components

import android.content.Context
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_FULLY_TRUST
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.PermissionMaintenanceDao
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.ReturnType
import com.greenart7c3.nostrsigner.service.CallerCertResolver
import com.greenart7c3.nostrsigner.service.InstalledSigners
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IntentSingleEventViewModelTest {
    private val context = mockk<Context>(relaxed = true)
    private val saved = mockk<ApplicationWithPermissions>()
    private val dao = mockk<ApplicationDao> { coEvery { getByKey(any()) } returns saved }
    private val maintenanceDao = mockk<PermissionMaintenanceDao>(relaxed = true)
    private val accountRepository = mockk<AccountRepository> {
        every { daos(any()) } returns relaxedApplicationDaos(applicationDao = dao, permissionMaintenanceDao = maintenanceDao)
    }

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun savedApp(certHash: String, signPolicy: Int = SIGN_POLICY_FULLY_TRUST) = ApplicationWithPermissions(
        application = ApplicationEntity.empty().copy(
            key = "com.example.app",
            signPolicy = signPolicy,
            signingCertHash = certHash,
        ),
        permissions = mutableListOf(),
    )

    private fun psbtIntent() = IntentData(
        data = "psbt",
        name = "",
        type = SignerType.SIGN_PSBT,
        pubKey = "",
        id = "1",
        callBackUrl = null,
        compression = CompressionType.NONE,
        returnType = ReturnType.SIGNATURE,
        permissions = null,
        currentAccount = "",
        route = null,
        event = null,
        encryptedData = null,
    )

    @Test
    fun `a browser deep link without a calling package never loads the application every site shares`() {
        val viewModel = IntentSingleEventViewModel(accountRepository)

        viewModel.load(mockk<IntentData>(), "npub1", packageName = null)

        verify(exactly = 0) { accountRepository.daos(any()) }
        assertNull(viewModel.loaded.value)
    }

    @Test
    fun `a native app's request loads its saved application`() = runBlocking {
        val viewModel = IntentSingleEventViewModel(accountRepository)
        val request = mockk<IntentData>()

        viewModel.load(request, "npub1", packageName = "com.example.app")

        val loaded = withTimeout(5_000) { viewModel.loaded.first { it?.intentData === request } }
        coVerify(exactly = 1) { dao.getByKey("com.example.app") }
        assertEquals(LoadedIntentApplication(request, saved, npub = "npub1"), loaded)
    }

    @Test
    fun `a later request reusing the request id is judged on the grants saved now, not on the first load`() = runBlocking {
        val viewModel = IntentSingleEventViewModel(accountRepository)
        val first = mockk<IntentData>()
        viewModel.load(first, "npub1", packageName = "com.example.app")
        withTimeout(5_000) { viewModel.loaded.first { it?.intentData === first } }

        coEvery { dao.getByKey("com.example.app") } returns null
        val second = mockk<IntentData>()
        viewModel.load(second, "npub1", packageName = "com.example.app")

        val loaded = withTimeout(5_000) { viewModel.loaded.first { it?.intentData === second } }
        coVerify(exactly = 2) { dao.getByKey("com.example.app") }
        assertEquals(LoadedIntentApplication(second, null, npub = "npub1"), loaded)
    }

    @Test
    fun `certificate mismatch flags warning and disables full-trust auto-approval`() = runBlocking {
        val certA = "aa".repeat(32)
        val certB = "bb".repeat(32)
        coEvery { dao.getByKey("com.example.app") } returns savedApp(certA, SIGN_POLICY_FULLY_TRUST)
        val resolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(certB))
        }
        val viewModel = IntentSingleEventViewModel(accountRepository, context, resolver)
        val request = psbtIntent()

        viewModel.load(request, "npub1", packageName = "com.example.app")

        val loaded = withTimeout(5_000) { viewModel.loaded.first { it?.intentData === request } }!!
        assertTrue(loaded.certificateMismatch)
        assertNull(loaded.remembered("com.example.app"))
        verify(exactly = 0) { maintenanceDao.updateSigningCertHash(any(), any()) }
    }

    @Test
    fun `pre-upgrade empty pin silently TOFU-pins and preserves remembered full trust`() = runBlocking {
        val certA = "aa".repeat(32)
        coEvery { dao.getByKey("com.example.app") } returns savedApp("", SIGN_POLICY_FULLY_TRUST)
        val resolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String) = InstalledSigners(setOf(certA))
        }
        val viewModel = IntentSingleEventViewModel(accountRepository, context, resolver)
        val request = psbtIntent()

        viewModel.load(request, "npub1", packageName = "com.example.app")

        val loaded = withTimeout(5_000) { viewModel.loaded.first { it?.intentData === request } }!!
        assertFalse(loaded.certificateMismatch)
        assertEquals(true, loaded.remembered("com.example.app"))
        verify(exactly = 1) { maintenanceDao.updateSigningCertHash("com.example.app", certA) }
    }

    @Test
    fun `unverifiable certificate disables remembered auto-approval without showing mismatch`() = runBlocking {
        val certA = "aa".repeat(32)
        coEvery { dao.getByKey("com.example.app") } returns savedApp(certA, SIGN_POLICY_FULLY_TRUST)
        val resolver = object : CallerCertResolver {
            override fun resolveInstalledSigners(context: Context, packageName: String): InstalledSigners? = null
        }
        val viewModel = IntentSingleEventViewModel(accountRepository, context, resolver)
        val request = psbtIntent()

        viewModel.load(request, "npub1", packageName = "com.example.app")

        val loaded = withTimeout(5_000) { viewModel.loaded.first { it?.intentData === request } }!!
        assertFalse(loaded.certificateMismatch)
        assertTrue(loaded.certificateUnverifiable)
        assertNull(loaded.remembered("com.example.app"))
    }
}
