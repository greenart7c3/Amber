package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.greenart7c3.nostrsigner.commonsui.AmberIcons
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.account
import com.greenart7c3.nostrsigner.commonsui.applications
import com.greenart7c3.nostrsigner.commonsui.d_add_an_account
import com.greenart7c3.nostrsigner.commonsui.d_route_applications_sub
import com.greenart7c3.nostrsigner.commonsui.d_route_incoming_sub
import com.greenart7c3.nostrsigner.commonsui.d_route_incoming_title
import com.greenart7c3.nostrsigner.commonsui.d_route_relays_sub
import com.greenart7c3.nostrsigner.commonsui.d_route_settings_sub
import com.greenart7c3.nostrsigner.commonsui.d_switch_account
import com.greenart7c3.nostrsigner.commonsui.d_tagline
import com.greenart7c3.nostrsigner.commonsui.failed_to_send_event
import com.greenart7c3.nostrsigner.commonsui.relays
import com.greenart7c3.nostrsigner.commonsui.settings
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.BuildVariant
import com.greenart7c3.nostrsigner.desktop.core.CrashReporter
import com.greenart7c3.nostrsigner.desktop.core.DesktopAccount
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.UriLaunch
import com.greenart7c3.nostrsigner.desktop.core.addNostrConnect
import com.greenart7c3.nostrsigner.desktop.core.toShortenHex
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

sealed class Route(val title: StringResource, val subtitle: StringResource, val icon: ImageVector) {
    data object IncomingRequest : Route(Res.string.d_route_incoming_title, Res.string.d_route_incoming_sub, Icons.Default.Notifications)
    data object Applications : Route(Res.string.applications, Res.string.d_route_applications_sub, AmberIcons.Filled.Apps)
    data object Relays : Route(Res.string.relays, Res.string.d_route_relays_sub, AmberIcons.Filled.CellTower)
    data object Settings : Route(Res.string.settings, Res.string.d_route_settings_sub, Icons.Default.Settings)
}

val sidebarRoutes = listOf(Route.IncomingRequest, Route.Applications, Route.Relays, Route.Settings)

@Composable
fun App(modifier: Modifier = Modifier) {
    val loading by Session.loading.collectAsState()
    val account by Session.account.collectAsState()
    val addingAccount by Session.addingAccount.collectAsState()
    val pending by AmberDesktop.engine.pending.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    val currentRoute by UiState.currentRoute.collectAsState()
    val selectedApplication by UiState.selectedApplication.collectAsState()

    LaunchedEffect(Unit) {
        Toaster.messages.collect { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        AmberDesktop.engine.failedReplies.collect { Toaster.toast(getString(Res.string.failed_to_send_event)) }
    }

    LaunchedEffect(pending.size) {
        if (pending.isNotEmpty()) {
            UiState.navigate(Route.IncomingRequest)
        }
    }

    val acc = account
    val lockStatus by PassphraseLock.state.collectAsState()
    val accountLoaded by Session.ready.collectAsState()
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        MeasuredLayout(Modifier.fillMaxSize()) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = amberAccentColor())
                }

                lockStatus == PassphraseLock.Status.LOCKED -> UnlockScreen()

                lockStatus == PassphraseLock.Status.DISABLED -> PassphraseSetupScreen()

                !accountLoaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = amberAccentColor())
                }

                acc == null || addingAccount -> LoginScreen(
                    hasAccounts = acc != null,
                    snackbarHostState = snackbarHostState,
                )

                else -> SignedInApp(acc, snackbarHostState, currentRoute, selectedApplication, pending.size)
            }
        }
    }
}

private val COMPACT_HEIGHT_THRESHOLD = 460.dp

internal fun isCompactHeight(windowHeight: Dp): Boolean = windowHeight < COMPACT_HEIGHT_THRESHOLD

internal fun nextRouteForSwipe(currentRoute: Route, delta: Int): Route? {
    val index = sidebarRoutes.indexOf(currentRoute)
    if (index < 0) return null
    return sidebarRoutes.getOrNull(index + delta)
}

private data class MainContentParams(
    val account: DesktopAccount,
    val currentRoute: Route,
    val selectedApplication: String?,
    val pendingCount: Int,
)

@Composable
private fun SignedInApp(
    acc: DesktopAccount,
    snackbarHostState: SnackbarHostState,
    currentRoute: Route,
    selectedApplication: String?,
    pendingCount: Int,
) {
    val nostrConnectUriHeldUntilUnlock by UriLaunch.pending.collectAsState()
    LaunchedEffect(nostrConnectUriHeldUntilUnlock, acc) {
        val uri = nostrConnectUriHeldUntilUnlock ?: return@LaunchedEffect
        UriLaunch.pending.value = null
        val error = AmberDesktop.engine.addNostrConnect(uri, acc)
        if (error != null) {
            Toaster.toast(error)
        }
    }

    val crashReport by CrashReporter.pending.collectAsState()
    crashReport?.let { CrashReportDialog(it, acc) }

    val onSelect: (Route) -> Unit = { UiState.navigate(it) }
    val mainContent = remember {
        movableContentOf<MainContentParams, Modifier> { params, contentModifier ->
            MainContent(
                account = params.account,
                currentRoute = params.currentRoute,
                selectedApp = params.selectedApplication,
                pendingCount = params.pendingCount,
                modifier = contentModifier,
            )
        }
    }
    val contentParams = MainContentParams(acc, currentRoute, selectedApplication, pendingCount)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val layoutWidth = LocalLayoutWidth.current
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (layoutWidth == LayoutWidth.COMPACT) {
                Column(Modifier.fillMaxSize()) {
                    if (selectedApplication == null) {
                        CompactTopBar(acc, currentRoute)
                        HorizontalDivider()
                    }
                    mainContent(contentParams, Modifier.weight(1f))
                    if (selectedApplication == null) {
                        BottomNavigation(currentRoute, pendingCount, onSelect)
                    }
                }
            } else {
                Row(Modifier.fillMaxSize()) {
                    if (layoutWidth == LayoutWidth.EXPANDED) {
                        Sidebar(acc, currentRoute, pendingCount, onSelect)
                    } else {
                        NavigationRail(acc, currentRoute, pendingCount, onSelect)
                    }
                    VerticalDivider()
                    mainContent(contentParams, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MainContent(
    account: DesktopAccount,
    currentRoute: Route,
    selectedApp: String?,
    pendingCount: Int,
    modifier: Modifier = Modifier,
) {
    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT
    val tightIncoming = compact && selectedApp == null && currentRoute == Route.IncomingRequest
    val verticalPadding = when {
        tightIncoming && pendingCount > 0 -> 6.dp
        compact -> 8.dp
        else -> 20.dp
    }
    Column(
        modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.background)
            .touchHorizontalSwipe(
                enabled = compact,
                onSwipeLeft = {
                    if (selectedApp == null) {
                        nextRouteForSwipe(currentRoute, 1)?.let(UiState::navigate)
                    }
                },
                onSwipeRight = {
                    if (selectedApp != null) {
                        UiState.selectedApplication.value = null
                    } else {
                        nextRouteForSwipe(currentRoute, -1)?.let(UiState::navigate)
                    }
                },
            )
            .padding(horizontal = if (compact) 12.dp else 28.dp, vertical = verticalPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val maxContentWidth = if (selectedApp == null && currentRoute == Route.IncomingRequest) 1220.dp else 880.dp
        Column(Modifier.widthIn(max = maxContentWidth).fillMaxWidth()) {
            if (selectedApp == null && !compact) {
                RoutePageHeader(currentRoute)
            }
            RouteBody(account, currentRoute, selectedApp)
        }
    }
}

@Composable
private fun RoutePageHeader(
    currentRoute: Route,
) {
    Column {
        Text(
            stringResource(currentRoute.title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            stringResource(currentRoute.subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun RouteBody(
    account: DesktopAccount,
    currentRoute: Route,
    selectedApp: String?,
) {
    val scope = rememberCoroutineScope()
    if (selectedApp != null) {
        ApplicationDetailScreen(
            account = account,
            appKey = selectedApp,
            onBack = { UiState.selectedApplication.value = null },
        )
        return
    }
    when (currentRoute) {
        Route.IncomingRequest -> IncomingRequestsScreen()
        Route.Applications -> ApplicationsScreen(
            account = account,
            onOpenApplication = { UiState.selectedApplication.value = it },
        )

        Route.Relays -> RelaysScreen(
            onOpenOwner = { owner ->
                scope.launch {
                    if (owner.accountNpub != account.npub) {
                        Session.switchTo(owner.accountNpub)
                    }
                    UiState.currentRoute.value = Route.Applications
                    UiState.selectedApplication.value = owner.appKey
                }
            },
        )
        Route.Settings -> SettingsScreen(account = account)
    }
}

@Composable
private fun CompactTopBar(
    account: DesktopAccount,
    currentRoute: Route,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(currentRoute.title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp).weight(1f),
        )
        RelayStatusWidget()
        Spacer(Modifier.width(4.dp))
        AccountSwitcher(account, avatarOnly = true)
    }
}

@Composable
private fun BottomNavigation(
    currentRoute: Route,
    pendingCount: Int,
    onSelect: (Route) -> Unit,
) {
    val compactHeight = isCompactHeight(LocalWindowContentSize.current.height)
    val navModifier = if (compactHeight) Modifier.height(56.dp) else Modifier
    NavigationBar(
        modifier = navModifier,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        sidebarRoutes.forEach { route ->
            val title = stringResource(route.title)
            NavigationBarItem(
                selected = route == currentRoute,
                onClick = { onSelect(route) },
                icon = { RouteIcon(route, title, if (route == Route.IncomingRequest) pendingCount else 0) },
                label = if (compactHeight) {
                    null
                } else {
                    {
                        Text(
                            title,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NavigationRail(
    account: DesktopAccount,
    currentRoute: Route,
    pendingCount: Int,
    onSelect: (Route) -> Unit,
) {
    Column(
        Modifier
            .width(80.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 8.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RelayStatusWidget()
        Spacer(Modifier.height(16.dp))

        sidebarRoutes.forEachIndexed { index, route ->
            val title = stringResource(route.title)
            val selected = route == currentRoute
            TooltipArea(
                tooltip = {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    ) {
                        Text(
                            "$title  ${shortcutLabel("${index + 1}")}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                },
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                    modifier = Modifier.size(width = 56.dp, height = 48.dp),
                ) {
                    Box(Modifier.clickable { onSelect(route) }, contentAlignment = Alignment.Center) {
                        RouteIcon(route, title, if (route == Route.IncomingRequest) pendingCount else 0)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        Spacer(Modifier.weight(1f))
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        AccountSwitcher(account, avatarOnly = true)
    }
}

@Composable
private fun RouteIcon(
    route: Route,
    title: String,
    badgeCount: Int,
) {
    BadgedBox(badge = { if (badgeCount > 0) Badge { Text("$badgeCount") } }) {
        Icon(route.icon, title, Modifier.size(20.dp))
    }
}

@Composable
private fun Sidebar(
    account: DesktopAccount,
    currentRoute: Route,
    pendingCount: Int,
    onSelect: (Route) -> Unit,
) {
    Column(
        Modifier
            .width(240.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 12.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                BuildVariant.appName,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp).weight(1f),
            )
            RelayStatusWidget()
        }
        Text(
            stringResource(Res.string.d_tagline),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Spacer(Modifier.height(20.dp))

        sidebarRoutes.forEachIndexed { index, route ->
            SidebarItem(
                route = route,
                selected = route == currentRoute,
                badgeCount = if (route == Route.IncomingRequest) pendingCount else 0,
                shortcut = shortcutLabel("${index + 1}"),
                onClick = { onSelect(route) },
            )
            Spacer(Modifier.height(2.dp))
        }

        Spacer(Modifier.weight(1f))
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        AccountSwitcher(account)
    }
}

@Composable
private fun SidebarItem(
    route: Route,
    selected: Boolean,
    badgeCount: Int,
    shortcut: String,
    onClick: () -> Unit,
) {
    val title = stringResource(route.title)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(route.icon, title, Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            if (badgeCount > 0) {
                Badge { Text("$badgeCount") }
            } else {
                Text(
                    shortcut,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun AccountSwitcher(
    account: DesktopAccount,
    avatarOnly: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }

    Box {
        if (avatarOnly) {
            AccountAvatarChip(account, onClick = { expanded = true })
        } else {
            AccountRowChip(account, onClick = { expanded = true })
        }
        AccountMenu(
            account = account,
            expanded = expanded,
            onDismiss = { expanded = false },
        )
    }
}

@Composable
private fun AccountAvatarChip(
    account: DesktopAccount,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        AccountAvatar(account.npub)
    }
}

@Composable
private fun AccountRowChip(
    account: DesktopAccount,
    onClick: () -> Unit,
) {
    val name by account.name.collectAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AccountAvatar(account.npub)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name.ifBlank { stringResource(Res.string.account) },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                account.npub.toShortenHex(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(AmberIcons.Filled.UnfoldMore, stringResource(Res.string.d_switch_account), Modifier.size(18.dp))
    }
}

@Composable
private fun AccountMenu(
    account: DesktopAccount,
    expanded: Boolean,
    onDismiss: () -> Unit,
) {
    val accounts by AccountsStore.accounts.collectAsState()
    val scope = rememberCoroutineScope()
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        accounts.forEach { record ->
            DropdownMenuItem(
                leadingIcon = { AccountAvatar(record.npub, size = 24.dp) },
                text = {
                    Text(
                        (record.name.ifBlank { record.npub.toShortenHex() }) +
                            if (record.npub == account.npub) "  ✓" else "",
                    )
                },
                onClick = {
                    onDismiss()
                    if (record.npub != account.npub) {
                        scope.launch { Session.switchTo(record.npub) }
                    }
                },
            )
        }
        HorizontalDivider()
        DropdownMenuItem(
            text = { Text(stringResource(Res.string.d_add_an_account)) },
            leadingIcon = { Icon(Icons.Default.Add, null, Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                Session.addingAccount.value = true
            },
        )
    }
}
