package com.greenart7c3.nostrsigner.desktop

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import com.greenart7c3.nostrsigner.common.relays.RelayHealthTracker
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.d_approve
import com.greenart7c3.nostrsigner.commonsui.d_auto_locked_body
import com.greenart7c3.nostrsigner.commonsui.d_auto_locked_title
import com.greenart7c3.nostrsigner.commonsui.d_hidden_no_tray
import com.greenart7c3.nostrsigner.commonsui.d_lock_now
import com.greenart7c3.nostrsigner.commonsui.d_locked
import com.greenart7c3.nostrsigner.commonsui.d_tray_hide
import com.greenart7c3.nostrsigner.commonsui.d_tray_locked
import com.greenart7c3.nostrsigner.commonsui.d_tray_open
import com.greenart7c3.nostrsigner.commonsui.d_tray_pending
import com.greenart7c3.nostrsigner.commonsui.d_tray_quit
import com.greenart7c3.nostrsigner.commonsui.d_tray_tooltip
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.reject
import com.greenart7c3.nostrsigner.desktop.core.AccountManager
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.AmberLogger
import com.greenart7c3.nostrsigner.desktop.core.AppImageIntegration
import com.greenart7c3.nostrsigner.desktop.core.AutoSignNotificationCoalescer
import com.greenart7c3.nostrsigner.desktop.core.AutoStart
import com.greenart7c3.nostrsigner.desktop.core.BuildVariant
import com.greenart7c3.nostrsigner.desktop.core.BunkerRelays
import com.greenart7c3.nostrsigner.desktop.core.CrashReporter
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.FlatpakEnv
import com.greenart7c3.nostrsigner.desktop.core.InitialWindowMode
import com.greenart7c3.nostrsigner.desktop.core.LinuxSystemTheme
import com.greenart7c3.nostrsigner.desktop.core.LocalBunkerRelay
import com.greenart7c3.nostrsigner.desktop.core.LocalSigner
import com.greenart7c3.nostrsigner.desktop.core.LockedConnectionIndex
import com.greenart7c3.nostrsigner.desktop.core.NetworkConnectivity
import com.greenart7c3.nostrsigner.desktop.core.Notifier
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.PendingErrors
import com.greenart7c3.nostrsigner.desktop.core.RelayConnections
import com.greenart7c3.nostrsigner.desktop.core.SettingsStore
import com.greenart7c3.nostrsigner.desktop.core.StartupWindow
import com.greenart7c3.nostrsigner.desktop.core.Strings
import com.greenart7c3.nostrsigner.desktop.core.SystemdCredentialUnlock
import com.greenart7c3.nostrsigner.desktop.core.TrayIcon
import com.greenart7c3.nostrsigner.desktop.core.UriLaunch
import com.greenart7c3.nostrsigner.desktop.core.WindowsHello
import com.greenart7c3.nostrsigner.desktop.core.allowsQuickApprove
import com.greenart7c3.nostrsigner.desktop.core.dropPending
import com.greenart7c3.nostrsigner.desktop.core.notificationMessage
import com.greenart7c3.nostrsigner.desktop.core.notificationTitle
import com.greenart7c3.nostrsigner.desktop.core.pruneExpired
import com.greenart7c3.nostrsigner.desktop.core.pruneExpiredApplications
import com.greenart7c3.nostrsigner.desktop.core.recordActivity
import com.greenart7c3.nostrsigner.desktop.ui.App
import com.greenart7c3.nostrsigner.desktop.ui.MIN_WINDOW_SIZE
import com.greenart7c3.nostrsigner.desktop.ui.NostrSignerTheme
import com.greenart7c3.nostrsigner.desktop.ui.RequestChoices
import com.greenart7c3.nostrsigner.desktop.ui.RequestNotificationPopup
import com.greenart7c3.nostrsigner.desktop.ui.amberIconPainter
import com.greenart7c3.nostrsigner.desktop.ui.handleShortcut
import com.greenart7c3.nostrsigner.desktop.ui.initialWindowSize
import com.greenart7c3.nostrsigner.desktop.ui.isX11Toolkit
import com.greenart7c3.nostrsigner.desktop.ui.shouldPersistWindowBounds
import com.greenart7c3.nostrsigner.desktop.ui.trayIconPainter
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Window
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

object Session {
    val account = MutableStateFlow<DesktopAccount?>(null)
    val loading = MutableStateFlow(true)
    val ready = MutableStateFlow(false)
    val addingAccount = MutableStateFlow(false)

    fun boot() {
        NetworkConnectivity.start(AmberDesktop.applicationIOScope)
        RelayConnections.startTor()
        AmberDesktop.applicationIOScope.launch {
            if (PassphraseLock.isLocked()) {
                SystemdCredentialUnlock.tryUnlockAtStartup()
            }
            var engineStarted = false
            PassphraseLock.state.collect { status ->
                when (status) {
                    PassphraseLock.Status.LOCKED, PassphraseLock.Status.DISABLED -> {
                        ready.value = false
                        account.value = null
                        loading.value = false
                    }

                    PassphraseLock.Status.UNLOCKED -> {
                        CrashReporter.loadAfterUnlock()
                        val saved = AmberDesktop.settings.currentAccount
                        val npub = saved.ifBlank { AccountsStore.accounts.value.firstOrNull()?.npub ?: "" }
                        if (npub.isNotBlank()) {
                            account.value = AmberDesktop.account(npub)
                        }
                        ready.value = true
                        loading.value = false
                        RelayHealthTracker.reset()
                        AmberDesktop.client.resetBackoff()
                        LocalBunkerRelay.invalidateApprovedSenders()
                        if (engineStarted) {
                            AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters(shouldReconnect = true)
                        } else {
                            AmberDesktop.engine.start()
                            engineStarted = true
                        }
                    }
                }
            }
        }
    }

    suspend fun switchTo(npub: String) {
        SettingsStore.update { it.copy(currentAccount = npub) }
        account.value = AmberDesktop.account(npub)
        addingAccount.value = false
    }

    fun onAccountAdded(newAccount: DesktopAccount) {
        account.value = newAccount
        addingAccount.value = false
        AmberDesktop.applicationIOScope.launch {
            AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters()
        }
    }

    suspend fun logout(npub: String) {
        AmberDesktop.engine.dropPending(PendingErrors.ACCOUNT_REMOVED) { it.account.npub == npub }
        AmberDesktop.store(npub).deleteAllFiles()
        AccountsStore.delete(npub)
        AmberDesktop.evictAccount(npub)
        if (AccountsStore.accounts.value.isEmpty()) {
            LockedConnectionIndex.clear()
        } else {
            LockedConnectionIndex.syncFromUnlockedStores()
        }
        val next = AccountsStore.accounts.value.firstOrNull()?.npub ?: ""
        SettingsStore.update { it.copy(currentAccount = next) }
        account.value = if (next.isBlank()) null else AmberDesktop.account(next)
        AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters()
    }

    fun saveMeta(acc: DesktopAccount) {
        AccountManager.saveAccountMeta(acc)
    }
}

private object DesktopTray {
    val isLinux = System.getProperty("os.name").lowercase().let { it.contains("linux") || it.contains("nix") || it.contains("nux") }
    val windowVisible = MutableStateFlow(true)
    val windowMinimized = MutableStateFlow(false)
    val windowFocused = MutableStateFlow(false)
    val quitRequested = MutableStateFlow(false)
    val restoreRequest = MutableStateFlow(0L)

    val instance = MutableStateFlow<NativeTray?>(null)

    fun showWindow() {
        windowVisible.value = true
        windowMinimized.value = false
        restoreRequest.update { it + 1L }
    }

    fun hideWindow() {
        windowVisible.value = false
    }

    fun toggleWindow() {
        if (windowVisible.value && !windowMinimized.value) {
            hideWindow()
        } else {
            showWindow()
        }
    }
}

private fun setX11WindowClass() {
    runCatching {
        val toolkit = java.awt.Toolkit.getDefaultToolkit()
        if (!isX11Toolkit(toolkit.javaClass.name)) return
        toolkit.javaClass.getDeclaredField("awtAppClassName").apply {
            isAccessible = true
            set(toolkit, AppImageIntegration.WINDOW_CLASS)
        }
    }.onFailure { AmberLogger.e("Main", "could not set WM_CLASS", it) }
}

fun main(args: Array<String>) {
    if (System.getProperty("apple.awt.application.appearance") == null) {
        System.setProperty("apple.awt.application.appearance", "system")
    }
    CrashReporter.install()
    Strings.install()
    val launchUri = UriLaunch.extract(args) ?: UriLaunch.readForwardedUri()
    val minimizedArg = StartupWindow.hasMinimizedArg(args)
    if (!initializeInstance(launchUri, minimizedArg)) return

    if (SettingsStore.settings.value.startOnBoot && !FlatpakEnv.isFlatpak()) {
        AutoStart.setEnabled(true)
    }
    if (DesktopTray.isLinux) {
        startLinuxNativeTray()
        setX11WindowClass()
    }
    if (LinuxSystemTheme.isLinux()) {
        LinuxSystemTheme.start(AmberDesktop.applicationIOScope)
        LinuxSystemTheme.awaitInitialProbe()
    }

    Session.boot()
    runDesktopApplication(
        startMinimized = SettingsStore.settings.value.startMinimized || minimizedArg,
        hasLaunchUri = launchUri != null,
    )
}

@Suppress("NoComments")
private fun initializeInstance(launchUri: String?, minimizedArg: Boolean): Boolean {
    if (!UriLaunch.tryAcquireSingleInstance()) {
        val handedOff = when {
            launchUri != null -> UriLaunch.forwardToRunningInstance(launchUri)
            StartupWindow.shouldAskRunningInstanceToShow(launchUri, minimizedArg) -> {
                UriLaunch.askRunningInstanceToShow()
                true
            }
            else -> true
        }
        if (handedOff) return false
    } else {
        // AWT keeps secondary macOS processes alive after main; register Apple-event handler only in primary.
        UriLaunch.installMacHandlers()
        UriLaunch.registerSchemeHandler()
        AppImageIntegration.sync()
        UriLaunch.startIpcServer()
        LocalSigner.start()
        if (SettingsStore.settings.value.localBunkerServer) {
            LocalBunkerRelay.start(BunkerRelays.localBunkerPort())
        }
    }
    if (launchUri != null) UriLaunch.pending.value = launchUri
    return true
}

@Suppress("NoComments")
private fun startLinuxNativeTray() {
    // Dorkbox must load GTK before Compose/AWT initializes it, or AppIndicator fails on Linux.
    if (System.getenv("AMBER_DISABLE_TRAY") != null) return
    NativeTray.createBounded(
        icon = { SettingsStore.settings.value.trayIcon },
        tooltip = getStringBlocking(if (PassphraseLock.isLocked()) Res.string.d_tray_locked else Res.string.d_tray_tooltip),
        openLabel = getStringBlocking(Res.string.d_tray_open),
        lockLabel = getStringBlocking(Res.string.d_lock_now),
        quitLabel = getStringBlocking(Res.string.d_tray_quit),
        onToggle = DesktopTray::toggleWindow,
        onLock = { PassphraseLock.lock() },
        onQuit = { DesktopTray.quitRequested.value = true },
        onLateTray = { DesktopTray.instance.value = it },
    )?.let { DesktopTray.instance.value = it }
}

private fun runDesktopApplication(startMinimized: Boolean, hasLaunchUri: Boolean) {
    application {
        val awtTrayUsable = rememberAwtTrayUsable()
        val initialMode = rememberInitialWindowMode(
            startMinimized = startMinimized,
            hasLaunchUri = hasLaunchUri,
            awtTrayUsable = awtTrayUsable,
        )
        val windowState = rememberSavedWindowState(startMinimized = initialMode == InitialWindowMode.MINIMIZED)
        val pending by AmberDesktop.engine.pending.collectAsState()
        val settings by SettingsStore.settings.collectAsState()
        val language by Strings.currentLanguage.collectAsState()
        val lockStatus by PassphraseLock.state.collectAsState()
        val windowVisible by DesktopTray.windowVisible.collectAsState()
        val windowMinimized by DesktopTray.windowMinimized.collectAsState()
        val restoreRequest by DesktopTray.restoreRequest.collectAsState()
        val nativeTray by DesktopTray.instance.collectAsState()
        val trayUsable = awtTrayUsable || nativeTray != null
        val closeWindow = rememberCloseWindowAction(settings.closeToTray, trayUsable)

        PersistWindowBoundsEffect(windowState)
        DesktopLifecycleEffects(
            windowState = windowState,
            restoreRequest = restoreRequest,
            showNotifications = settings.showNotifications,
        )
        DesktopTrayHost(
            awtTrayUsable = awtTrayUsable,
            nativeTray = nativeTray,
            pendingCount = pending.size,
            windowOpen = windowVisible && !windowMinimized,
            lockStatus = lockStatus,
            language = language,
            trayIcon = settings.trayIcon,
        )
        RequestNotificationHost(
            pending = pending,
            showNotifications = settings.showNotifications,
            trayUsable = trayUsable,
        )
        AutoSignNotificationHost()
        AmberMainWindow(
            windowState = windowState,
            windowVisible = windowVisible,
            restoreRequest = restoreRequest,
            pendingCount = pending.size,
            lockStatus = lockStatus,
            language = language,
            onCloseRequest = closeWindow,
        )
    }
}

@Composable
private fun rememberInitialWindowMode(
    startMinimized: Boolean,
    hasLaunchUri: Boolean,
    awtTrayUsable: Boolean,
): InitialWindowMode = remember {
    StartupWindow.resolveInitialMode(
        startMinimized = startMinimized,
        hasLaunchUri = hasLaunchUri,
        needsPassphraseSetup = PassphraseLock.state.value == PassphraseLock.Status.DISABLED,
        canHideToTray = DesktopTray.isLinux || awtTrayUsable,
    ).also { mode ->
        DesktopTray.windowVisible.value = mode != InitialWindowMode.HIDDEN_TO_TRAY
        DesktopTray.windowMinimized.value = mode == InitialWindowMode.MINIMIZED
    }
}

@Composable
private fun rememberSavedWindowState(startMinimized: Boolean): WindowState = remember {
    val saved = SettingsStore.settings.value
    WindowState(
        placement = if (saved.windowMaximized) WindowPlacement.Maximized else WindowPlacement.Floating,
        isMinimized = startMinimized,
        position = WindowPosition(Alignment.Center),
        size = initialWindowSize(saved.windowWidth, saved.windowHeight),
    )
}

@Composable
private fun rememberAwtTrayUsable(): Boolean = remember {
    !DesktopTray.isLinux && isTraySupported && runCatching { java.awt.SystemTray.getSystemTray() }.isSuccess
}

@Composable
private fun ApplicationScope.rememberCloseWindowAction(
    closeToTray: Boolean,
    trayUsable: Boolean,
): () -> Unit {
    val scope = rememberCoroutineScope()
    var noTrayNoticeShown by remember { mutableStateOf(false) }
    val trayActive = closeToTray && (trayUsable || DesktopTray.isLinux)
    return {
        if (!trayActive) {
            exitApplication()
        } else {
            DesktopTray.hideWindow()
            if (!trayUsable && !noTrayNoticeShown) {
                noTrayNoticeShown = true
                scope.launch(Dispatchers.IO) { Notifier.notify(BuildVariant.appName, getString(Res.string.d_hidden_no_tray)) }
            }
        }
    }
}

@Composable
private fun PersistWindowBoundsEffect(windowState: WindowState) {
    LaunchedEffect(windowState) {
        snapshotFlow { windowState.placement to windowState.size }
            .drop(1)
            .collectLatest { (placement, size) ->
                delay(500.milliseconds)
                if (!shouldPersistWindowBounds(DesktopTray.windowVisible.value, windowState.isMinimized, size)) return@collectLatest
                SettingsStore.update {
                    if (placement == WindowPlacement.Floating) {
                        it.copy(windowMaximized = false, windowWidth = size.width.value.toInt(), windowHeight = size.height.value.toInt())
                    } else {
                        it.copy(windowMaximized = placement == WindowPlacement.Maximized)
                    }
                }
            }
    }
}

@Composable
private fun ApplicationScope.DesktopLifecycleEffects(
    windowState: WindowState,
    restoreRequest: Long,
    showNotifications: Boolean,
) {
    val quitRequested by DesktopTray.quitRequested.collectAsState()
    LaunchedEffect(Unit) {
        while (true) {
            delay(15.seconds)
            AmberDesktop.engine.pruneExpired()
            AmberDesktop.engine.pruneExpiredApplications()
        }
    }
    LaunchedEffect(quitRequested) { if (quitRequested) exitApplication() }
    LaunchedEffect(windowState.isMinimized) { DesktopTray.windowMinimized.value = windowState.isMinimized }
    LaunchedEffect(restoreRequest) {
        if (restoreRequest > 0L) windowState.isMinimized = false
    }
    LaunchedEffect(Unit) {
        UriLaunch.pending.collect { uri ->
            if (uri != null) DesktopTray.showWindow()
        }
    }
    LaunchedEffect(Unit) {
        UriLaunch.showRequests.collect { DesktopTray.showWindow() }
    }
    LaunchedEffect(showNotifications) {
        PassphraseLock.autoLocked.collect { minutes ->
            if (showNotifications) {
                val title = getString(Res.string.d_auto_locked_title)
                val body = getString(Res.string.d_auto_locked_body, minutes)
                withContext(Dispatchers.IO) {
                    Notifier.notify(
                        title = title,
                        message = body,
                        actions = emptyList(),
                        tracked = false,
                        onActivate = DesktopTray::showWindow,
                    )
                }
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            DesktopTray.instance.value?.shutdown()
            NetworkConnectivity.stop()
            LinuxSystemTheme.stop()
        }
    }
}

@Composable
private fun ApplicationScope.DesktopTrayHost(
    awtTrayUsable: Boolean,
    nativeTray: NativeTray?,
    pendingCount: Int,
    windowOpen: Boolean,
    lockStatus: PassphraseLock.Status,
    language: String,
    trayIcon: TrayIcon,
) {
    NativeTrayUpdateEffect(
        nativeTray = nativeTray,
        pendingCount = pendingCount,
        windowOpen = windowOpen,
        lockStatus = lockStatus,
        language = language,
    )
    NativeTrayIconEffect(
        nativeTray = nativeTray,
        trayIcon = trayIcon,
    )
    if (awtTrayUsable) {
        DesktopAwtTray(
            language = language,
            pendingCount = pendingCount,
            windowOpen = windowOpen,
            lockStatus = lockStatus,
            trayIcon = trayIcon,
        )
    }
}

@Composable
private fun NativeTrayUpdateEffect(
    nativeTray: NativeTray?,
    pendingCount: Int,
    windowOpen: Boolean,
    lockStatus: PassphraseLock.Status,
    language: String,
) {
    LaunchedEffect(nativeTray, pendingCount, windowOpen, lockStatus, language) {
        val openLabel = if (windowOpen) {
            getString(Res.string.d_tray_hide)
        } else {
            getString(Res.string.d_tray_open)
        }
        nativeTray?.update(
            tooltip = trayTooltip(lockStatus, pendingCount),
            openLabel = openLabel,
            lockLabel = getString(Res.string.d_lock_now),
            showLock = lockStatus == PassphraseLock.Status.UNLOCKED,
        )
    }
}

@Composable
private fun NativeTrayIconEffect(
    nativeTray: NativeTray?,
    trayIcon: TrayIcon,
) {
    val currentTrayIcon by rememberUpdatedState(trayIcon)
    LaunchedEffect(nativeTray) {
        if (nativeTray == null) return@LaunchedEffect
        snapshotFlow { currentTrayIcon }
            .distinctUntilChanged()
            .conflate()
            .collect { icon ->
                if (nativeTray.appliedIcon == icon) return@collect
                withContext(Dispatchers.IO) {
                    nativeTray.setIcon(icon)
                }
            }
    }
}

private suspend fun trayTooltip(lockStatus: PassphraseLock.Status, pendingCount: Int): String = when {
    lockStatus == PassphraseLock.Status.LOCKED -> getString(Res.string.d_tray_locked)
    pendingCount == 0 -> getString(Res.string.d_tray_tooltip)
    else -> getString(Res.string.d_tray_pending, pendingCount)
}

@Composable
private fun RequestNotificationHost(
    pending: List<PendingBunkerRequest>,
    showNotifications: Boolean,
    trayUsable: Boolean,
) {
    var seenPending by remember { mutableStateOf(emptyList<PendingBunkerRequest>()) }
    var popupRequest by remember { mutableStateOf<PendingBunkerRequest?>(null) }
    val requestNotifications = remember { mutableMapOf<String, Notifier.Notification>() }
    val windowFocused by DesktopTray.windowFocused.collectAsState()
    val popupHover = remember { MutableInteractionSource() }
    val popupHovered by popupHover.collectIsHoveredAsState()

    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Notifier.nativeButtons() } }
    LaunchedEffect(pending) {
        dismissStaleNotifications(pending, requestNotifications)
        val request = pending.lastOrNull { new -> seenPending.none { it.isSameEntry(new) } }
        seenPending = pending
        if (request != null && !(DesktopTray.windowVisible.value && windowFocused)) {
            if (showNotifications) {
                if (!postNativeRequestNotification(request, requestNotifications)) {
                    popupRequest = request
                }
            } else if (!trayUsable) {
                DesktopTray.showWindow()
            }
        }
    }
    LaunchedEffect(windowFocused, popupHovered) { if (windowFocused && !popupHovered) popupRequest = null }

    popupRequest?.let { request ->
        if (pending.none { it.isSameEntry(request) }) {
            popupRequest = null
        } else {
            RequestNotificationPopup(
                request = request,
                title = request.notificationTitle(),
                message = requestNotificationMessage(request),
                onApprove = {
                    popupRequest = null
                    answerFromNotification(request, approve = true)
                },
                onReject = {
                    popupRequest = null
                    answerFromNotification(request, approve = false)
                },
                onOpen = {
                    popupRequest = null
                    DesktopTray.showWindow()
                },
                onDismiss = { popupRequest = null },
                hover = popupHover,
            )
        }
    }
}

@Composable
private fun AutoSignNotificationHost() {
    val coalescer = remember {
        AutoSignNotificationCoalescer(
            deliver = { delivery ->
                Notifier.notify(
                    title = delivery.title,
                    message = delivery.message,
                    actions = emptyList(),
                    tracked = false,
                    replaceKey = delivery.replaceKey,
                    replaces = delivery.replaces,
                    onActivate = DesktopTray::showWindow,
                )
            },
        )
    }
    LaunchedEffect(coalescer) {
        launch(Dispatchers.IO) { coalescer.run() }
        AmberDesktop.engine.autoSignedEvents.collect { coalescer.enqueue(it) }
    }
}

private fun dismissStaleNotifications(
    pending: List<PendingBunkerRequest>,
    requestNotifications: MutableMap<String, Notifier.Notification>,
) {
    val live = pending.mapTo(mutableSetOf()) { it.queueKey }
    requestNotifications.entries.removeAll { (key, posted) ->
        (key !in live).also { stale -> if (stale) posted.close() }
    }
}

private fun requestNotificationMessage(request: PendingBunkerRequest): String = request.notificationMessage(AccountsStore.accounts.value)

private suspend fun postNativeRequestNotification(
    request: PendingBunkerRequest,
    requestNotifications: MutableMap<String, Notifier.Notification>,
): Boolean {
    val nativeButtons = withContext(Dispatchers.IO) { Notifier.nativeButtons() }
    if (!nativeButtons) return false
    val message = requestNotificationMessage(request)
    val actions = buildList {
        if (request.allowsQuickApprove()) {
            add(Notifier.Action("approve", getString(Res.string.d_approve)) { answerFromNotification(request, approve = true) })
        }
        add(Notifier.Action("reject", getString(Res.string.reject)) { answerFromNotification(request, approve = false) })
    }
    return withContext(Dispatchers.IO) {
        val posted = Notifier.notify(
            request.notificationTitle(),
            message,
            actions,
            onActivate = DesktopTray::showWindow,
        )
        if (posted != null) requestNotifications[request.queueKey] = posted
        posted != null
    }
}

@Composable
private fun ApplicationScope.DesktopAwtTray(
    language: String,
    pendingCount: Int,
    windowOpen: Boolean,
    lockStatus: PassphraseLock.Status,
    trayIcon: TrayIcon,
) {
    val trayState = rememberTrayState()
    key(language) {
        val tooltip = when {
            lockStatus == PassphraseLock.Status.LOCKED -> getStringBlocking(Res.string.d_tray_locked)
            pendingCount == 0 -> getStringBlocking(Res.string.d_tray_tooltip)
            else -> getStringBlocking(Res.string.d_tray_pending, pendingCount)
        }
        Tray(
            icon = trayIconPainter(trayIcon),
            state = trayState,
            tooltip = tooltip,
            onAction = DesktopTray::showWindow,
            menu = {
                Item(
                    if (windowOpen) stringResource(Res.string.d_tray_hide) else stringResource(Res.string.d_tray_open),
                    onClick = DesktopTray::toggleWindow,
                )
                if (lockStatus == PassphraseLock.Status.UNLOCKED) {
                    Item(stringResource(Res.string.d_lock_now), onClick = { PassphraseLock.lock() })
                }
                Separator()
                Item(stringResource(Res.string.d_tray_quit), onClick = ::exitApplication)
            },
        )
    }
}

@Composable
private fun ApplicationScope.AmberMainWindow(
    windowState: WindowState,
    windowVisible: Boolean,
    restoreRequest: Long,
    pendingCount: Int,
    lockStatus: PassphraseLock.Status,
    language: String,
    onCloseRequest: () -> Unit,
) {
    val windowTitle = when {
        lockStatus == PassphraseLock.Status.LOCKED -> "${BuildVariant.appName} — ${stringResource(Res.string.d_locked)}"
        pendingCount == 0 -> BuildVariant.appName
        else -> "${BuildVariant.appName} ($pendingCount)"
    }
    Window(
        onCloseRequest = onCloseRequest,
        state = windowState,
        visible = windowVisible,
        title = windowTitle,
        icon = amberIconPainter(),
        onPreviewKeyEvent = { event ->
            PassphraseLock.recordActivity()
            handleShortcut(
                event,
                hideWindow = onCloseRequest,
                quit = ::exitApplication,
            )
        },
    ) {
        WindowRestoreEffect(window, windowVisible, windowState.isMinimized, restoreRequest)
        WindowPlatformEffects(window)
        key(language) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            PassphraseLock.recordActivity()
                        }
                    }
                },
            ) {
                NostrSignerTheme {
                    App()
                }
            }
        }
    }
}

@Composable
private fun WindowRestoreEffect(
    window: Window,
    windowVisible: Boolean,
    windowMinimized: Boolean,
    restoreRequest: Long,
) {
    LaunchedEffect(window, windowVisible, windowMinimized, restoreRequest) {
        if (restoreRequest > 0L && windowVisible && !windowMinimized) {
            bringWindowToFront(window)
        }
    }
}

private fun bringWindowToFront(window: Window) {
    runCatching {
        if (Desktop.isDesktopSupported()) {
            val desktop = Desktop.getDesktop()
            if (desktop.isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) {
                desktop.requestForeground(true)
            }
        }
    }
    window.toFront()
    window.requestFocus()
}

@Composable
private fun WindowPlatformEffects(window: Window) {
    LaunchedEffect(Unit) {
        window.minimumSize = Dimension(MIN_WINDOW_SIZE.width.value.toInt(), MIN_WINDOW_SIZE.height.value.toInt())
    }
    if (AutoStart.isWindows) {
        DisposableEffect(window) {
            WindowsHello.windowHandleProvider = { windowPointer(window) }
            onDispose { WindowsHello.windowHandleProvider = { null } }
        }
    }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        DesktopTray.windowFocused.value = focused
        if (focused) {
            PassphraseLock.recordActivity()
            if (LinuxSystemTheme.isLinux()) {
                withContext(Dispatchers.IO) { LinuxSystemTheme.refreshNow() }
            }
        }
    }
}

private fun windowPointer(window: Window): Pointer? = runCatching {
    if (SwingUtilities.isEventDispatchThread()) {
        if (window.isDisplayable) Native.getWindowPointer(window) else null
    } else {
        val ref = AtomicReference<Pointer?>(null)
        SwingUtilities.invokeAndWait {
            if (window.isDisplayable) ref.set(Native.getWindowPointer(window))
        }
        ref.get()
    }
}.getOrNull()

private fun answerFromNotification(request: PendingBunkerRequest, approve: Boolean) {
    if (AmberDesktop.engine.pending.value.none { it.isSameEntry(request) }) return
    if (approve) RequestChoices.approve(request) else RequestChoices.reject(request)
}
