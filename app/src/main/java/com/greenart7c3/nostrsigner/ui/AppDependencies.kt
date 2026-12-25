package com.greenart7c3.nostrsigner.ui

import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.PendingReports
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.service.AppLockManager
import com.greenart7c3.nostrsigner.service.BunkerResponder
import com.greenart7c3.nostrsigner.service.EphemeralPayloadStore
import com.greenart7c3.nostrsigner.service.LocalBunkerRelayServer
import com.greenart7c3.nostrsigner.service.NotificationSubscription
import com.greenart7c3.nostrsigner.service.ProfileSubscription
import com.greenart7c3.nostrsigner.service.ZapstoreUpdater
import kotlinx.coroutines.CoroutineScope

val LocalSettingsStore = staticCompositionLocalOf<SettingsStore> { error("No SettingsStore provided") }
val LocalAccountRepository = staticCompositionLocalOf<AccountRepository> { error("No AccountRepository provided") }
val LocalRelayClient = staticCompositionLocalOf<RelayClient> { error("No RelayClient provided") }
val LocalBunkerResponder = staticCompositionLocalOf<BunkerResponder> { error("No BunkerResponder provided") }
val LocalBunkerRelay = staticCompositionLocalOf<LocalBunkerRelayServer> { error("No LocalBunkerRelayServer provided") }
val LocalNotificationSubscription = staticCompositionLocalOf<NotificationSubscription> { error("No NotificationSubscription provided") }
val LocalProfileSubscription = staticCompositionLocalOf<ProfileSubscription> { error("No ProfileSubscription provided") }
val LocalPendingReports = staticCompositionLocalOf<PendingReports> { error("No PendingReports provided") }
val LocalZapstoreUpdater = staticCompositionLocalOf<ZapstoreUpdater?> { null }
val LocalAppScope = staticCompositionLocalOf<CoroutineScope> { error("No app scope provided") }
val LocalPayloadStore = staticCompositionLocalOf<EphemeralPayloadStore> { error("No PayloadStore provided") }
val LocalAppLock = staticCompositionLocalOf<AppLockManager> { error("No AppLockManager provided") }

fun appDependencies(amber: Amber): Array<ProvidedValue<*>> = arrayOf(
    LocalSettingsStore provides amber,
    LocalAccountRepository provides amber.accountDatabases,
    LocalRelayClient provides amber.relayClient,
    LocalAppScope provides amber.applicationIOScope,
    LocalPayloadStore provides amber.payloadStore,
    LocalBunkerResponder provides amber.bunkerResponder,
    LocalBunkerRelay provides amber.localBunkerRelay,
    LocalNotificationSubscription provides amber.notificationSubscription,
    LocalProfileSubscription provides amber.profileSubscription,
    LocalPendingReports provides amber.pendingReports,
    LocalZapstoreUpdater provides amber.zapstoreUpdater,
    LocalAppLock provides amber.appLock,
)
