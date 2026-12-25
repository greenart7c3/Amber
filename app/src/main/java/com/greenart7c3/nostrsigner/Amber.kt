package com.greenart7c3.nostrsigner

import android.app.Application
import android.content.Context
import android.os.StrictMode
import androidx.appcompat.app.AppCompatActivity
import androidx.collection.LruCache
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.SingletonImageLoader
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.AccountDatabases
import com.greenart7c3.nostrsigner.models.AmberSettings
import com.greenart7c3.nostrsigner.models.TimeUtils as AmberTimeUtils
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.models.UpdateCheckFrequency
import com.greenart7c3.nostrsigner.okhttp.HttpClientManager
import com.greenart7c3.nostrsigner.relays.AppRelayClient
import com.greenart7c3.nostrsigner.relays.NostrClientLoggerListener
import com.greenart7c3.nostrsigner.service.AndroidAutoSignNotifier
import com.greenart7c3.nostrsigner.service.AppLockManager
import com.greenart7c3.nostrsigner.service.AutoSignNotifier
import com.greenart7c3.nostrsigner.service.BackupApplicationsWorker
import com.greenart7c3.nostrsigner.service.BunkerNotificationActions
import com.greenart7c3.nostrsigner.service.BunkerRequestUtils
import com.greenart7c3.nostrsigner.service.BunkerResponder
import com.greenart7c3.nostrsigner.service.ClearLogsWorker
import com.greenart7c3.nostrsigner.service.ConnectivityService
import com.greenart7c3.nostrsigner.service.ConnectivityServiceController
import com.greenart7c3.nostrsigner.service.EphemeralPayloadStore
import com.greenart7c3.nostrsigner.service.ImageLoaderFactory
import com.greenart7c3.nostrsigner.service.IntentRateLimiter
import com.greenart7c3.nostrsigner.service.IntentUtils
import com.greenart7c3.nostrsigner.service.KillSwitchActions
import com.greenart7c3.nostrsigner.service.LocalBunkerRelayServer
import com.greenart7c3.nostrsigner.service.LocalNetworkRelayWatcher
import com.greenart7c3.nostrsigner.service.NetworkState
import com.greenart7c3.nostrsigner.service.NotificationSubscription
import com.greenart7c3.nostrsigner.service.OnDemandBuiltInTor
import com.greenart7c3.nostrsigner.service.ProfileSubscription
import com.greenart7c3.nostrsigner.service.ProxyIntentHandler
import com.greenart7c3.nostrsigner.service.ProxyResponseSubscription
import com.greenart7c3.nostrsigner.service.RemoteBunkerClient
import com.greenart7c3.nostrsigner.service.SharedFiles
import com.greenart7c3.nostrsigner.service.TorManager
import com.greenart7c3.nostrsigner.service.TorStartup
import com.greenart7c3.nostrsigner.service.TorStatus
import com.greenart7c3.nostrsigner.service.TrustScoreService
import com.greenart7c3.nostrsigner.service.UpdateCheckWorker
import com.greenart7c3.nostrsigner.service.ZapstoreUpdater
import com.greenart7c3.nostrsigner.service.crashreports.AppPendingReports
import com.greenart7c3.nostrsigner.service.crashreports.CrashReportCache
import com.greenart7c3.nostrsigner.service.crashreports.UnexpectedCrashSaver
import com.greenart7c3.nostrsigner.service.watchBunkerRequestExpiry
import com.vitorpamplona.quartz.nip01Core.relay.client.auth.RelayAuthenticator
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip42RelayAuth.RelayAuthEvent
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class Amber :
    Application(),
    LifecycleObserver,
    SettingsStore {
    private var mainActivityRef: WeakReference<AppCompatActivity?>? = null
    val crashReportCache: CrashReportCache by lazy { CrashReportCache(this.applicationContext) }
    val pendingReports = AppPendingReports()

    fun setMainActivity(activity: AppCompatActivity?) {
        AmberLog.d(TAG, "Setting main activity ref to $activity")
        mainActivityRef = WeakReference(activity)
    }

    fun getMainActivity(): AppCompatActivity? = if (mainActivityRef != null) mainActivityRef!!.get() else null

    val exceptionHandler =
        CoroutineExceptionHandler { _, throwable ->
            AmberLog.e("AmberCoroutine", "Caught exception: ${throwable.message}", throwable)
            if (throwable is FailedMigrationException) throw throwable
            if (throwable is OutOfMemoryError) crashReportCache.saveReport(throwable)
        }

    val applicationIOScope = CoroutineScope(Dispatchers.IO + SupervisorJob() + exceptionHandler)

    val accountDatabases = AccountDatabases(this, this, applicationIOScope)

    val payloadStore = EphemeralPayloadStore(applicationIOScope)

    val autoSignNotifier: AutoSignNotifier by lazy {
        AndroidAutoSignNotifier(this, this, accountDatabases, applicationIOScope)
    }

    internal val trampolineWarmup by lazy { IntentTrampolineWarmup(this, applicationIOScope) }

    override var settings: AmberSettings = AmberSettings()

    val appLock = AppLockManager(settingsProvider = { settings })

    init {
        if (!isIntentTrampolineProcess()) {
            installBeforeContentProvidersAreCreated()
        }
    }

    private fun installBeforeContentProvidersAreCreated() {
        AccountStorage.install(accountRepository = accountDatabases, appScope = applicationIOScope)
        SecureCryptoHelper.install(this, accountDatabases)
        LocalPreferences.install(this, accountDatabases)
        IntentUtils.install(accountDatabases, applicationIOScope, payloadStore, autoSignNotifier) { getMainActivity() }
        ProxyIntentHandler.install(this, accountDatabases, applicationIOScope) { getMainActivity() }
        RemoteBunkerClient.install(
            accountRepository = accountDatabases,
            appScope = applicationIOScope,
            relayClientProvider = { relayClient },
            proxySubscriptionProvider = { proxyResponseSubscription },
            settingsStore = this,
            ensureTransportReady = { torStartup.start() },
        )
        BunkerNotificationActions.install(
            settingsStore = this,
            accountRepository = accountDatabases,
            bunkerResponderProvider = { bunkerResponder },
            appScope = applicationIOScope,
        )
        KillSwitchActions.install(
            settingsStore = this,
            relayClientProvider = { relayClient },
            appScope = applicationIOScope,
        )
    }

    val intentRateLimiter = IntentRateLimiter(
        config = { IntentRateLimiter.Config(settings.rateLimitEnabled, settings.rateLimitMaxPerWindow, settings.rateLimitWindowSeconds) },
    )

    override val themeMode by lazy { MutableStateFlow(DevicePreferences.getThemeMode(this)) }

    @Volatile var isSettingsLoaded = false

    private val imageLoaderFactory by lazy { ImageLoaderFactory(settingsStore = this, isSettingsLoaded = { isSettingsLoaded }, scope = applicationIOScope) }

    val connectivityServiceController: ConnectivityServiceController by lazy {
        ConnectivityServiceController(
            appContext = this,
            accountRepository = accountDatabases,
            onStoppedWithoutConnections = { wasServiceRunning ->
                relayClient.stats.clearNotification()
                if (wasServiceRunning || !isAppInForeground) {
                    localBunkerRelay.stop()
                }
                onDemandBuiltInTor.stopIfIdleInBackground()
            },
        )
    }

    val relayClient: AppRelayClient by lazy {
        AppRelayClient(
            appContext = this,
            settingsStore = this,
            isSettingsLoaded = { isSettingsLoaded },
            scope = applicationIOScope,
            updateSubscriptions = {
                if (isAppInForeground) profileSubscription.updateFilters()
                notificationSubscription.updateFilter()
                proxyResponseSubscription.updateFilter()
            },
            closeSubscriptions = {
                profileSubscription.closeSub()
                notificationSubscription.closeAllSubs()
                proxyResponseSubscription.closeAllSubs()
            },
            onSyncService = { connectivityServiceController.sync() },
            shouldShowKillSwitchNotification = { ConnectivityService.isRunning },
        ).also { created ->
            RelayAuthenticator(created.client, applicationIOScope) { _, event, _ -> signedByEveryAccountThatCan(event) }
            created.client.addConnectionListener(
                NostrClientLoggerListener(
                    this,
                    created.stats,
                    applicationIOScope,
                    settingsStore = this,
                    relayClient = created,
                    accountRepository = accountDatabases,
                    onRelayMarkedDead = { notificationSubscription.updateFilter() },
                ),
            )
            if (!BuildFlavorChecker.isOfflineFlavor()) {
                created.client.addConnectionListener(
                    LocalNetworkRelayWatcher(
                        appContext = this,
                        scope = applicationIOScope,
                        isProxied = created::isRelayProxied,
                        shouldIgnore = {
                            settings.killSwitch.value || System.currentTimeMillis() - created.intentionalDisconnectTime < INTENTIONAL_DISCONNECT_WINDOW_MILLIS
                        },
                    ),
                )
            }
        }
    }

    val torStartup by lazy { TorStartup(this, this, relayClient, applicationIOScope) }

    val onDemandBuiltInTor: OnDemandBuiltInTor by lazy {
        OnDemandBuiltInTor(
            scope = applicationIOScope,
            isOfflineFlavor = { BuildFlavorChecker.isOfflineFlavor() },
            isBuiltInTorMode = { settings.torMode == TorMode.BUILTIN },
            isAppInForeground = { isAppInForeground },
            startTor = { torStartup.start() },
            isIdleToStop = {
                !isAppInForeground &&
                    !ConnectivityService.isRunning &&
                    !connectivityServiceController.hasActiveBackgroundConnections()
            },
            stopTor = {
                if (TorManager.status.value != TorStatus.Stopped) {
                    TorManager.stop()
                }
            },
        )
    }

    val notificationCache = LruCache<String, Long>(512)

    private suspend fun signedByEveryAccountThatCan(template: EventTemplate<RelayAuthEvent>): List<RelayAuthEvent> {
        val saved = AccountStorage.all(this).mapNotNull { account ->
            runCatching {
                if (account.isProxy) account.signer.sign(template) else account.sign(template)
            }.onFailure { e ->
                AmberLog.e(TAG, "NIP-42 auth signing failed for ${account.npub}", e)
            }.getOrNull()
        }
        val transient = proxyResponseSubscription.transientAuthSigners.mapNotNull { signer ->
            runCatching { signer.sign(template) }.onFailure { e ->
                AmberLog.e(TAG, "NIP-42 transient auth signing failed", e)
            }.getOrNull()
        }
        return saved + transient
    }

    val localBunkerRelay by lazy { LocalBunkerRelayServer(this, this, accountDatabases, relayClient) }

    val bunkerResponder by lazy {
        BunkerResponder(
            appContext = this,
            settingsStore = this,
            accountRepository = accountDatabases,
            relayClient = relayClient,
            scope = applicationIOScope,
            localBunkerRelay = localBunkerRelay,
            autoSignNotifier = autoSignNotifier,
            ensureTransportReady = { torStartup.start() },
            currentActivity = { getMainActivity() },
        )
    }

    val notificationSubscription: NotificationSubscription by lazy {
        NotificationSubscription(
            relayClient.client,
            this,
            settingsStore = this,
            accountRepository = accountDatabases,
            bunkerResponder = bunkerResponder,
            scope = applicationIOScope,
            notificationCache = notificationCache,
            autoSignNotifier = autoSignNotifier,
            ensureConnected = relayClient::ensureConnected,
            onSubscribedRelaysChanged = { relayClient.updateSubscribedRelays("bunker", it) },
            onFilterUpdated = { connectivityServiceController.sync() },
        )
    }

    val profileSubscription: ProfileSubscription by lazy {
        ProfileSubscription(relayClient.client, this, applicationIOScope, settingsStore = this, relayClient = relayClient)
    }

    val proxyResponseSubscription: ProxyResponseSubscription by lazy {
        ProxyResponseSubscription(
            relayClient.client,
            this,
            applicationIOScope,
            relayClient::ensureConnected,
            onSubscribedRelaysChanged = { relayClient.updateSubscribedRelays("proxy", it) },
            onFilterUpdated = { connectivityServiceController.sync() },
        )
    }

    val zapstoreUpdater: ZapstoreUpdater? by lazy {
        if (!BuildFlavorChecker.isOfflineFlavor() && !BuildFlavorChecker.isFdroidBuild()) {
            ZapstoreUpdater(relayClient.client, applicationIOScope, relayClient = relayClient, appContext = this)
        } else {
            null
        }
    }

    private val appStartupTasksStarted = AtomicBoolean(false)

    private val processLifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            AmberLog.d("ProcessLifecycleOwner", "App in foreground")
            isAppInForeground = true
            appLock.onAppForegrounded()
            BunkerRequestUtils.pruneExpired(this@Amber)

            if (!settings.killSwitch.value && settings.autoCheckUpdates) {
                applicationIOScope.launch {
                    maybeCheckForUpdates()
                }
            }
        }

        override fun onStop(owner: LifecycleOwner) {
            AmberLog.d("ProcessLifecycleOwner", "App in background")
            isAppInForeground = false
            appLock.onAppBackgrounded()
            onDemandBuiltInTor.cancelForeground()
            if (!BuildFlavorChecker.isOfflineFlavor()) {
                applicationIOScope.launch {
                    if (!isAppInForeground && !ConnectivityService.isRunning) {
                        val hasBackgroundConnections = connectivityServiceController.hasActiveBackgroundConnections()
                        if (!isAppInForeground && !hasBackgroundConnections && !ConnectivityService.isRunning) {
                            localBunkerRelay.stop()
                            onDemandBuiltInTor.stopIfIdleInBackground()
                        }
                    }
                }
            }
        }
    }

    val networkState = NetworkState()

    override fun onCreate() {
        super.onCreate()
        if (isIntentTrampolineProcess()) return
        SingletonImageLoader.setSafe(imageLoaderFactory)

        if (BuildConfig.DEBUG) {
            enableStrictMode()
        }

        migrateLegacyStorageBeforeAnythingReadsIt()
        LocalPreferences.presetProxyFromPrefs(this)
        settings = LocalPreferences.loadSettingsAtStartup(this)
        isSettingsLoaded = true
        appLock.initialize()
        HttpClientManager.setDefaultUserAgent("Amber/${BuildConfig.VERSION_NAME}")
        settings.language?.let { AppLanguage.apply(it) }
        ProcessLifecycleOwner.get().lifecycle.addObserver(processLifecycleObserver)
        watchBunkerRequestExpiry(
            scope = applicationIOScope,
            state = BunkerRequestUtils.state,
        ) { now ->
            BunkerRequestUtils.pruneExpired(this@Amber, now)
        }
        if (!BuildFlavorChecker.isOfflineFlavor()) {
            TorManager.init(this)
            applicationIOScope.launch {
                ClearLogsWorker.schedule(this@Amber)
                UpdateCheckWorker.schedule(this@Amber)
                BackupApplicationsWorker.schedule(this@Amber)
            }
        }
        applicationIOScope.launch {
            LauncherShortcuts.publish(this@Amber)
            KillSwitchActions.sync(this@Amber)
        }
        runAppStartupTasks()
        attachRelayListeners()
        trampolineWarmup.ensureWarm()
        UnexpectedCrashSaver.install(crashReportCache)

        buildImageLoaderOffMainThread()
        loadTimeZoneDataOffMainThread()
    }

    private fun attachRelayListeners() {
        relayClient.stats.createNotificationChannel()
        notificationSubscription
        profileSubscription
        proxyResponseSubscription
        zapstoreUpdater
    }

    private fun migrateLegacyStorageBeforeAnythingReadsIt() {
        if (LegacyStorageMigration.needed(this)) {
            runBlocking { LegacyStorageMigration.run(this@Amber) }
        }
    }

    private fun buildImageLoaderOffMainThread() {
        applicationIOScope.launch {
            SingletonImageLoader.get(this@Amber)
        }
    }

    private fun loadTimeZoneDataOffMainThread() {
        applicationIOScope.launch {
            AmberTimeUtils.warmUp(this@Amber)
        }
    }

    private fun enableStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectAll()
                .penaltyLog()
                .build(),
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectAll()
                .penaltyLog()
                .build(),
        )
    }

    private fun runAppStartupTasks() {
        if (!appStartupTasksStarted.compareAndSet(false, true)) return
        applicationIOScope.launch {
            runCatching { SharedFiles.cleanUp(this@Amber) }
            try {
                val currentAccount = SavedAccounts.current(this@Amber)
                if (currentAccount.isNullOrBlank() && SavedAccounts.all(this@Amber).isNotEmpty()) {
                    SavedAccounts.switchTo(this@Amber, SavedAccounts.all(this@Amber).first().npub)
                }
                LocalPreferences.reloadApp(this@Amber)

                try {
                    SecureCryptoHelper.completePendingRotation(this@Amber)
                } catch (e: Exception) {
                    AmberLog.e(TAG, "Failed to complete pending key rotation", e)
                }

                repairLegacyConnectedFlags()
            } catch (e: Exception) {
                AmberLog.e(TAG, "Failed to run app startup tasks", e)
                if (e is CancellationException) throw e
                if (e is FailedMigrationException) throw e
            }
        }
    }

    private suspend fun repairLegacyConnectedFlags() {
        SavedAccounts.all(this).forEach { info ->
            accountDatabases.getDatabase(info.npub)
            val cacheInvalidatingDaos = accountDatabases.daos(info.npub)
            cacheInvalidatingDaos.applicationListDao.getAllNotConnected().forEach { app ->
                if (app.application.secret.isNotEmpty() && app.application.secret != app.application.key) {
                    app.application.isConnected = true
                    cacheInvalidatingDaos.permissionWriteDao.insertApplicationWithPermissions(app)
                }
            }
        }
    }

    suspend fun syncConnectivityService() {
        connectivityServiceController.sync()
    }

    fun syncConnectivityServiceAsync() {
        if (BuildFlavorChecker.isOfflineFlavor()) return
        applicationIOScope.launch {
            syncConnectivityService()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (isIntentTrampolineProcess()) return

        if (level == TRIM_MEMORY_UI_HIDDEN) {
            appLock.onAppBackgrounded()
            imageLoaderFactory.trimMemoryCache(this)
        } else if (level >= TRIM_MEMORY_BACKGROUND) {
            imageLoaderFactory.trimMemoryCache(this)
            TrustScoreService.clearCache()
            payloadStore.evictExpired()
            accountDatabases.clearMemoryCaches()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (isIntentTrampolineProcess()) return
        imageLoaderFactory.trimMemoryCache(this)
        TrustScoreService.clearCache()
        payloadStore.evictExpired()
        accountDatabases.clearMemoryCaches()
    }

    override fun onTerminate() {
        super.onTerminate()
        applicationIOScope.cancel()
    }

    fun isUpdateCheckDue(): Boolean {
        val lastCheck = UpdateCheckSettings.getLastUpdateCheckTime(this)
        val now = System.currentTimeMillis()
        return when (settings.updateCheckFrequency) {
            UpdateCheckFrequency.DAILY -> now - lastCheck > 24 * 60 * 60 * 1000L
            UpdateCheckFrequency.WEEKLY -> now - lastCheck > 7 * 24 * 60 * 60 * 1000L
        }
    }

    suspend fun maybeCheckForUpdates() {
        val updater = zapstoreUpdater ?: return
        if (isUpdateCheckDue()) {
            UpdateCheckSettings.setLastUpdateCheckTime(this, System.currentTimeMillis())
            updater.checkForUpdates()
        }
    }

    companion object {
        private const val INTENTIONAL_DISCONNECT_WINDOW_MILLIS = 2_000L

        @Volatile
        var isAppInForeground = false
        const val TAG = "Amber"

        const val DEVELOPER_HEX_KEY = "7579076d9aff0a4cfdefa7e2045f2486c7e5d8bc63bfc6b45397233e1bbfcb19"
    }
}

class FailedMigrationException(msg: String) : Exception(msg)

val Context.amber: Amber get() = applicationContext as Amber
