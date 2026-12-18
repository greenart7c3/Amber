package com.greenart7c3.nostrsigner.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Feedback
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.greenart7c3.nostrsigner.BuildConfig
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.always
import com.greenart7c3.nostrsigner.commonsui.amber_github_uri
import com.greenart7c3.nostrsigner.commonsui.app_icon
import com.greenart7c3.nostrsigner.commonsui.applications_backup
import com.greenart7c3.nostrsigner.commonsui.applications_backup_subtitle
import com.greenart7c3.nostrsigner.commonsui.auth_whitelist
import com.greenart7c3.nostrsigner.commonsui.auth_whitelist_subtitle
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications_subtitle
import com.greenart7c3.nostrsigner.commonsui.backup_keys
import com.greenart7c3.nostrsigner.commonsui.backup_keys_subtitle
import com.greenart7c3.nostrsigner.commonsui.clear_logs_and_activity
import com.greenart7c3.nostrsigner.commonsui.connect_via_tor_short
import com.greenart7c3.nostrsigner.commonsui.database_size_mb
import com.greenart7c3.nostrsigner.commonsui.disable_kill_switch
import com.greenart7c3.nostrsigner.commonsui.disconnect_builtin_tor
import com.greenart7c3.nostrsigner.commonsui.disconnect_from_your_orbot_setup
import com.greenart7c3.nostrsigner.commonsui.do_you_really_want_to_disable_tor_text
import com.greenart7c3.nostrsigner.commonsui.do_you_really_want_to_disable_tor_title
import com.greenart7c3.nostrsigner.commonsui.enable_kill_switch
import com.greenart7c3.nostrsigner.commonsui.every_time
import com.greenart7c3.nostrsigner.commonsui.five_minutes
import com.greenart7c3.nostrsigner.commonsui.five_minutes_short
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.give_us_feedback
import com.greenart7c3.nostrsigner.commonsui.give_us_feedback_subtitle
import com.greenart7c3.nostrsigner.commonsui.kill_switch_settings_subtitle
import com.greenart7c3.nostrsigner.commonsui.language
import com.greenart7c3.nostrsigner.commonsui.language_subtitle
import com.greenart7c3.nostrsigner.commonsui.logs
import com.greenart7c3.nostrsigner.commonsui.logs_subtitle
import com.greenart7c3.nostrsigner.commonsui.never
import com.greenart7c3.nostrsigner.commonsui.no
import com.greenart7c3.nostrsigner.commonsui.one_day
import com.greenart7c3.nostrsigner.commonsui.one_day_short
import com.greenart7c3.nostrsigner.commonsui.one_hour
import com.greenart7c3.nostrsigner.commonsui.one_hour_short
import com.greenart7c3.nostrsigner.commonsui.one_minute
import com.greenart7c3.nostrsigner.commonsui.one_minute_short
import com.greenart7c3.nostrsigner.commonsui.one_week
import com.greenart7c3.nostrsigner.commonsui.one_week_short
import com.greenart7c3.nostrsigner.commonsui.relays
import com.greenart7c3.nostrsigner.commonsui.relays_subtitle
import com.greenart7c3.nostrsigner.commonsui.security
import com.greenart7c3.nostrsigner.commonsui.security_subtitle
import com.greenart7c3.nostrsigner.commonsui.service_settings
import com.greenart7c3.nostrsigner.commonsui.service_settings_subtitle
import com.greenart7c3.nostrsigner.commonsui.settings_section_account
import com.greenart7c3.nostrsigner.commonsui.settings_section_general
import com.greenart7c3.nostrsigner.commonsui.settings_section_help
import com.greenart7c3.nostrsigner.commonsui.settings_section_network
import com.greenart7c3.nostrsigner.commonsui.settings_section_service
import com.greenart7c3.nostrsigner.commonsui.sign_policy
import com.greenart7c3.nostrsigner.commonsui.sign_policy_subtitle
import com.greenart7c3.nostrsigner.commonsui.source_code
import com.greenart7c3.nostrsigner.commonsui.support_development
import com.greenart7c3.nostrsigner.commonsui.support_development_uri
import com.greenart7c3.nostrsigner.commonsui.ten_minutes
import com.greenart7c3.nostrsigner.commonsui.ten_minutes_short
import com.greenart7c3.nostrsigner.commonsui.theme
import com.greenart7c3.nostrsigner.commonsui.tor_subtitle
import com.greenart7c3.nostrsigner.commonsui.update_available
import com.greenart7c3.nostrsigner.commonsui.update_settings
import com.greenart7c3.nostrsigner.commonsui.update_settings_subtitle
import com.greenart7c3.nostrsigner.commonsui.yes
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.models.ThemeMode
import com.greenart7c3.nostrsigner.models.TorMode
import com.greenart7c3.nostrsigner.ui.components.AmberButton
import com.greenart7c3.nostrsigner.ui.components.SpinnerSelectionDialog
import com.greenart7c3.nostrsigner.ui.components.TextSpinner
import com.greenart7c3.nostrsigner.ui.components.TitleExplainer
import com.greenart7c3.nostrsigner.ui.navigation.Route
import com.greenart7c3.nostrsigner.ui.theme.AmberPreview
import com.greenart7c3.nostrsigner.ui.theme.PreviewsLightDark
import com.greenart7c3.nostrsigner.ui.theme.amoledBorder
import com.greenart7c3.nostrsigner.ui.theme.outlineIfAny
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun SettingsScreen(
    account: Account,
    onNav: (String) -> Unit,
    modifier: Modifier = Modifier,
    settingsViewModel: SettingsViewModel = viewModel(
        key = "settings-${account.npub}",
        factory = SettingsViewModel.factory(
            appContext = LocalContext.current.applicationContext,
            settingsStore = LocalSettingsStore.current,
            accountRepository = LocalAccountRepository.current,
            relayClient = LocalRelayClient.current,
            appScope = LocalAppScope.current,
            npub = account.npub,
            themeMode = LocalSettingsStore.current.themeMode,
            updater = LocalZapstoreUpdater.current,
        ),
    ),
) {
    LaunchedEffect(settingsViewModel) { settingsViewModel.refresh() }
    val state by settingsViewModel.state.collectAsStateWithLifecycle()
    SettingsContent(
        state = state,
        onNav = onNav,
        onClearOldEntries = settingsViewModel::clearOldEntries,
        onDisableTor = settingsViewModel::disableTor,
        onThemeMode = settingsViewModel::setThemeMode,
        onToggleKillSwitch = settingsViewModel::toggleKillSwitch,
        modifier = modifier,
    )
}

@Composable
private fun SettingsContent(
    state: SettingsUiState,
    onNav: (String) -> Unit,
    onClearOldEntries: () -> Unit,
    onDisableTor: () -> Unit,
    onThemeMode: (ThemeMode) -> Unit,
    onToggleKillSwitch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var disconnectTorDialog by remember { mutableStateOf(false) }
    var themeDialog by remember { mutableStateOf(false) }

    if (themeDialog) {
        SpinnerSelectionDialog(
            title = stringResource(Res.string.theme),
            options = ThemeMode.entries.map { TitleExplainer(stringResource(it.resourceId)) }.toImmutableList(),
            onDismiss = { themeDialog = false },
            onSelect = { index ->
                themeDialog = false
                onThemeMode(ThemeMode.entries[index])
            },
        )
    }

    if (disconnectTorDialog) {
        DisableTorDialog(
            onConfirm = {
                disconnectTorDialog = false
                onDisableTor()
            },
            onDismiss = { disconnectTorDialog = false },
        )
    }

    if (state.isLoading) {
        CenterCircularProgressIndicator(modifier, state.status)
        return
    }

    Column(modifier) {
        AccountSection(onNav)
        if (!BuildFlavorChecker.isOfflineFlavor()) {
            NetworkSection(
                state = state,
                onNav = onNav,
                onTorClick = {
                    if (state.torMode != TorMode.DISABLED) disconnectTorDialog = true else onNav(Route.TorSettings.route)
                },
                onToggleKillSwitch = onToggleKillSwitch,
            )
            ServiceSection(onNav)
        }
        GeneralSection(
            themeMode = state.themeMode,
            appIcon = state.appIcon,
            onNav = onNav,
            onThemeClick = { themeDialog = true },
        )
        HelpSection(state = state, onNav = onNav)
        Spacer(modifier = Modifier.weight(1f))
        DatabaseFooter(databaseSizeMb = state.databaseSizeMb, onClearOldEntries = onClearOldEntries)
        VersionFooter()
    }
}

@Composable
private fun AccountSection(onNav: (String) -> Unit, modifier: Modifier = Modifier) {
    SettingsSection(title = stringResource(Res.string.settings_section_account), modifier = modifier) {
        SettingsItem(
            title = stringResource(Res.string.security),
            subtitle = stringResource(Res.string.security_subtitle),
            painter = rememberVectorPainter(Icons.Default.Security),
            onClick = { onNav(Route.Security.route) },
        )
        SettingsDivider()
        SettingsItem(
            title = stringResource(Res.string.backup_keys),
            subtitle = stringResource(Res.string.backup_keys_subtitle),
            painter = rememberVectorPainter(Icons.Default.Key),
            onClick = { onNav(Route.AccountBackup.route) },
        )
        SettingsDivider()
        SettingsItem(
            title = stringResource(Res.string.sign_policy),
            subtitle = stringResource(Res.string.sign_policy_subtitle),
            painter = rememberVectorPainter(Icons.Default.Draw),
            onClick = { onNav(Route.SignPolicy.route) },
        )
    }
}

@Composable
private fun NetworkSection(
    state: SettingsUiState,
    onNav: (String) -> Unit,
    onTorClick: () -> Unit,
    onToggleKillSwitch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSection(title = stringResource(Res.string.settings_section_network), modifier = modifier) {
        SettingsItem(
            title = when (state.torMode) {
                TorMode.BUILTIN -> stringResource(Res.string.disconnect_builtin_tor)
                TorMode.ORBOT -> stringResource(Res.string.disconnect_from_your_orbot_setup)
                TorMode.DISABLED -> stringResource(Res.string.connect_via_tor_short)
            },
            subtitle = stringResource(Res.string.tor_subtitle),
            painter = painterResource(R.drawable.ic_tor),
            onLongClick = { onNav(Route.TorSettings.route) },
            onClick = onTorClick,
        )
        SettingsDivider()
        SettingsItem(
            title = stringResource(Res.string.relays),
            subtitle = stringResource(Res.string.relays_subtitle),
            painter = painterResource(R.drawable.relays),
            onClick = { onNav(Route.RelaysScreen.route) },
        )
        SettingsDivider()
        val killSwitchColor = if (state.killSwitch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground
        SettingsItem(
            title = stringResource(if (state.killSwitch) Res.string.disable_kill_switch else Res.string.enable_kill_switch),
            subtitle = stringResource(Res.string.kill_switch_settings_subtitle),
            painter = rememberVectorPainter(Icons.Default.Block),
            iconTint = killSwitchColor,
            titleColor = killSwitchColor,
            onClick = onToggleKillSwitch,
        )
    }
}

@Composable
private fun ServiceSection(onNav: (String) -> Unit, modifier: Modifier = Modifier) {
    SettingsSection(title = stringResource(Res.string.settings_section_service), modifier = modifier) {
        SettingsItem(
            title = stringResource(Res.string.service_settings),
            subtitle = stringResource(Res.string.service_settings_subtitle),
            painter = rememberVectorPainter(Icons.Default.PowerSettingsNew),
            onClick = { onNav(Route.ServiceSettings.route) },
        )
        SettingsDivider()
        SettingsItem(
            title = stringResource(Res.string.applications_backup),
            subtitle = stringResource(Res.string.applications_backup_subtitle),
            painter = rememberVectorPainter(Icons.Default.CloudUpload),
            onClick = { onNav(Route.ApplicationsBackup.route) },
        )
    }
}

@Composable
private fun GeneralSection(
    themeMode: ThemeMode,
    appIcon: AppIconSelection,
    onNav: (String) -> Unit,
    onThemeClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSection(title = stringResource(Res.string.settings_section_general), modifier = modifier) {
        SettingsItem(
            title = stringResource(Res.string.theme),
            subtitle = stringResource(themeMode.resourceId),
            painter = rememberVectorPainter(Icons.Default.Palette),
            onClick = onThemeClick,
        )
        SettingsDivider()
        SettingsItem(
            title = stringResource(Res.string.app_icon),
            subtitle = "${stringResource(appIcon.style.labelRes)} · ${stringResource(appIcon.color.labelRes)}",
            painter = rememberVectorPainter(Icons.Default.Apps),
            onClick = { onNav(Route.AppIcon.route) },
        )
        SettingsDivider()
        SettingsItem(
            title = stringResource(Res.string.language),
            subtitle = stringResource(Res.string.language_subtitle),
            painter = rememberVectorPainter(Icons.Default.Language),
            onClick = { onNav(Route.Language.route) },
        )
        SettingsDivider()
        SettingsItem(
            title = stringResource(Res.string.auth_whitelist),
            subtitle = stringResource(Res.string.auth_whitelist_subtitle),
            painter = rememberVectorPainter(Icons.Default.VerifiedUser),
            onClick = { onNav(Route.AuthWhitelist.route) },
        )
        SettingsDivider()
        SettingsItem(
            title = stringResource(Res.string.auto_sign_notifications),
            subtitle = stringResource(Res.string.auto_sign_notifications_subtitle),
            painter = rememberVectorPainter(Icons.Default.Notifications),
            onClick = { onNav(Route.AutoSignNotifications.route) },
        )
        SettingsDivider()
        SettingsItem(
            title = stringResource(Res.string.logs),
            subtitle = stringResource(Res.string.logs_subtitle),
            painter = rememberVectorPainter(Icons.AutoMirrored.Filled.Article),
            onClick = { onNav(Route.Logs.route) },
        )
    }
}

@Composable
private fun HelpSection(state: SettingsUiState, onNav: (String) -> Unit, modifier: Modifier = Modifier) {
    SettingsSection(title = stringResource(Res.string.settings_section_help), modifier = modifier) {
        SettingsItem(
            title = stringResource(Res.string.give_us_feedback),
            subtitle = stringResource(Res.string.give_us_feedback_subtitle),
            painter = rememberVectorPainter(Icons.Default.Feedback),
            onClick = { onNav(Route.Feedback.route) },
        )
        if (state.canUpdate) {
            val version = state.availableVersion
            val updateColor = if (version != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
            SettingsDivider()
            SettingsItem(
                title = if (version != null) stringResource(Res.string.update_available, version) else stringResource(Res.string.update_settings),
                subtitle = stringResource(Res.string.update_settings_subtitle),
                painter = rememberVectorPainter(Icons.Default.SystemUpdate),
                iconTint = updateColor,
                titleColor = updateColor,
                onClick = { onNav(Route.UpdateSettings.route) },
            )
        }
    }
}

@Composable
private fun DatabaseFooter(databaseSizeMb: String, onClearOldEntries: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(Res.string.database_size_mb, databaseSizeMb), color = Color.Gray)
        AmberButton(
            modifier = Modifier.fillMaxWidth(),
            text = stringResource(Res.string.clear_logs_and_activity),
            onClick = onClearOldEntries,
        )
    }
}

@Composable
private fun VersionFooter(modifier: Modifier = Modifier) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val linkStyles = TextLinkStyles(style = SpanStyle(color = primaryColor, textDecoration = TextDecoration.Underline))
    Text(
        buildAnnotatedString {
            withStyle(style = ParagraphStyle(textAlign = TextAlign.Center)) {
                append("v${BuildConfig.VERSION_NAME}-${BuildConfig.FLAVOR}\n\n")
                withLink(LinkAnnotation.Url(getStringBlocking(Res.string.amber_github_uri), styles = linkStyles)) {
                    append("${getStringBlocking(Res.string.source_code)}\n\n")
                }
                withLink(LinkAnnotation.Url(getStringBlocking(Res.string.support_development_uri), styles = linkStyles)) {
                    append(getStringBlocking(Res.string.support_development))
                }
            }
            toAnnotatedString()
        },
        fontSize = 18.sp,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
    )
}

@Composable
private fun DisableTorDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        modifier = Modifier.outlineIfAny(amoledBorder(), AlertDialogDefaults.shape),
        title = { Text(text = stringResource(Res.string.do_you_really_want_to_disable_tor_title)) },
        text = { Text(text = stringResource(Res.string.do_you_really_want_to_disable_tor_text)) },
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(text = stringResource(Res.string.yes))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(Res.string.no))
            }
        },
    )
}

@PreviewsLightDark
@Composable
internal fun SettingsContentPreview() {
    AmberPreview {
        SettingsContent(
            state = SettingsUiState(torMode = TorMode.BUILTIN, isLoading = false, databaseSizeMb = "1.234", canUpdate = true, availableVersion = "7.0.0"),
            onNav = {},
            onClearOldEntries = {},
            onDisableTor = {},
            onThemeMode = {},
            onToggleKillSwitch = {},
        )
    }
}

@Composable
fun SettingsRow(
    name: StringResource,
    description: StringResource?,
    selectedItems: ImmutableList<TitleExplainer>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.weight(2.0f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = stringResource(name),
                maxLines = maxLines,
                overflow = overflow,
            )
            description?.let {
                Text(
                    text = stringResource(description),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        TextSpinner(
            label = "",
            placeholder = selectedItems[selectedIndex].title,
            options = selectedItems,
            onSelect = onSelect,
            modifier = Modifier
                .windowInsetsPadding(WindowInsets(0.dp, 0.dp, 0.dp, 0.dp))
                .weight(1f),
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp, bottom = 6.dp),
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            ),
            border = amoledBorder(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                content = content,
            )
        }
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 70.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
    )
}

@Composable
private fun SettingsItem(
    title: String,
    painter: Painter,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    iconTint: Color = MaterialTheme.colorScheme.onBackground,
    titleColor: Color = MaterialTheme.colorScheme.onBackground,
    onLongClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconTint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painter,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = iconTint,
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                fontSize = 16.sp,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            subtitle?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = Color.Gray,
        )
    }
}

enum class RememberType(val screenCode: Int, val resourceId: StringResource, val shortResourceId: StringResource) {
    NEVER(0, Res.string.never, Res.string.never),
    ONE_MINUTE(1, Res.string.one_minute, Res.string.one_minute_short),
    FIVE_MINUTES(2, Res.string.five_minutes, Res.string.five_minutes_short),
    TEN_MINUTES(3, Res.string.ten_minutes, Res.string.ten_minutes_short),
    ALWAYS(4, Res.string.always, Res.string.always),
    ONE_HOUR(5, Res.string.one_hour, Res.string.one_hour_short),
    ONE_DAY(6, Res.string.one_day, Res.string.one_day_short),
    ONE_WEEK(7, Res.string.one_week, Res.string.one_week_short),
}

val rememberTypeDisplayOrder: List<RememberType> = listOf(
    RememberType.NEVER,
    RememberType.FIVE_MINUTES,
    RememberType.TEN_MINUTES,
    RememberType.ONE_HOUR,
    RememberType.ONE_DAY,
    RememberType.ONE_WEEK,
    RememberType.ALWAYS,
)

fun parseRememberType(screenCode: Int): RememberType = when (screenCode) {
    RememberType.NEVER.screenCode -> RememberType.NEVER
    RememberType.ONE_MINUTE.screenCode -> RememberType.ONE_MINUTE
    RememberType.FIVE_MINUTES.screenCode -> RememberType.FIVE_MINUTES
    RememberType.TEN_MINUTES.screenCode -> RememberType.TEN_MINUTES
    RememberType.ONE_HOUR.screenCode -> RememberType.ONE_HOUR
    RememberType.ONE_DAY.screenCode -> RememberType.ONE_DAY
    RememberType.ONE_WEEK.screenCode -> RememberType.ONE_WEEK
    RememberType.ALWAYS.screenCode -> RememberType.ALWAYS
    else -> RememberType.NEVER
}

enum class DeleteAfterType(val screenCode: Int, val resourceId: StringResource) {
    NEVER(0, Res.string.never),
    FIVE_MINUTES(1, Res.string.five_minutes),
    TEN_MINUTES(2, Res.string.ten_minutes),
    ONE_HOUR(3, Res.string.one_hour),
    ONE_DAY(4, Res.string.one_day),
    ONE_WEEK(5, Res.string.one_week),
}

fun parseDeleteAfterType(screenCode: Int): DeleteAfterType = when (screenCode) {
    DeleteAfterType.FIVE_MINUTES.screenCode -> DeleteAfterType.FIVE_MINUTES
    DeleteAfterType.TEN_MINUTES.screenCode -> DeleteAfterType.TEN_MINUTES
    DeleteAfterType.ONE_HOUR.screenCode -> DeleteAfterType.ONE_HOUR
    DeleteAfterType.ONE_DAY.screenCode -> DeleteAfterType.ONE_DAY
    DeleteAfterType.ONE_WEEK.screenCode -> DeleteAfterType.ONE_WEEK
    else -> DeleteAfterType.NEVER
}

fun deleteAfterToSeconds(deleteAfterType: DeleteAfterType): Long {
    val now = System.currentTimeMillis() / 1000
    return when (deleteAfterType) {
        DeleteAfterType.FIVE_MINUTES -> now + 300
        DeleteAfterType.TEN_MINUTES -> now + 600
        DeleteAfterType.ONE_HOUR -> now + 3600
        DeleteAfterType.ONE_DAY -> now + 86400
        DeleteAfterType.ONE_WEEK -> now + 604800
        else -> 0
    }
}

enum class BiometricsTimeType(val screenCode: Int, val resourceId: StringResource) {
    EVERY_TIME(0, Res.string.every_time),
    ONE_MINUTE(1, Res.string.one_minute),
    FIVE_MINUTES(2, Res.string.five_minutes),
    TEN_MINUTES(3, Res.string.ten_minutes),
}

fun parseBiometricsTimeType(screenCode: Int): BiometricsTimeType = when (screenCode) {
    BiometricsTimeType.ONE_MINUTE.screenCode -> BiometricsTimeType.ONE_MINUTE
    BiometricsTimeType.FIVE_MINUTES.screenCode -> BiometricsTimeType.FIVE_MINUTES
    BiometricsTimeType.TEN_MINUTES.screenCode -> BiometricsTimeType.TEN_MINUTES
    else -> {
        BiometricsTimeType.EVERY_TIME
    }
}
