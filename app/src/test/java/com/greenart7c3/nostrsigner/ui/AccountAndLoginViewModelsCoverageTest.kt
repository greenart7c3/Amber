package com.greenart7c3.nostrsigner.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.viewmodel.CreationExtras
import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupDecryptResult
import com.greenart7c3.nostrsigner.common.backup.BackupFileFormat
import com.greenart7c3.nostrsigner.common.backup.BackupInspectionResult
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.common.backup.DecryptedBackupAccount
import com.greenart7c3.nostrsigner.common.backup.ParsedBackupFile
import com.greenart7c3.nostrsigner.common.backup.ParsedBackupLine
import com.greenart7c3.nostrsigner.common.backup.decryptBackupFile
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationDao
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.relaxedApplicationDaos
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.service.AccountExportService
import com.greenart7c3.nostrsigner.service.AndroidFileInspectResult
import com.greenart7c3.nostrsigner.service.AndroidRestoreSelection
import com.greenart7c3.nostrsigner.service.AndroidRestoreSummary
import com.greenart7c3.nostrsigner.service.ApplicationBackup
import com.greenart7c3.nostrsigner.service.ApplicationBackupPayloads
import com.greenart7c3.nostrsigner.service.ApplicationBackupRestore
import com.greenart7c3.nostrsigner.service.RestoreResult
import com.greenart7c3.nostrsigner.service.TorManager
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip19Bech32.toNsec
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountAndLoginViewModelsCoverageTest {
    private val keyPair = KeyPair()
    private val npub = keyPair.pubKey.toNpub()
    private lateinit var appScope: CoroutineScope
    private lateinit var context: Context
    private lateinit var settingsStore: SettingsStore
    private lateinit var appDao: ApplicationDao
    private lateinit var accountRepository: AccountRepository
    private lateinit var relayClient: RelayClient
    private lateinit var account: Account

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkStatic("com.greenart7c3.nostrsigner.common.backup.BackupFileCodecKt")
            mockkObject(
                AmberLog,
                AccountStorage,
                SavedAccounts,
                LocalPreferences,
                BuildFlavorChecker,
                TorManager,
                ApplicationBackup,
                ApplicationBackupPayloads,
                ApplicationBackupRestore,
                AccountExportService,
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic("com.greenart7c3.nostrsigner.common.backup.BackupFileCodecKt")
            unmockkObject(
                AmberLog,
                AccountStorage,
                SavedAccounts,
                LocalPreferences,
                BuildFlavorChecker,
                TorManager,
                ApplicationBackup,
                ApplicationBackupPayloads,
                ApplicationBackupRestore,
                AccountExportService,
            )
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        clearStaticMockk(Class.forName("com.greenart7c3.nostrsigner.common.backup.BackupFileCodecKt").kotlin)
        clearMocks(
            AmberLog,
            AccountStorage,
            SavedAccounts,
            LocalPreferences,
            BuildFlavorChecker,
            TorManager,
            ApplicationBackup,
            ApplicationBackupPayloads,
            ApplicationBackupRestore,
            AccountExportService,
            answers = true,
            recordedCalls = true,
        )
        every { AmberLog.d(any(), any<String>()) } just runs
        every { AmberLog.e(any(), any<String>(), any()) } just runs
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { LocalPreferences.saveSettingsToEncryptedStorage(any(), any()) } just runs
        every { TorManager.start(any(), any()) } just runs
        coEvery { AccountStorage.save(any(), any(), any(), any(), any()) } just runs
        coEvery { AccountStorage.login(any(), any(), any(), any(), any()) } just runs
        coEvery { AccountStorage.all(any()) } returns emptyList()
        every { SavedAccounts.all(any()) } returns emptyList()
        every { SavedAccounts.current(any()) } returns null
        every { SavedAccounts.contains(any(), any()) } returns false
        every { SavedAccounts.switchTo(any(), any()) } just runs

        appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        context = mockk(relaxed = true) { every { applicationContext } returns this }
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings()
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        appDao = mockk(relaxed = true)
        accountRepository = mockk(relaxed = true) {
            every { daos(any()) } returns relaxedApplicationDaos(applicationDao = appDao)
        }
        relayClient = mockk(relaxed = true)
        account = Account(
            signer = NostrSignerInternal(keyPair),
            name = MutableStateFlow("Alice"),
            picture = MutableStateFlow(""),
            signPolicy = 1,
            didBackup = true,
            scope = appScope,
            appContext = context,
            keyAccessCheck = {},
        )
    }

    @After
    fun tearDown() {
        runBlocking { appScope.coroutineContext[Job]?.cancelAndJoin() }
        Dispatchers.resetMain()
    }

    @Test
    fun `AccountStateViewModel handles init loggedOff switchUser consumeRoute and logOff`() = runBlocking {
        val loggedOffVm = AccountStateViewModel(null, context, settingsStore, accountRepository, relayClient, appScope)
        assertTrue(loggedOffVm.accountContent.value is AccountState.LoggedOff)

        every { SavedAccounts.current(context) } returns npub
        every { SavedAccounts.all(context) } returns listOf(AccountInfo(npub, false))
        coEvery { AccountStorage.load(context, npub) } returns account

        val vm = AccountStateViewModel.factory(
            npub = { npub },
            appContext = context,
            settingsStore = settingsStore,
            accountRepository = accountRepository,
            relayClient = relayClient,
            appScope = appScope,
        ).create(AccountStateViewModel::class.java, CreationExtras.Empty)
        assertTrue(vm.accountContent.value is AccountState.LoggedIn)

        vm.switchUser(npub, "Settings")
        assertEquals(PendingAccountRoute(npub, "Settings"), vm.pendingRoute.value)
        vm.consumeRoute("other")
        assertNotNull(vm.pendingRoute.value)
        vm.consumeRoute(npub)
        assertNull(vm.pendingRoute.value)

        coEvery { AccountStorage.logout(npub, context) } returns true
        vm.logOff(npub)
        assertTrue(vm.accountContent.value is AccountState.LoggedOff)
        coVerify { relayClient.checkForNewRelaysAndUpdateAllFilters() }
    }

    private fun sampleBackupApp(key: String = "app1") = BackupApplication(
        key = key,
        name = "Damus",
        relays = emptyList(),
        url = "",
        icon = "",
        description = "",
        pubKey = account.hexKey,
        isConnected = true,
        secret = "",
        useSecret = false,
        signPolicy = 1,
        deleteAfter = 0L,
        lastUsed = 0L,
        permissions = emptyList(),
    )

    @Test
    fun `AccountStateViewModel handles startUI newKey and startProxyUI`() = runBlocking {
        val vm = AccountStateViewModel(null, context, settingsStore, accountRepository, relayClient, appScope)
        coEvery { appDao.getAll(any()) } returns emptyList()
        coEvery { ApplicationBackup.resolveReadRelays(any(), any(), any()) } returns emptySet()
        coEvery { ApplicationBackup.fetchLatestBackupEvent(any(), any(), any()) } returns null

        vm.startUI(keyPair, "Applications", TorMode.BUILTIN, 9050, 1)
        assertTrue(vm.accountContent.value is AccountState.LoggedIn)
        verify { TorManager.start(context, appScope) }

        val seedWords = generateNewKey().seedWords
        vm.newKey(TorMode.BUILTIN, 9050, 1, seedWords, "Bob")
        assertTrue(vm.accountContent.value is AccountState.LoggedIn)
        coVerify { relayClient.reconnect() }

        val remoteHex = KeyPair().pubKey.toHexKey()
        val remoteNpub = KeyPair(pubKey = com.vitorpamplona.quartz.utils.Hex.decode(remoteHex)).pubKey.toNpub()
        every { SavedAccounts.contains(context, remoteNpub) } returns true
        coEvery { AccountStorage.load(context, remoteNpub) } returns account
        assertTrue(
            runCatching {
                vm.startProxyUI(KeyPair(), remoteHex, remoteHex, emptyList(), "Bunker")
            }.exceptionOrNull() is IllegalStateException,
        )

        every { SavedAccounts.contains(context, remoteNpub) } returns false
        vm.startProxyUI(KeyPair(), remoteHex, remoteHex, listOf(NormalizedRelayUrl("wss://r.example/")), "Bunker")
        assertTrue((vm.accountContent.value as AccountState.LoggedIn).account.isProxy)
    }

    @Test
    fun `AccountStateViewModel handles openFirstImportedAccount and restore flow`() = runBlocking {
        val vm = AccountStateViewModel(null, context, settingsStore, accountRepository, relayClient, appScope)
        val backupApp = sampleBackupApp()
        val payload = BackupPayload(version = 1, timestamp = 500L, applications = listOf(backupApp))
        val backupEvent = Event("id", account.hexKey, 500L, 30078, emptyArray(), "", "sig")
        coEvery { appDao.getAll(any()) } returns emptyList()
        coEvery { ApplicationBackup.resolveReadRelays(any(), any(), any()) } returns emptySet()
        coEvery { AccountStorage.all(context) } returns listOf(account)
        coEvery { AccountStorage.load(context, account.npub) } returns account
        coEvery { ApplicationBackup.fetchLatestBackupEvent(account, any(), any()) } returns backupEvent
        coEvery { ApplicationBackupPayloads.decryptPayload(backupEvent, account) } returns payload
        coEvery { ApplicationBackupRestore.restoreFromPayload(account.npub, any(), accountRepository, relayClient) } returns RestoreResult.Success(1, 0)

        vm.openFirstImportedAccount(emptySet())
        assertTrue(vm.restorePrompt.value is RestorePromptState.Found)

        var restoreResult: RestoreResult? = null
        vm.acceptRestore(listOf(backupApp)) { restoreResult = it }
        assertEquals(RestoreResult.Success(1, 0), restoreResult)
        assertNull(vm.restorePrompt.value)

        vm.restorePrompt.value = RestorePromptState.Loading
        vm.dismissRestore()
        assertNull(vm.restorePrompt.value)

        coEvery { appDao.getAll(account.hexKey) } returns listOf(ApplicationEntity.empty())
        vm.maybeOfferRestore(account)
        assertNull(vm.restorePrompt.value)

        coEvery { appDao.getAll(account.hexKey) } returns emptyList()
        coEvery { ApplicationBackup.resolveReadRelays(any(), any(), any()) } throws RuntimeException("net fail")
        vm.maybeOfferRestore(account)
        assertNull(vm.restorePrompt.value)

        every { BuildFlavorChecker.isOfflineFlavor() } returns true
        vm.maybeOfferRestore(account)
        val remoteHex = KeyPair().pubKey.toHexKey()
        val proxyAcc = Account(NostrSignerInternal(KeyPair()), MutableStateFlow("P"), MutableStateFlow(""), 2, true, appScope, keyAccessCheck = {}, proxy = ProxyAccountMetadata(remoteHex, emptyList(), "P"))
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        vm.maybeOfferRestore(proxyAcc)
    }

    @Test
    fun `parseLoginKey normalizeKeyInput AddKeyViewModel and SignUpViewModel cover key flows`() {
        val hexPriv = keyPair.privKey!!.toHexKey()
        val nsec = keyPair.privKey!!.toNsec()
        val ncryptsec = Nip49().encrypt(hexPriv, "secret")
        val mnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"

        assertNotNull(parseLoginKey(hexPriv, "").first)
        assertNotNull(parseLoginKey(nsec, "").first)
        assertNotNull(parseLoginKey(ncryptsec, "secret").first)
        assertNotNull(parseLoginKey(mnemonic, "", 0).first)
        assertNull(parseLoginKey("invalid-key", "").first)
        assertEquals("abc def", normalizeKeyInput("  ABC\u0000 DEF\n"))

        val addVm = AddKeyViewModel.factory(appScope).create(AddKeyViewModel::class.java, CreationExtras.Empty)
        addVm.showError("bad")
        assertEquals("bad", addVm.error.value)
        addVm.login(ConnectionSetup(1, TorMode.DISABLED, 9050), { _, _ -> }, {})

        val validLatch = CountDownLatch(1)
        addVm.submitKey(nsec, "") { validLatch.countDown() }
        assertTrue(validLatch.await(3, TimeUnit.SECONDS))

        var loginCalled = false
        var finishCalled = false
        addVm.login(
            ConnectionSetup(1, TorMode.DISABLED, 9050),
            onLogin = { _, _ -> loginCalled = true },
            onFinish = { finishCalled = true },
        )
        assertTrue(loginCalled)
        assertTrue(finishCalled)

        val mnemLatch = CountDownLatch(1)
        addVm.submitMnemonic(mnemonic.split(" "), 0) { mnemLatch.countDown() }
        assertTrue(mnemLatch.await(3, TimeUnit.SECONDS))

        addVm.submitKey("not-a-key", "") {}
        val deadline = System.currentTimeMillis() + 2000
        while (addVm.error.value == "bad" && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertTrue(addVm.error.value.isNotEmpty())

        val signUpVm = SignUpViewModel.factory(appScope).create(SignUpViewModel::class.java, CreationExtras.Empty)
        val deadline2 = System.currentTimeMillis() + 3000
        while (signUpVm.newKey.value == null && System.currentTimeMillis() < deadline2) {
            Thread.sleep(10)
        }
        assertNotNull(signUpVm.newKey.value)
        var created = false
        var finished = false
        signUpVm.create(
            ConnectionSetup(1, TorMode.DISABLED, 9050),
            "NewUser",
            onCreate = { _, words, name -> created = words.size == 12 && name == "NewUser" },
            onFinish = { finished = true },
        )
        assertTrue(created)
        assertTrue(finished)
        assertNull(signUpVm.newKey.value)
        signUpVm.create(ConnectionSetup(1, TorMode.DISABLED, 9050), "Again", { _, _, _ -> }, {})
    }

    @Test
    fun `AccountImportViewModel covers inspection states`() {
        val vm = AccountImportViewModel.factory(context, appScope).create(AccountImportViewModel::class.java, CreationExtras.Empty)
        val parsed = ParsedBackupFile(format = BackupFileFormat.JSONL, lines = listOf(ParsedBackupLine(1, ncryptsec = "ncryptsec1test")))

        vm.applyInspection(AndroidFileInspectResult.ReadFailed("io error"))
        assertNotNull(vm.errorMessage.value)
        vm.clearError()
        assertNull(vm.errorMessage.value)

        vm.applyInspection(AndroidFileInspectResult.Inspected("a.txt", BackupInspectionResult.Empty))
        assertNotNull(vm.errorMessage.value)
        vm.applyInspection(AndroidFileInspectResult.Inspected("a.txt", BackupInspectionResult.TooLarge(100, 50)))
        assertNotNull(vm.errorMessage.value)
        vm.applyInspection(AndroidFileInspectResult.Inspected("a.txt", BackupInspectionResult.UnsupportedVersion("9.0")))
        assertNotNull(vm.errorMessage.value)
        vm.applyInspection(AndroidFileInspectResult.Inspected("a.txt", BackupInspectionResult.UnsupportedFormat))
        assertNotNull(vm.errorMessage.value)
        vm.applyInspection(AndroidFileInspectResult.Inspected("a.txt", BackupInspectionResult.Ready(parsed)))
        assertEquals(parsed, vm.parsedFile.value)
        assertNotNull(vm.statusMessage.value)

        val uri = mockk<Uri>()
        coEvery { AccountExportService.inspectBackupUri(context, uri) } returns AndroidFileInspectResult.Inspected("b.txt", BackupInspectionResult.Ready(parsed))
        vm.inspectUri(uri)
        val deadline = System.currentTimeMillis() + 2000
        while (vm.isLoading.value && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertEquals(parsed, vm.parsedFile.value)
    }

    @Test
    fun `AccountImportViewModel covers decryption restore error and lifecycle cleanup`() {
        val vm = AccountImportViewModel.factory(context, appScope).create(AccountImportViewModel::class.java, CreationExtras.Empty)
        val parsed = ParsedBackupFile(format = BackupFileFormat.JSONL, lines = listOf(ParsedBackupLine(1, ncryptsec = "ncryptsec1test")))
        vm.applyInspection(AndroidFileInspectResult.Inspected("a.txt", BackupInspectionResult.Ready(parsed)))

        vm.applyDecryptResult(BackupDecryptResult.WrongPassword)
        assertNotNull(vm.errorMessage.value)
        vm.applyDecryptResult(BackupDecryptResult.Failed(listOf(1)))
        assertNotNull(vm.errorMessage.value)

        val activeBackupApp = sampleBackupApp("app1")
        val decryptedAccount = DecryptedBackupAccount(
            npub = npub,
            hexKey = account.hexKey,
            privKey = keyPair.privKey!!.copyOf(),
            name = "Alice",
            signPolicy = 1,
            seedWords = null,
            applications = BackupPayload(1, 100L, listOf(activeBackupApp, sampleBackupApp(""))),
        )
        every { SavedAccounts.all(context) } returns listOf(AccountInfo(npub, false))
        coEvery { decryptBackupFile(parsed, "pw", any()) } answers {
            thirdArg<(Int, Int) -> Unit>()(1, 1)
            BackupDecryptResult.Success(listOf(decryptedAccount), listOf(2))
        }
        vm.decrypt("pw")
        val deadline = System.currentTimeMillis() + 2000
        while (vm.decryptedItems.value == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertEquals(1, vm.decryptedItems.value?.size)
        assertTrue(vm.decryptedItems.value!!.first().alreadyExists)
        assertEquals(1, vm.decryptedItems.value!!.first().activeApps.size)
        assertEquals(listOf(2), vm.partialFailedLines.value)

        vm.restore(emptyList(), accountRepository, relayClient) { _, _ -> }

        val selection = AndroidRestoreSelection(decryptedAccount, applications = listOf(activeBackupApp))
        val summary = AndroidRestoreSummary(1, 1, 0, setOf(npub))
        coEvery { AccountExportService.restoreSelectedAccounts(context, appScope, listOf(selection), accountRepository, relayClient) } returns summary
        var completedSummary: AndroidRestoreSummary? = null
        vm.restore(listOf(selection), accountRepository, relayClient) { _, s -> completedSummary = s }
        assertEquals(summary, completedSummary)
        assertNull(vm.decryptedItems.value)

        coEvery { AccountExportService.restoreSelectedAccounts(context, appScope, listOf(selection), accountRepository, relayClient) } throws RuntimeException("boom")
        vm.restore(listOf(selection), accountRepository, relayClient) { _, _ -> }
        assertNotNull(vm.errorMessage.value)

        vm.reset()
        assertNull(vm.errorMessage.value)
        assertFalse(vm.isLoading.value)
    }
}
