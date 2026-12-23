package com.greenart7c3.nostrsigner.service

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.LocalPreferences
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.FeedbackType
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.models.UpdateChannel
import com.greenart7c3.nostrsigner.okhttp.HttpClientManager
import com.greenart7c3.nostrsigner.service.NotificationUtils.sendUpdateAvailableNotification
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.verify
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.fetchAll
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.fetchFirst
import com.vitorpamplona.quartz.nip01Core.relay.client.accessories.publishAndConfirm
import com.vitorpamplona.quartz.nip01Core.relay.client.single.IRelayClient
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EoseMessage
import com.vitorpamplona.quartz.nip01Core.relay.commands.toClient.EventMessage
import com.vitorpamplona.quartz.nip01Core.relay.filters.Filter
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip34Git.repository.GitRepositoryEvent
import com.vitorpamplona.quartz.nip65RelayList.AdvertisedRelayListEvent
import io.mockk.clearConstructorMockk
import io.mockk.clearMocks
import io.mockk.clearStaticMockk
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
class UpdaterFeedbackTrustAndReportCoverageTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var nm: NotificationManager
    private lateinit var nostrClient: NostrClient
    private lateinit var relayClient: RelayClient
    private lateinit var settingsStore: SettingsStore

    companion object {
        private const val PUBLISH_EXT = "com.vitorpamplona.quartz.nip01Core.relay.client.accessories.NostrClientPublishExtKt"
        private const val FETCH_FIRST_EXT = "com.vitorpamplona.quartz.nip01Core.relay.client.accessories.NostrClientFetchFirstExtKt"
        private const val FETCH_ALL_EXT = "com.vitorpamplona.quartz.nip01Core.relay.client.accessories.NostrClientFetchAllExtKt"
        private const val EVENT_VERIFY_EXT = "com.vitorpamplona.quartz.nip01Core.crypto.EventExtKt"

        @JvmStatic
        @BeforeClass
        fun setUpMocks() {
            mockkObject(
                AmberLog,
                BuildFlavorChecker,
                LocalPreferences,
                HttpClientManager,
                NotificationUtils,
                UpdateApkVerifier,
                SingletonImageLoader,
            )
            mockkStatic(
                PUBLISH_EXT,
                FETCH_FIRST_EXT,
                FETCH_ALL_EXT,
                EVENT_VERIFY_EXT,
            )
            mockkStatic(FileProvider::class, Log::class, Uri::class)
            mockkConstructor(Intent::class)
        }

        @JvmStatic
        @AfterClass
        fun tearDownMocks() {
            unmockkConstructor(Intent::class)
            unmockkStatic(FileProvider::class, Log::class, Uri::class)
            unmockkStatic(
                PUBLISH_EXT,
                FETCH_FIRST_EXT,
                FETCH_ALL_EXT,
                EVENT_VERIFY_EXT,
            )
            unmockkObject(
                AmberLog,
                BuildFlavorChecker,
                LocalPreferences,
                HttpClientManager,
                NotificationUtils,
                UpdateApkVerifier,
                SingletonImageLoader,
            )
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        clearMocks(
            AmberLog,
            BuildFlavorChecker,
            LocalPreferences,
            HttpClientManager,
            NotificationUtils,
            UpdateApkVerifier,
            SingletonImageLoader,
            answers = true,
            recordedCalls = true,
        )
        clearStaticMockk(
            Class.forName(PUBLISH_EXT).kotlin,
            Class.forName(FETCH_FIRST_EXT).kotlin,
            Class.forName(FETCH_ALL_EXT).kotlin,
            Class.forName(EVENT_VERIFY_EXT).kotlin,
            FileProvider::class,
            Log::class,
            Uri::class,
        )
        clearConstructorMockk(Intent::class)
        TrustScoreService.clearCache()
        stubLoggingAndAndroidDefaults()

        nm = mockk(relaxed = true)
        with(NotificationUtils) {
            every { nm.sendUpdateAvailableNotification(any(), any()) } returns Unit
        }
        context = mockk(relaxed = true) {
            every { getSystemService(Context.NOTIFICATION_SERVICE) } returns nm
            every { cacheDir } returns File(tempFolder.root, "cache").apply { mkdirs() }
            every { filesDir } returns File(tempFolder.root, "files").apply { mkdirs() }
            every { packageName } returns "com.greenart7c3.nostrsigner"
            every { applicationContext } returns this
        }
        nostrClient = mockk(relaxed = true)
        relayClient = mockk(relaxed = true) {
            every { client } returns nostrClient
        }
        settingsStore = object : SettingsStore {
            override var settings = AmberSettings(
                torMode = TorMode.DISABLED,
                defaultRelays = listOf(NormalizedRelayUrl("wss://relay-a.example.com/")),
                defaultProfileRelays = listOf(NormalizedRelayUrl("wss://profile.example.com/")),
            )
            override val themeMode = MutableStateFlow(ThemeMode.SYSTEM)
        }
        coEvery { nostrClient.publishAndConfirm(any(), any(), any(), any()) } returns true
    }

    private fun stubLoggingAndAndroidDefaults() {
        every { AmberLog.d(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>()) } returns Unit
        every { AmberLog.w(any(), any<String>(), any()) } returns Unit
        every { AmberLog.e(any(), any<String>()) } returns Unit
        every { AmberLog.e(any(), any<String>(), any()) } returns Unit
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
        every { Log.isLoggable(any(), any()) } returns false
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        every { LocalPreferences.loadSettingsFromEncryptedStorage(any()) } returns AmberSettings(
            torMode = TorMode.DISABLED,
            updateChannel = UpdateChannel.BETA,
        )
        every { any<Event>().verify() } returns true
        every { Uri.parse(any()) } returns mockk(relaxed = true)
        every { FileProvider.getUriForFile(any(), any(), any()) } returns mockk<Uri>(relaxed = true)
        every { anyConstructed<Intent>().setDataAndType(any(), any()) } answers { self as Intent }
        every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().setData(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().setFlags(any()) } answers { self as Intent }
    }

    @After
    fun tearDown() {
        TrustScoreService.clearCache()
        Dispatchers.resetMain()
    }

    private fun stubClient(code: Int, bodyBytes: ByteArray): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("OK")
                .body(bodyBytes.toResponseBody("application/octet-stream".toMediaType()))
                .build()
        }
        .build()

    @Test
    fun `ZapstoreUpdater checks releases fetches file events and handles timeouts`() = runBlocking {
        val updaterScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
        try {
            val subIds = mutableListOf<String>()
            val subscribedRelays = mutableListOf<Set<NormalizedRelayUrl>>()
            every { nostrClient.subscribe(any(), any()) } answers {
                subIds.add(firstArg())
                subscribedRelays.add(secondArg<Map<NormalizedRelayUrl, List<Filter>>>().keys)
            }

            val updater = ZapstoreUpdater(nostrClient, updaterScope, relayClient, context)
            updater.checkForUpdates()
            assertTrue(updater.isChecking.value)
            assertEquals(1, subIds.size)

            val relEvent = Event(
                id = "rel1",
                pubKey = Amber.DEVELOPER_HEX_KEY,
                createdAt = 500L,
                kind = 30063,
                tags = arrayOf(
                    arrayOf("i", "com.greenart7c3.nostrsigner"),
                    arrayOf("version", "99.0.0"),
                    arrayOf("e", "fileEv1"),
                ),
                content = "",
                sig = "sig",
            )
            val firstRelay = mockk<IRelayClient>(relaxed = true) { every { url } returns subscribedRelays[0].first() }
            updater.onIncomingMessage(firstRelay, "", EventMessage(subIds[0], relEvent))
            subscribedRelays[0].forEach { url ->
                updater.onIncomingMessage(mockk(relaxed = true) { every { this@mockk.url } returns url }, "", EoseMessage(subIds[0]))
            }
            withTimeout(3_000) {
                while (subIds.size < 2) kotlinx.coroutines.delay(10)
            }

            val fileEvent = Event(
                id = "fileEv1",
                pubKey = Amber.DEVELOPER_HEX_KEY,
                createdAt = 500L,
                kind = 1063,
                tags = arrayOf(
                    arrayOf("url", "https://dl.example.com/amber.apk"),
                    arrayOf("m", "application/vnd.android.package-archive"),
                    arrayOf("platform", "android"),
                    arrayOf("arch", "universal"),
                    arrayOf("x", "abc"),
                ),
                content = "",
                sig = "sig",
            )
            updater.onIncomingMessage(firstRelay, "", EventMessage(subIds[1], fileEvent))
            subscribedRelays[1].forEach { url ->
                updater.onIncomingMessage(mockk(relaxed = true) { every { this@mockk.url } returns url }, "", EoseMessage(subIds[1]))
            }
            withTimeout(3_000) { updater.isChecking.first { !it } }

            assertEquals("99.0.0", updater.latestRelease.value?.version)
            assertFalse(updater.isChecking.value)
        } finally {
            updaterScope.cancel()
        }
    }

    @Test
    fun `ZapstoreUpdater downloadAndInstall verifies hash signature and installs apk`() = runBlocking {
        val updaterScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
        try {
            val updater = ZapstoreUpdater(nostrClient, updaterScope, relayClient, context)
            val apkBytes = "fake-apk-bytes".toByteArray()
            val sha256 = MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }
            every { HttpClientManager.getHttpClient(any()) } returns stubClient(200, apkBytes)

            updater.downloadAndInstall(context, ZapstoreRelease("99.0.0", "https://dl.example.com/amber.apk", null, 1L))
            withTimeout(3_000) { updater.downloadState.first { it == DownloadState.ERROR } }

            updater.downloadState.value = DownloadState.IDLE
            updater.downloadAndInstall(context, ZapstoreRelease("99.0.0", "https://dl.example.com/amber.apk", "sha256:bad", 1L))
            withTimeout(3_000) { updater.downloadState.first { it == DownloadState.ERROR } }

            updater.downloadState.value = DownloadState.IDLE
            every { UpdateApkVerifier.isTrustedUpdate(any(), any()) } returns false
            updater.downloadAndInstall(context, ZapstoreRelease("99.0.0", "https://dl.example.com/amber.apk", "sha256:$sha256", 1L))
            withTimeout(3_000) { updater.downloadState.first { it == DownloadState.ERROR } }

            updater.downloadState.value = DownloadState.IDLE
            every { UpdateApkVerifier.isTrustedUpdate(any(), any()) } returns true
            updater.downloadAndInstall(context, ZapstoreRelease("99.0.0", "https://dl.example.com/amber.apk", "sha256:$sha256", 1L))
            withTimeout(3_000) { updater.downloadState.first { it == DownloadState.INSTALLING } }
            verify(timeout = 3_000, atLeast = 1) { context.startActivity(any()) }
        } finally {
            updaterScope.cancel()
        }
    }

    @Test
    fun `FeedbackSender sends bug report with discovered repo relays and enhancement with fallback`() = runTest {
        val acc = newTestAccount(backgroundScope)
        val sender = FeedbackSender(relayClient, settingsStore)

        val relayListEv = Event(
            id = "rl1",
            pubKey = Amber.DEVELOPER_HEX_KEY,
            createdAt = 10L,
            kind = AdvertisedRelayListEvent.KIND,
            tags = arrayOf(arrayOf("r", "wss://dev-inbox.example.com/")),
            content = "",
            sig = "sig",
        )
        val repoEv = Event(
            id = "rp1",
            pubKey = Amber.DEVELOPER_HEX_KEY,
            createdAt = 10L,
            kind = GitRepositoryEvent.KIND,
            tags = arrayOf(arrayOf("d", "Amber"), arrayOf("relays", "wss://git.example.com/")),
            content = "",
            sig = "sig",
        )
        coEvery { nostrClient.fetchFirst(any<String>(), any<Map<NormalizedRelayUrl, List<Filter>>>(), any<Long>()) } returnsMany listOf(relayListEv, repoEv)
        assertTrue(sender.send("Bug", "Details", FeedbackType.BUG_REPORT, acc))

        settingsStore.settings = settingsStore.settings.copy(torMode = TorMode.BUILTIN, defaultRelays = emptyList(), defaultProfileRelays = emptyList())
        coEvery { nostrClient.fetchFirst(any<String>(), any<Map<NormalizedRelayUrl, List<Filter>>>(), any<Long>()) } returns null
        assertTrue(sender.send("Idea", "More details", FeedbackType.ENHANCEMENT_REQUEST, acc))
        coVerify(exactly = 2) { nostrClient.publishAndConfirm(any(), any(), any(), any()) }
    }

    @Test
    fun `TrustScoreService caches valid scores handles HTTP errors malformed JSON and exclusions`() = runTest {
        val enabled = AmberSettings(trustScoreEnabled = true, torMode = TorMode.DISABLED)
        val disabled = AmberSettings(trustScoreEnabled = false)

        assertTrue(TrustScoreService.isEnabled(enabled))
        assertFalse(TrustScoreService.isEnabled(disabled))
        assertTrue(TrustScoreService.isExcludedFromScoring("ws://127.0.0.1:7777/"))
        assertNull(TrustScoreService.getScore("wss://relay.example.com/", disabled))
        assertNull(TrustScoreService.getScore("ws://127.0.0.1:7777/", enabled))

        every { HttpClientManager.getHttpClient(false) } returns stubClient(200, """{"success":true,"data":{"score":88.6}}""".toByteArray())
        assertEquals(88, TrustScoreService.getScore("wss://relay.example.com/", enabled))
        assertEquals(88, TrustScoreService.getScore("wss://relay.example.com/", enabled))
        verify(exactly = 1) { HttpClientManager.getHttpClient(false) }

        TrustScoreService.clearCache()
        every { HttpClientManager.getHttpClient(false) } returns stubClient(200, """{"success":false}""".toByteArray())
        assertNull(TrustScoreService.getScore("wss://relay.example.com/", enabled))

        TrustScoreService.clearCache()
        every { HttpClientManager.getHttpClient(false) } returns stubClient(500, ByteArray(0))
        assertNull(TrustScoreService.getScore("wss://relay.example.com/", enabled))

        TrustScoreService.clearCache()
        every { HttpClientManager.getHttpClient(false) } throws IllegalStateException("offline")
        assertNull(TrustScoreService.getScore("wss://relay.example.com/", enabled))
    }

    @Test
    fun `ReportSender handles blank offline anonymous and resolveDeveloperDmRelays`() = runTest {
        val sender = ReportSender(context, relayClient, settingsStore, this)
        var doneCount = 0
        val copied = mutableListOf<String>()

        sender.send(null, "   ", { copied.add(it) }) { doneCount++ }
        assertEquals(1, doneCount)
        assertTrue(copied.isEmpty())

        every { BuildFlavorChecker.isOfflineFlavor() } returns true
        sender.send(null, "crash report", { copied.add(it) }) { doneCount++ }
        advanceUntilIdle()
        assertEquals(listOf("crash report"), copied)
        assertEquals(2, doneCount)
        verify(atLeast = 1) { context.startActivity(any()) }

        coEvery { nostrClient.fetchAll(any<NormalizedRelayUrl>(), any<List<Filter>>(), any<Long>()) } returns emptyList()
        val resolved = resolveDeveloperDmRelays(nostrClient, settingsStore)
        assertTrue(resolved.isEmpty())
    }

    @Test
    fun `ImageLoaderFactory creates ImageLoader routes calls and trims memory cache`() = runTest {
        every { HttpClientManager.getLocalHttpClient() } returns stubClient(200, ByteArray(0))
        every { HttpClientManager.getHttpClient(any()) } returns stubClient(200, ByteArray(0))
        val factory = ImageLoaderFactory(settingsStore, { true }, this)

        val loader = factory.newImageLoader(context)
        assertNotNull(loader)
        assertNotNull(loader.memoryCache)
        assertNotNull(loader.diskCache)
        loader.execute(ImageRequest.Builder(context).data("https://img.test/a.png").build())
        loader.execute(ImageRequest.Builder(context).data("http://127.0.0.1:8080/local.png").build())

        factory.trimMemoryCache(context)
        advanceUntilIdle()
    }
}
