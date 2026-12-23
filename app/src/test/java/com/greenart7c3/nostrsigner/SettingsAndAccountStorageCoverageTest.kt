package com.greenart7c3.nostrsigner

import android.app.KeyguardManager
import android.content.Context
import android.os.Looper
import com.greenart7c3.nostrsigner.common.AutoSignNotificationConfig
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryDatabase
import com.greenart7c3.nostrsigner.database.LogCleanupDao
import com.greenart7c3.nostrsigner.database.LogDatabase
import com.greenart7c3.nostrsigner.database.LogRetentionManager
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.AppIconColor
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.models.AppIconStyle
import com.greenart7c3.nostrsigner.models.ProfileFetchInterval
import com.greenart7c3.nostrsigner.models.ProxyAccountMetadata
import com.greenart7c3.nostrsigner.models.RetentionPeriod
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.models.UpdateChannel
import com.greenart7c3.nostrsigner.models.UpdateCheckFrequency
import com.greenart7c3.nostrsigner.okhttp.HttpClientManager
import com.greenart7c3.nostrsigner.service.KillSwitchActions
import com.greenart7c3.nostrsigner.service.TorManager
import com.greenart7c3.nostrsigner.ui.BiometricsTimeType
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip19Bech32.toNpub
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
import java.io.File
import java.security.KeyStoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsAndAccountStorageCoverageTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var appPrefs: FakePreferences
    private val accountPrefsMap = mutableMapOf<String, FakePreferences>()
    private lateinit var filesDir: File
    private lateinit var sharedPrefsDir: File
    private lateinit var dbDir: File
    private lateinit var context: Context
    private val failedAccounts = MutableStateFlow<List<String>>(emptyList())
    private val themeModeFlow = MutableStateFlow(ThemeMode.SYSTEM)
    private lateinit var settingsStore: SettingsStore
    private lateinit var accountRepository: AccountRepository
    private val mainLooper = mockk<Looper>(relaxed = true)

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkStatic(Looper::class)
            mockkObject(
                AmberLog,
                AppLanguage,
                DataStoreAccess,
                HttpClientManager,
                KillSwitchActions,
                LogRetentionManager,
                SecureCryptoHelper,
                TorManager,
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic(Looper::class)
            unmockkObject(
                AmberLog,
                AppLanguage,
                DataStoreAccess,
                HttpClientManager,
                KillSwitchActions,
                LogRetentionManager,
                SecureCryptoHelper,
                TorManager,
            )
        }
    }

    @Before
    fun setUp() {
        clearStaticMockk(Looper::class)
        clearMocks(
            AmberLog,
            AppLanguage,
            DataStoreAccess,
            HttpClientManager,
            KillSwitchActions,
            LogRetentionManager,
            SecureCryptoHelper,
            TorManager,
            answers = true,
            recordedCalls = true,
        )
        every { Looper.getMainLooper() } returns mainLooper
        every { Looper.myLooper() } returns null
        every { AmberLog.d(any(), any<String>()) } just runs
        every { AmberLog.d(any(), any<String>(), any()) } just runs
        every { AmberLog.e(any(), any<String>()) } just runs
        every { AmberLog.e(any(), any<String>(), any()) } just runs
        every { AppLanguage.apply(any()) } just runs
        every { HttpClientManager.setDefaultProxyOnPort(any()) } just runs
        every { HttpClientManager.clearProxy() } just runs
        every { KillSwitchActions.sync(any()) } just runs
        every { TorManager.socksPort } returns MutableStateFlow(9055)

        val rootDir = tempFolder.newFolder("root")
        filesDir = File(rootDir, "files").apply { mkdirs() }
        sharedPrefsDir = File(rootDir, "shared_prefs").apply { mkdirs() }
        dbDir = File(rootDir, "databases").apply { mkdirs() }

        appPrefs = FakePreferences()
        accountPrefsMap.clear()
        failedAccounts.value = emptyList()
        themeModeFlow.value = ThemeMode.SYSTEM

        val keyguard = mockk<KeyguardManager> { every { isDeviceLocked } returns false }
        context = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { filesDir } returns this@SettingsAndAccountStorageCoverageTest.filesDir
            every { getSharedPreferences("prefs", Context.MODE_PRIVATE) } returns appPrefs
            every { getSharedPreferences(match { it.startsWith("prefs_") }, Context.MODE_PRIVATE) } answers {
                accountPrefsMap.getOrPut(firstArg()) { FakePreferences() }
            }
            every { getSystemService(KeyguardManager::class.java) } returns keyguard
            every { deleteDatabase(any()) } returns true
            every { getDatabasePath(any()) } answers { File(dbDir, firstArg()) }
        }

        var currentSettings = AmberSettings()
        settingsStore = mockk(relaxed = true) {
            every { settings } answers { currentSettings }
            every { settings = any() } answers { currentSettings = firstArg() }
            every { themeMode } returns themeModeFlow
        }
        accountRepository = mockk(relaxed = true) {
            every { keystoreFailedAccounts } returns failedAccounts
            every { closeDatabasesFor(any()) } just runs
        }

        LocalPreferences.install(settingsStore, accountRepository)
        AccountStorage.install(accountRepository, CoroutineScope(Dispatchers.Unconfined))
        AccountStorage.invalidateCaches()
    }

    @After
    fun tearDown() {
        AccountStorage.invalidateCaches()
    }

    @Test
    fun `MainThreadChecker throws when on main thread`() {
        every { Looper.myLooper() } returns mainLooper
        val error = runCatching { checkNotInMainThread() }.exceptionOrNull()
        assertTrue(error is OnMainThreadException)
    }

    @Test
    fun `LocalPreferences saves loads presets and updates tor and profile settings`() = runBlocking {
        appPrefs.values["trust_score_enabled"] = true
        appPrefs.values["use_proxy"] = true
        appPrefs.values["update_channel"] = "INVALID_ENUM"

        val loadedLegacy = LocalPreferences.loadSettingsAtStartup(context)
        assertFalse(appPrefs.values.containsKey("trust_score_enabled"))
        assertEquals(TorMode.ORBOT, loadedLegacy.torMode)
        assertEquals(UpdateChannel.STABLE, loadedLegacy.updateChannel)
        verify { HttpClientManager.setDefaultProxyOnPort(9050) }

        val custom = AmberSettings(
            defaultRelays = listOf(NormalizedRelayUrl("wss://relay.example.com/")),
            defaultProfileRelays = listOf(NormalizedRelayUrl("wss://profile.example.com/")),
            lastBiometricsTime = 999L,
            useAuth = true,
            biometricsTimeType = BiometricsTimeType.FIVE_MINUTES,
            usePin = true,
            torMode = TorMode.BUILTIN,
            proxyPort = 9150,
            killSwitch = MutableStateFlow(true),
            language = "en",
            authWhitelist = listOf("relay.example.com"),
            startServiceOnBoot = false,
            privacyMode = true,
            rateLimitEnabled = false,
            rateLimitMaxPerWindow = 12,
            rateLimitWindowSeconds = 60,
            trustScoreEnabled = true,
            sortApplicationsAlphabetically = true,
            loadAppIcons = false,
            localBunkerServer = true,
            localBunkerPort = 48619,
            autoSignNotifications = AutoSignNotificationConfig(enabled = true),
        )
        LocalPreferences.saveSettingsToEncryptedStorage(context, custom)
        val roundTrip = LocalPreferences.loadSettingsFromEncryptedStorage(context)
        assertEquals(custom.defaultRelays, roundTrip.defaultRelays)
        assertEquals(custom.language, roundTrip.language)
        assertEquals(48619, roundTrip.localBunkerPort)
        assertTrue(roundTrip.trustScoreEnabled)
        assertTrue(roundTrip.localBunkerServer)

        LocalPreferences.saveSettingsToEncryptedStorage(context, custom.copy(localBunkerPort = null))
        assertNull(LocalPreferences.loadSettingsFromEncryptedStorage(context).localBunkerPort)

        LocalPreferences.presetProxyFromPrefs(context)
        verify { HttpClientManager.setDefaultProxyOnPort(9055) }

        LocalPreferences.updateProxy(context, true, 9051)
        assertEquals(TorMode.ORBOT, settingsStore.settings.torMode)
        verify { HttpClientManager.setDefaultProxyOnPort(9051) }

        LocalPreferences.updateProxy(context, false, 9051)
        assertEquals(TorMode.DISABLED, settingsStore.settings.torMode)
        verify { HttpClientManager.clearProxy() }

        LocalPreferences.updateTorMode(context, TorMode.BUILTIN)
        assertEquals(TorMode.BUILTIN, settingsStore.settings.torMode)

        LocalPreferences.updateProfileFetchInterval(context, ProfileFetchInterval.ONE_HOUR)
        assertEquals(ProfileFetchInterval.ONE_HOUR, settingsStore.settings.profileFetchInterval)

        LocalPreferences.reloadApp(context)
        verify { AppLanguage.apply("en") }
        verify { KillSwitchActions.sync(context) }
    }

    @Test
    fun `DataRetentionSettings updates retention modes and wipes databases in privacy mode`() = runBlocking {
        val npub1 = KeyPair().pubKey.toNpub()
        val npub2 = KeyPair().pubKey.toNpub()
        SavedAccounts.replace(context, listOf(npub1, npub2))

        val logCleanupDao = mockk<LogCleanupDao>(relaxed = true)
        val logDb = mockk<LogDatabase> { every { cleanupDao() } returns logCleanupDao }
        val historyDao = mockk<HistoryDao>(relaxed = true)
        val historyDb = mockk<HistoryDatabase> { every { dao() } returns historyDao }
        every { accountRepository.getLogDatabase(npub1) } returns logDb
        every { accountRepository.getHistoryDatabase(npub1) } returns historyDb
        every { accountRepository.getLogDatabase(npub2) } throws RuntimeException("db failure")
        coEvery { LogRetentionManager.prune(context, accountRepository, npub1) } just runs
        coEvery { LogRetentionManager.prune(context, accountRepository, npub2) } throws RuntimeException("prune fail")

        assertEquals(RetentionPeriod.SEVEN_DAYS, DataRetentionSettings.getLogRetention(context))
        assertEquals(RetentionPeriod.THIRTY_DAYS, DataRetentionSettings.getHistoryRetention(context))

        DataRetentionSettings.updatePrivacyMode(context, true)
        assertTrue(settingsStore.settings.privacyMode)
        coVerify(exactly = 1) { logCleanupDao.clearLogs() }
        coVerify(exactly = 1) { historyDao.clearHistory() }

        DataRetentionSettings.updatePrivacyMode(context, false)
        assertFalse(settingsStore.settings.privacyMode)

        DataRetentionSettings.updateLogRetention(context, RetentionPeriod.ONE_DAY)
        assertEquals(RetentionPeriod.ONE_DAY, DataRetentionSettings.getLogRetention(context))

        DataRetentionSettings.updateHistoryRetention(context, RetentionPeriod.NINETY_DAYS)
        assertEquals(RetentionPeriod.NINETY_DAYS, DataRetentionSettings.getHistoryRetention(context))
        coVerify(atLeast = 2) { LogRetentionManager.prune(context, accountRepository, npub1) }
    }

    @Test
    fun `UpdateCheckSettings DevicePreferences and LockSettings work`() = runBlocking {
        UpdateCheckSettings.updateAutoCheckUpdates(context, false)
        assertFalse(settingsStore.settings.autoCheckUpdates)
        UpdateCheckSettings.updateUpdateCheckFrequency(context, UpdateCheckFrequency.WEEKLY)
        assertEquals(UpdateCheckFrequency.WEEKLY, settingsStore.settings.updateCheckFrequency)
        UpdateCheckSettings.updateUpdateChannel(context, UpdateChannel.BETA)
        assertEquals(UpdateChannel.BETA, settingsStore.settings.updateChannel)
        assertEquals(0L, UpdateCheckSettings.getLastUpdateCheckTime(context))
        UpdateCheckSettings.setLastUpdateCheckTime(context, 4242L)
        assertEquals(4242L, UpdateCheckSettings.getLastUpdateCheckTime(context))

        assertNull(DevicePreferences.shouldShowRationale(context))
        DevicePreferences.updateShouldShowRationale(context, false)
        assertEquals(false, DevicePreferences.shouldShowRationale(context))
        assertEquals(ThemeMode.SYSTEM, DevicePreferences.getThemeMode(context))
        DevicePreferences.updateThemeMode(context, ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, DevicePreferences.getThemeMode(context))
        assertEquals(ThemeMode.DARK, themeModeFlow.value)
        val icon = AppIconSelection(AppIconStyle.DARK, AppIconColor.PURPLE)
        DevicePreferences.updateAppIcon(context, icon)
        assertEquals(icon, DevicePreferences.getAppIcon(context))
        assertFalse(DevicePreferences.getBatteryOptimization(context))
        DevicePreferences.updateBatteryOptimization(context, true)
        assertTrue(DevicePreferences.getBatteryOptimization(context))
        assertTrue(DevicePreferences.getStartServiceOnBoot(context))
        DevicePreferences.updateStartServiceOnBoot(context, false)
        assertFalse(DevicePreferences.getStartServiceOnBoot(context))

        appPrefs.values["pin"] = "9876"
        coEvery { DataStoreAccess.savePin(context, any()) } just runs
        coEvery { DataStoreAccess.loadPin(context) } returns "9876"
        assertEquals("9876", LockSettings.loadPinFromEncryptedStorage(context))
        assertFalse(appPrefs.values.containsKey("pin"))
        LockSettings.savePinToEncryptedStorage(context, "1111")
        coVerify { DataStoreAccess.savePin(context, "1111") }
        coEvery { SecureCryptoHelper.rotateKey(context, true) } just runs
        LockSettings.updateRequireUnlockedDevice(context, true)
        coVerify { SecureCryptoHelper.rotateKey(context, true) }
    }

    @Test
    fun `WebDavSettings and AccountPreferences work`() = runBlocking {
        coEvery { SecureCryptoHelper.encrypt("secret-pw") } returns "enc-pw"
        coEvery { SecureCryptoHelper.decrypt("enc-pw") } returns "secret-pw"
        assertEquals("", WebDavSettings.password(context))
        WebDavSettings.save(context, "https://dav.example", "alice", "secret-pw", "backup.txt")
        assertEquals("https://dav.example", WebDavSettings.url(context))
        assertEquals("alice", WebDavSettings.username(context))
        assertEquals("secret-pw", WebDavSettings.password(context))
        assertFalse(WebDavSettings.replaceEncryptedPassword(context, "wrong", "enc-2"))
        assertTrue(WebDavSettings.replaceEncryptedPassword(context, "enc-pw", "enc-2"))
        coEvery { SecureCryptoHelper.decrypt("enc-2") } throws RuntimeException("corrupt")
        assertEquals("", WebDavSettings.password(context))
        WebDavSettings.save(context, "https://dav.example", "alice", "", "backup.txt")
        assertEquals("", WebDavSettings.encryptedPassword(context))

        val npub = KeyPair().pubKey.toNpub()
        SavedAccounts.replace(context, listOf(npub))
        assertFalse(anyAccountBackupEnabled(context))
        AccountPreferences.setBackupApplications(context, npub, true)
        assertTrue(AccountPreferences.getBackupApplications(context, npub))
        assertTrue(anyAccountBackupEnabled(context))
        AccountPreferences.setLastCheck(context, npub, 100L)
        assertEquals(100L, AccountPreferences.getLastCheck(context, npub))
        val relays = listOf(NormalizedRelayUrl("wss://user.relay/"))
        AccountPreferences.setUserRelays(context, npub, relays, 200L)
        assertEquals(relays, AccountPreferences.getUserRelays(context, npub))
        assertEquals(200L, AccountPreferences.getUserRelaysCreatedAt(context, npub))
        AccountPreferences.setLastMetadataUpdate(context, npub, 300L)
        assertEquals(300L, AccountPreferences.getLastMetadataUpdate(context, npub))
        AccountPreferences.setMetadataCreatedAt(context, npub, 400L)
        assertEquals(400L, AccountPreferences.getMetadataCreatedAt(context, npub))
    }

    private fun testAccountPair(): Pair<Account, Account> {
        val kp1 = KeyPair()
        val kp2 = KeyPair()
        val remoteKp = KeyPair()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val proxyMeta = ProxyAccountMetadata(
            remotePubkey = remoteKp.pubKey.toHexKey(),
            relays = listOf(NormalizedRelayUrl("wss://bunker.example/")),
            bunkerName = "BunkerOne",
        )
        val account1 = Account(NostrSignerInternal(kp1), MutableStateFlow("Alice"), MutableStateFlow("https://pic"), 1, false, scope, context)
        val proxyAccount = Account(NostrSignerInternal(kp2), MutableStateFlow("BunkerOne"), MutableStateFlow(""), 2, true, scope, context, proxy = proxyMeta)
        coEvery { DataStoreAccess.saveEncryptedKey(any(), any(), any(), any()) } just runs
        coEvery { DataStoreAccess.clearCacheForNpub(any(), any()) } just runs
        coEvery { DataStoreAccess.getEncryptedKey(context, account1.npub, DataStoreAccess.NOSTR_PRIVKEY) } returns kp1.privKey!!.toHexKey()
        coEvery { DataStoreAccess.getEncryptedKey(context, proxyAccount.npub, DataStoreAccess.NOSTR_PRIVKEY) } returns kp2.privKey!!.toHexKey()
        return account1 to proxyAccount
    }

    @Test
    fun `AccountStorage covers login save proxy loadSync all and setName`() = runBlocking {
        val (account1, proxyAccount) = testAccountPair()
        AccountStorage.login(context, account1, account1.hexKey, account1.signer.keyPair.privKey!!.toHexKey(), "seed words")
        AccountStorage.login(context, proxyAccount, proxyAccount.hexKey, proxyAccount.signer.keyPair.privKey!!.toHexKey(), null)

        AccountStorage.setName(context, account1.npub, "AliceRenamed")
        assertEquals("AliceRenamed", AccountStorage.getName(context, account1.npub))
        assertEquals("AliceRenamed", account1.name.value)

        AccountStorage.invalidateCaches()
        val allLoaded = AccountStorage.all(context)
        assertEquals(2, allLoaded.size)
        val reloadedProxy = allLoaded.first { it.npub == proxyAccount.npub }
        assertTrue(reloadedProxy.isProxy)
        assertEquals("BunkerOne", reloadedProxy.proxy?.bunkerName)

        assertNotNull(AccountStorage.loadSync(context, account1.npub))
        AccountStorage.invalidateCaches()
        assertNotNull(AccountStorage.loadSync(context, account1.npub))
        assertNull(AccountStorage.loadSync(context, "npub1unknown"))
    }

    @Test
    fun `AccountStorage covers multi-account logout incomplete save and keystore error`() = runBlocking {
        val (account1, proxyAccount) = testAccountPair()
        AccountStorage.login(context, account1, account1.hexKey, account1.signer.keyPair.privKey!!.toHexKey(), null)
        AccountStorage.login(context, proxyAccount, proxyAccount.hexKey, proxyAccount.signer.keyPair.privKey!!.toHexKey(), null)

        val leftoverPref = File(sharedPrefsDir, "prefs_${proxyAccount.npub}.xml").apply { writeText("<map/>") }
        val dbFile = File(dbDir, "amber_db_${proxyAccount.npub}").apply { writeText("db") }
        every { context.deleteDatabase("amber_db_${proxyAccount.npub}") } returns false

        val wasLast = AccountStorage.logout(proxyAccount.npub, context)
        assertFalse(wasLast)
        assertFalse(leftoverPref.exists())
        assertTrue(dbFile.exists())
        assertEquals(account1.npub, SavedAccounts.current(context))

        AccountStorage.invalidateCaches()
        accountPrefsMap["prefs_${account1.npub}"]?.values?.remove("nostr_pubkey")
        assertNull(AccountStorage.load(context, account1.npub))

        coEvery { DataStoreAccess.getEncryptedKey(context, account1.npub, DataStoreAccess.NOSTR_PRIVKEY) } throws KeyStoreException("ks fail")
        assertNull(AccountStorage.load(context, account1.npub))
        assertTrue(account1.npub in failedAccounts.value)
    }
}
