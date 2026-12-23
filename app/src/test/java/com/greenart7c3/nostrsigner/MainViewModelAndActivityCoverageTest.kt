package com.greenart7c3.nostrsigner

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.CompressionType
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.ReturnType
import com.greenart7c3.nostrsigner.service.BunkerRequestUtils
import com.greenart7c3.nostrsigner.service.IntentUtils
import com.greenart7c3.nostrsigner.service.ProxyIntentHandler
import com.greenart7c3.nostrsigner.ui.AccountStateViewModel
import com.greenart7c3.nostrsigner.ui.navigation.Route
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestPing
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.verify
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class MainViewModelAndActivityCoverageTest {
    private val keyPair1 = KeyPair()
    private val npub1 = keyPair1.pubKey.toNpub()
    private val keyPair2 = KeyPair()
    private val hex2 = keyPair2.pubKey.toHexKey()
    private val npub2 = keyPair2.pubKey.toNpub()

    private lateinit var appPrefs: FakePreferences
    private lateinit var application: Application
    private lateinit var viewModel: MainViewModel
    private lateinit var account1: Account

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(AmberLog, AccountStorage, BunkerRequestUtils, ProxyIntentHandler, IntentUtils)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkObject(AmberLog, AccountStorage, BunkerRequestUtils, ProxyIntentHandler, IntentUtils)
        }
    }

    @Before
    fun setUp() {
        clearMocks(AmberLog, AccountStorage, BunkerRequestUtils, ProxyIntentHandler, IntentUtils, answers = true, recordedCalls = true)
        SavedAccounts.invalidate()
        every { AmberLog.d(any(), any<String>()) } just runs
        every { AmberLog.e(any(), any<String>(), any()) } just runs
        every { BunkerRequestUtils.getBunkerRequests() } returns emptyList()
        every { IntentUtils.intents } returns MutableStateFlow<ImmutableList<IntentData>>(persistentListOf())
        every { IntentUtils.addAll(any()) } just runs
        coEvery { IntentUtils.persistNativeAppMetadata(any(), any(), any()) } just runs

        appPrefs = FakePreferences()
        application = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { getSharedPreferences("prefs", Context.MODE_PRIVATE) } returns appPrefs
        }
        SavedAccounts.replace(application, listOf(npub1, npub2))
        SavedAccounts.switchTo(application, npub1)
        account1 = Account(
            signer = NostrSignerInternal(keyPair1),
            name = MutableStateFlow("Alice"),
            picture = MutableStateFlow(""),
            signPolicy = 1,
            didBackup = true,
            scope = CoroutineScope(Dispatchers.Unconfined),
            keyAccessCheck = {},
        )
        viewModel = MainViewModel(application)
    }

    @After
    fun tearDown() {
        SavedAccounts.invalidate()
    }

    private fun sampleIntentData(id: String = "id1", event: Event? = null, owner: String = "") = IntentData(
        data = "data",
        name = "App",
        type = SignerType.GET_PUBLIC_KEY,
        pubKey = "",
        id = id,
        callBackUrl = null,
        compression = CompressionType.NONE,
        returnType = ReturnType.SIGNATURE,
        permissions = null,
        currentAccount = "",
        route = null,
        event = event,
        encryptedData = null,
        owner = owner,
    )

    @Test
    fun `getAccount resolves userFromIntent requestedAccount fallback and invalid hex`() {
        assertEquals(npub2, viewModel.getAccount(npub2))
        assertEquals(npub2, viewModel.getAccount(hex2))
        assertEquals(npub1, viewModel.getAccount("npub1unknown"))
        assertEquals(npub1, viewModel.getAccount("not-valid-hex-zz"))

        val eventFor2 = Event("id", hex2, 1L, 1, emptyArray(), "", "sig")
        every { IntentUtils.intents } returns MutableStateFlow<ImmutableList<IntentData>>(
            persistentListOf(sampleIntentData(event = eventFor2, owner = viewModel.ownerId)),
        )
        assertEquals(npub2, viewModel.getAccount(null))
        assertEquals(1, viewModel.ownIntents().size)

        every { IntentUtils.intents } returns MutableStateFlow<ImmutableList<IntentData>>(persistentListOf())
        val bunkerReq = AmberBunkerRequest(
            request = BunkerRequestPing("req1"),
            localKey = "lk",
            relays = emptyList(),
            currentAccount = npub2,
            nostrConnectSecret = "",
            closeApplication = false,
            name = "Client",
            signedEvent = null,
            encryptedData = null,
            encryptionType = com.greenart7c3.nostrsigner.common.EncryptionType.NIP44,
            isNostrConnectUri = false,
        )
        every { BunkerRequestUtils.getBunkerRequests() } returns listOf(bunkerReq)
        assertEquals(npub2, viewModel.getAccount(null))

        every { BunkerRequestUtils.getBunkerRequests() } returns emptyList()
        SavedAccounts.switchTo(application, "npub1deleted")
        assertEquals(npub1, viewModel.getAccount(null))
    }

    @Test
    fun `switchToRequestedAccount and showBunkerRequests delegate to AccountStateViewModel`() {
        val accountStateVm = mockk<AccountStateViewModel>(relaxed = true)
        viewModel.switchToRequestedAccount(null, accountStateVm)
        viewModel.switchToRequestedAccount(npub1, accountStateVm)
        viewModel.switchToRequestedAccount("npub1notinstalled", accountStateVm)
        verify(exactly = 0) { accountStateVm.switchUser(any(), any()) }

        viewModel.switchToRequestedAccount(hex2, accountStateVm, Route.Settings.route)
        verify(exactly = 1) { accountStateVm.switchUser(npub2, Route.Settings.route) }

        val latch = CountDownLatch(1)
        every { accountStateVm.switchUser(npub2, Route.IncomingRequest.route) } answers { latch.countDown() }
        val bunkerReq = AmberBunkerRequest(
            request = BunkerRequestPing("req2"),
            localKey = "lk",
            relays = emptyList(),
            currentAccount = npub2,
            nostrConnectSecret = "",
            closeApplication = false,
            name = "Client",
            signedEvent = null,
            encryptedData = null,
            encryptionType = com.greenart7c3.nostrsigner.common.EncryptionType.NIP44,
            isNostrConnectUri = false,
        )
        every { BunkerRequestUtils.getBunkerRequests() } returns listOf(bunkerReq)
        viewModel.showBunkerRequests(accountStateVm)
        assertTrue(latch.await(3, TimeUnit.SECONDS))
    }

    @Test
    fun `onNewIntent handles null account proxy handled unhandled callback and routing`() {
        val intent = mockk<Intent>(relaxed = true) {
            every { getStringExtra("route") } returns Route.UpdateSettings.route
            every { getStringExtra("current_user") } returns npub2
        }

        val nullAccountLatch = CountDownLatch(1)
        coEvery { AccountStorage.load(application) } returns null
        viewModel.onNewIntent(intent, "com.client", onProxyUnhandled = { nullAccountLatch.countDown() })
        assertTrue(nullAccountLatch.await(3, TimeUnit.SECONDS))

        coEvery { AccountStorage.load(application) } returns account1
        val data = sampleIntentData("id-10")
        coEvery { IntentUtils.getIntentData(application, intent, "com.client", Route.UpdateSettings.route, account1, null) } returns data
        coEvery { ProxyIntentHandler.handle(application, account1, data, "com.client") } returns false
        val unhandledLatch = CountDownLatch(1)
        viewModel.onNewIntent(intent, "com.client", onProxyUnhandled = { unhandledLatch.countDown() })
        assertTrue(unhandledLatch.await(3, TimeUnit.SECONDS))

        val switchLatch = CountDownLatch(1)
        every { IntentUtils.addAll(any()) } answers { switchLatch.countDown() }
        viewModel.onNewIntent(intent, "com.client", handleRoute = true)
        assertTrue(switchLatch.await(3, TimeUnit.SECONDS))
        val deadline = System.currentTimeMillis() + 2000
        while (viewModel.pendingAccountSwitch.value == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertEquals(PendingAccountSwitch(npub2, Route.UpdateSettings.route), viewModel.pendingAccountSwitch.value)
        assertTrue("id-10" in viewModel.addedIntentIds)
        coVerify { IntentUtils.persistNativeAppMetadata(application, account1, "com.client") }

        val sameUserIntent = mockk<Intent>(relaxed = true) {
            every { getStringExtra("route") } returns Route.Activities.route
            every { getStringExtra("current_user") } returns npub1
        }
        coEvery { IntentUtils.getIntentData(application, sameUserIntent, "com.client", Route.Activities.route, account1, null) } returns null
        viewModel.onNewIntent(sameUserIntent, "com.client", handleRoute = true)
        val deadline2 = System.currentTimeMillis() + 2000
        while (viewModel.pendingRoute.value == null && System.currentTimeMillis() < deadline2) {
            Thread.sleep(10)
        }
        assertEquals(Route.Activities.route, viewModel.pendingRoute.value)
    }

    @Test
    fun `ActivityContent helpers and routeBackStack cover all branches`() {
        val pm = mockk<PackageManager>()
        val appInfo = mockk<ApplicationInfo>()
        val ctx = mockk<Context> { every { packageManager } returns pm }
        every { pm.getApplicationInfo("com.example.ok", 0) } returns appInfo
        every { pm.getApplicationLabel(appInfo) } returns "  Nice App\n"
        every { pm.getApplicationInfo("com.example.missing", 0) } throws PackageManager.NameNotFoundException()

        assertNull(ctx.callerAppName(null))
        assertEquals("Nice App", ctx.callerAppName("com.example.ok"))
        assertNull(ctx.callerAppName("com.example.missing"))

        val intent = mockk<Intent>(relaxed = true) { every { getStringExtra("current_user") } returns npub2 }
        assertEquals(npub2, viewModel.requestedAccount(intent))
        assertEquals(npub1, viewModel.requestedAccount(null))

        assertEquals(listOf(Route.Settings.route, Route.UpdateSettings.route), routeBackStack(Route.UpdateSettings.route))
        assertEquals(listOf(Route.Applications.route, Route.NewApplication.route), routeBackStack(Route.NewApplication.route))
        assertEquals(listOf(Route.Applications.route, Route.Activities.route), routeBackStack(Route.Activities.route))
        assertEquals(listOf(Route.Settings.route), routeBackStack(Route.Settings.route))
    }
}
