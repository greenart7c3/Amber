package com.greenart7c3.nostrsigner.ui.components

import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.models.IntentData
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IntentSingleEventViewModelTest {
    private val saved = mockk<ApplicationWithPermissions>()
    private val dao = mockk<ApplicationDao> { coEvery { getByKey(any()) } returns saved }
    private val accountRepository = mockk<AccountRepository> {
        every { daos(any()).applicationDao } returns dao
    }

    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After
    fun tearDown() = Dispatchers.resetMain()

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
        assertEquals(LoadedIntentApplication(request, saved), loaded)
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
        assertEquals(LoadedIntentApplication(second, null), loaded)
    }
}
