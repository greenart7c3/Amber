package com.greenart7c3.nostrsigner.ui

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Parcelable
import android.widget.Toast
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.result.ActivityResult
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.text.input.TextFieldValue
import androidx.core.content.FileProvider
import androidx.navigation.NavController
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.DataRetentionSettings
import com.greenart7c3.nostrsigner.KeystorePolicy
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.LockSettings
import com.greenart7c3.nostrsigner.WebDavSettings
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.password_is_required
import com.greenart7c3.nostrsigner.commonsui.password_too_short
import com.greenart7c3.nostrsigner.commonsui.passwords_do_not_match
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.ProfileFetchInterval
import com.greenart7c3.nostrsigner.models.RetentionPeriod
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.service.AccountExportService
import com.greenart7c3.nostrsigner.service.Biometrics
import com.greenart7c3.nostrsigner.service.SharedFiles
import com.greenart7c3.nostrsigner.service.TrustScoreService
import com.greenart7c3.nostrsigner.service.WebDavService
import com.greenart7c3.nostrsigner.ui.actions.CloudBackupActions
import com.greenart7c3.nostrsigner.ui.actions.CloudBackupState
import com.greenart7c3.nostrsigner.ui.actions.DefaultRelaysActions
import com.greenart7c3.nostrsigner.ui.actions.DefaultRelaysState
import com.greenart7c3.nostrsigner.ui.actions.ExportAllAccountsState
import com.greenart7c3.nostrsigner.ui.actions.RelayTrustScoreState
import com.greenart7c3.nostrsigner.ui.actions.exportPasswordError
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class UiScreenActionsCoverageTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val relay = NormalizedRelayUrl("wss://relay.example.com/")
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var context: Context
    private lateinit var contentResolver: ContentResolver
    private lateinit var settingsStore: SettingsStore
    private lateinit var relayClient: RelayClient
    private lateinit var accountRepository: AccountRepository
    private lateinit var launcher: ManagedActivityResultLauncher<Intent, ActivityResult>
    private lateinit var navController: NavController
    private lateinit var toast: Toast

    companion object {
        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            mockkStatic(Toast::class, FileProvider::class, Intent::class)
            mockkConstructor(Intent::class)
            mockkObject(
                AccountExportService,
                AmberLog,
                Biometrics,
                BuildFlavorChecker,
                DataRetentionSettings,
                KeystorePolicy,
                LocalPreferences,
                LockSettings,
                SharedFiles,
                TrustScoreService,
                WebDavSettings,
            )
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
            unmockkStatic(Toast::class, FileProvider::class, Intent::class)
            unmockkConstructor(Intent::class)
            unmockkObject(
                AccountExportService,
                AmberLog,
                Biometrics,
                BuildFlavorChecker,
                DataRetentionSettings,
                KeystorePolicy,
                LocalPreferences,
                LockSettings,
                SharedFiles,
                TrustScoreService,
                WebDavSettings,
            )
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        clearStaticMockk(
            Class.forName("com.greenart7c3.nostrsigner.commonsui.StringsKt").kotlin,
            Toast::class,
            FileProvider::class,
            Intent::class,
        )
        clearConstructorMockk(Intent::class)
        clearMocks(
            AccountExportService,
            AmberLog,
            Biometrics,
            BuildFlavorChecker,
            DataRetentionSettings,
            KeystorePolicy,
            LocalPreferences,
            LockSettings,
            SharedFiles,
            TrustScoreService,
            WebDavSettings,
            answers = true,
            recordedCalls = true,
        )

        toast = mockk(relaxed = true)
        every { Toast.makeText(any(), any<CharSequence>(), any()) } returns toast
        every { getStringBlocking(any(), *anyVararg()) } returns "msg"
        every { AmberLog.e(any(), any<String>(), any()) } just runs
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { LocalPreferences.saveSettingsToEncryptedStorage(any(), any()) } just runs
        every { LocalPreferences.updateProfileFetchInterval(any(), any()) } just runs
        every { Intent.createChooser(any(), any()) } returns mockk(relaxed = true)
        every { anyConstructed<Intent>().setType(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().putExtra(any<String>(), any<Parcelable>()) } answers { self as Intent }
        every { anyConstructed<Intent>().putParcelableArrayListExtra(any<String>(), any<ArrayList<out Parcelable>>()) } answers { self as Intent }
        every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }

        contentResolver = mockk(relaxed = true)
        context = mockk(relaxed = true) {
            every { applicationContext } returns this
            every { packageName } returns "com.greenart7c3.nostrsigner"
            every { contentResolver } returns this@UiScreenActionsCoverageTest.contentResolver
        }
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings(defaultRelays = listOf(relay))
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        relayClient = mockk(relaxed = true)
        accountRepository = mockk(relaxed = true)
        launcher = mockk(relaxed = true)
        navController = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun waitUntil(timeoutMs: Long = 3000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
    }

    @Test
    fun `CloudBackupState and CloudBackupActions cover WebDav validation test upload download and Google Drive`() = runBlocking {
        every { WebDavSettings.url(context) } returns "https://dav.example.com"
        every { WebDavSettings.username(context) } returns "alice"
        coEvery { WebDavSettings.password(context) } returns "davpass"
        coEvery { WebDavSettings.save(any(), any(), any(), any(), any()) } just runs

        val state = CloudBackupState()
        state.loadWebDavSettings(context)
        assertEquals("https://dav.example.com", state.webDavUrl.text)
        assertFalse(state.requirePassword())
        assertTrue(state.passwordError.isNotEmpty())
        state.password = TextFieldValue("strong-pass-123")
        assertTrue(state.requirePassword())

        val webDav = mockk<WebDavService>(relaxed = true)
        val actions = CloudBackupActions(state, context, scope, webDav, launcher)

        state.webDavUrl = TextFieldValue("http://insecure.example.com")
        actions.saveWebDavSettings()
        assertTrue(state.webDavError.isNotEmpty())
        state.webDavUrl = TextFieldValue("https://dav.example.com")
        actions.saveWebDavSettings()
        coVerify { WebDavSettings.save(context, "https://dav.example.com", "alice", "davpass", any()) }

        coEvery { webDav.testConnection(any(), any(), any()) } returns Result.success(Unit)
        actions.testWebDav()
        coEvery { webDav.testConnection(any(), any(), any()) } returns Result.failure(RuntimeException("nope"))
        actions.testWebDav()
        state.webDavUrl = TextFieldValue("")
        actions.testWebDav()

        every { Biometrics.authenticate(any(), any(), any(), any(), any()) } answers {
            arg<() -> Unit>(3).invoke()
        }
        state.password = TextFieldValue("")
        actions.backupToWebDav()
        state.password = TextFieldValue("short")
        actions.backupToWebDav()
        state.password = TextFieldValue("strong-pass-123")
        actions.backupToWebDav()
        state.webDavUrl = TextFieldValue("https://dav.example.com")
        coEvery { AccountExportService.exportPerAccountNcryptsec(any(), any(), any()) } returns Result.success(listOf("npub1a" to "ncrypt1", "npub1b" to "ncrypt2"))
        coEvery { webDav.uploadFile(any(), any(), any(), any(), any()) } returns Result.success(Unit)
        actions.backupToWebDav()
        waitUntil { !state.isLoading }
        coVerify(exactly = 2) { webDav.uploadFile(any(), any(), any(), any(), any()) }

        coEvery { webDav.uploadFile(any(), any(), any(), any(), any()) } returns Result.failure(RuntimeException("500"))
        actions.backupToWebDav()
        waitUntil { !state.isLoading }
        assertFalse(state.isLoading)
    }

    @Test
    fun `CloudBackupActions covers WebDav restore file restore and Google Drive share`() = runBlocking {
        val state = CloudBackupState().apply {
            password = TextFieldValue("strong-pass-123")
            webDavUrl = TextFieldValue("https://dav.example.com")
            webDavRestoreNpub = TextFieldValue("npub1alice")
        }
        val webDav = mockk<WebDavService>(relaxed = true)
        val actions = CloudBackupActions(state, context, scope, webDav, launcher)

        coEvery { webDav.downloadLatestFile(any(), any(), any(), any()) } returns Result.success("ncryptsec1data")
        coEvery { AccountExportService.importFromNcryptsec(any(), any(), any(), any(), any(), any(), any()) } answers {
            arg<() -> Unit>(6).invoke()
        }
        actions.restoreFromWebDav()
        waitUntil { !state.isLoading }
        coVerify { AccountExportService.importFromNcryptsec(any(), any(), "ncryptsec1data", "strong-pass-123", any(), any(), any()) }

        coEvery { webDav.downloadLatestFile(any(), any(), any(), any()) } returns Result.failure(RuntimeException("404"))
        actions.restoreFromWebDav()
        waitUntil { !state.isLoading }

        val uri = mockk<Uri>()
        every { contentResolver.openInputStream(uri) } returns ByteArrayInputStream("ncryptsec1file".toByteArray())
        actions.restoreFromFile(uri)
        waitUntil { !state.isLoading }
        coVerify { AccountExportService.importFromNcryptsec(any(), any(), "ncryptsec1file", any(), any(), any(), any()) }

        every { Biometrics.authenticate(any(), any(), any(), any(), any()) } answers { arg<() -> Unit>(3).invoke() }
        every { SharedFiles.freshShareDir(context) } returns tempFolder.newFolder("share")
        every { FileProvider.getUriForFile(any(), any(), any()) } returns uri
        coEvery { AccountExportService.exportPerAccountNcryptsec(any(), any(), any()) } returns Result.success(listOf("npub1a" to "nc1"))
        actions.backupToGoogleDrive()
        waitUntil { !state.isLoading }
        coEvery { AccountExportService.exportPerAccountNcryptsec(any(), any(), any()) } returns Result.success(listOf("npub1a" to "nc1", "npub1b" to "nc2"))
        actions.backupToGoogleDrive()
        waitUntil { !state.isLoading }
        verify(atLeast = 2) { context.startActivity(any()) }
    }

    @Test
    fun `SecurityState and SecurityActions handle biometrics privacy retention unlock pin and save`() = runBlocking {
        val state = SecurityState(settingsStore.settings.copy(usePin = false), requireUnlockedDevice = false)
        val actions = SecurityActions(state, context, scope, scope, launcher, navController)

        every { Biometrics.authenticate(any(), any(), any(), any(), any()) } answers { arg<() -> Unit>(3).invoke() }
        actions.toggleBiometrics()
        assertTrue(state.enableBiometrics)

        every { Biometrics.authenticate(any(), any(), any(), any(), any()) } answers { arg<(String, String) -> Unit>(4).invoke("err", "msg") }
        actions.toggleBiometrics()

        coEvery { DataRetentionSettings.updatePrivacyMode(context, true) } just runs
        actions.setPrivacyMode(true)
        assertTrue(state.privacyMode)

        actions.setLoadAppIcons(settingsStore, false)
        waitUntil { !settingsStore.settings.loadAppIcons }
        assertFalse(settingsStore.settings.loadAppIcons)

        coEvery { DataRetentionSettings.updateLogRetention(context, any()) } just runs
        coEvery { DataRetentionSettings.updateHistoryRetention(context, any()) } just runs
        actions.selectLogRetention(0)
        actions.selectHistoryRetention(1)
        assertEquals(RetentionPeriod.entries[0], state.logRetention)
        assertEquals(RetentionPeriod.entries[1], state.historyRetention)

        coEvery { LockSettings.updateRequireUnlockedDevice(context, true) } just runs
        every { KeystorePolicy.requireUnlockedDevice(context) } returns true
        actions.toggleRequireUnlockedDevice(true)
        waitUntil { !state.requireUnlockedDeviceUpdating }
        assertTrue(state.requireUnlockedDevice)
        assertFalse(state.requireUnlockedDeviceUpdating)

        coEvery { LockSettings.updateRequireUnlockedDevice(context, false) } throws RuntimeException("ks err")
        actions.toggleRequireUnlockedDevice(false)
        waitUntil { !state.requireUnlockedDeviceUpdating }
        assertFalse(state.requireUnlockedDeviceUpdating)

        actions.togglePin()
        verify { navController.navigate(com.greenart7c3.nostrsigner.ui.navigation.Route.SetupPin.route) }

        val pinState = SecurityState(settingsStore.settings.copy(usePin = true), false)
        val pinActions = SecurityActions(pinState, context, scope, scope, launcher, navController)
        coEvery { LockSettings.loadPinFromEncryptedStorage(context) } returns "1234"
        pinActions.togglePin()
        verify(timeout = 3000) { navController.navigate("ConfirmPin/1234") }

        actions.save(settingsStore)
        verify(timeout = 3000) { navController.navigateUp() }
    }

    @Test
    fun `DefaultProfileRelays DefaultRelays and ExportAllAccounts states and actions work`() = runBlocking {
        every { TrustScoreService.isEnabled(any()) } returns true
        coEvery { TrustScoreService.getScore(any(), any()) } returns 90

        val profileState = DefaultProfileRelaysState(listOf(relay), ProfileFetchInterval.FIFTEEN_MINUTES)
        val profileActions = DefaultProfileRelaysActions(profileState, { emptySet() }, settingsStore, relayClient, context, scope)
        profileActions.fetchMissingTrustScores()
        waitUntil { profileState.trustScores[relay.url] == 90 }
        assertEquals(90, profileState.trustScores[relay.url])
        profileActions.selectFetchInterval(ProfileFetchInterval.ONE_HOUR)
        assertEquals(ProfileFetchInterval.ONE_HOUR, profileState.fetchInterval)
        profileActions.setRelayText("wss://new.relay")
        assertEquals("wss://new.relay", profileState.textFieldRelay.value.text)
        profileActions.removeRelay(0)
        assertTrue(profileState.relays.isEmpty())

        val relaysState = DefaultRelaysState(listOf(relay))
        relaysState.fetchMissingTrustScores(scope, settingsStore)
        waitUntil { relaysState.trustScores[relay.url] == 90 }
        assertEquals(90, relaysState.trustScores[relay.url])
        val relaysActions = DefaultRelaysActions(relaysState, context, settingsStore, relayClient, scope) { emptySet() }
        val clipItem = mockk<ClipData.Item> { every { text } returns "wss://pasted.relay" }
        val clipData = mockk<ClipData> { every { getItemAt(0) } returns clipItem }
        val clipEntry = mockk<ClipEntry> { every { this@mockk.clipData } returns clipData }
        val clipboard = mockk<Clipboard> { coEvery { getClipEntry() } returns clipEntry }
        relaysActions.paste(clipboard)
        assertEquals("wss://pasted.relay", relaysState.relayText.value.text)
        relaysActions.remove(0, relay.url)
        assertTrue(relaysState.relays.isEmpty())
        every { BuildFlavorChecker.isOfflineFlavor() } returns true
        relaysActions.reset()
        assertTrue(relaysState.relays.isNotEmpty())
        val trustScoreState = RelayTrustScoreState(relaysState.trustScores, relaysState.loadingScores)
        assertNotNull(trustScoreState.scores)

        assertEquals(Res.string.password_is_required, exportPasswordError("", ""))
        assertEquals(Res.string.password_too_short, exportPasswordError("1234", "1234"))
        assertEquals(Res.string.passwords_do_not_match, exportPasswordError("12345678", "87654321"))
        assertNull(exportPasswordError("12345678", "12345678"))

        val exportState = ExportAllAccountsState()
        exportState.accountCount = 1
        assertFalse(exportState.checkPassword())
        exportState.onPasswordChange(TextFieldValue("12345678"))
        exportState.onConfirmationChange(TextFieldValue("12345678"))
        assertTrue(exportState.checkPassword())

        val outUri = mockk<Uri>()
        every { contentResolver.openOutputStream(outUri) } returns ByteArrayOutputStream()
        coEvery { AccountExportService.exportAllAccountsEncrypted(any(), any(), any(), any(), any()) } returns Result.success("jsonl")
        exportState.export(scope, context, outUri, accountRepository)
        assertFalse(exportState.isLoading)

        coEvery { AccountExportService.exportAllAccountsEncrypted(any(), any(), any(), any(), any()) } returns Result.failure(RuntimeException("fail"))
        exportState.export(scope, context, outUri, accountRepository)
        assertFalse(exportState.isLoading)
    }
}
