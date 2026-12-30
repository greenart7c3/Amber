package com.greenart7c3.nostrsigner.relays

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.AmberMainActivity
import com.greenart7c3.nostrsigner.AppIconManager
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.R
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.amber_is_running_in_background
import com.greenart7c3.nostrsigner.commonsui.disable_kill_switch
import com.greenart7c3.nostrsigner.commonsui.enable_kill_switch
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.of_connected_relays
import com.greenart7c3.nostrsigner.commonsui.reconnect
import com.greenart7c3.nostrsigner.commonsui.relay_stat_errors
import com.greenart7c3.nostrsigner.commonsui.relay_stat_failed
import com.greenart7c3.nostrsigner.commonsui.relay_stat_sent
import com.greenart7c3.nostrsigner.commonsui.relay_stats_more
import com.greenart7c3.nostrsigner.commonsui.service
import com.greenart7c3.nostrsigner.commonsui.service_description
import com.greenart7c3.nostrsigner.commonsui.status
import com.greenart7c3.nostrsigner.commonsui.status_detail
import com.greenart7c3.nostrsigner.commonsui.status_service_description
import com.greenart7c3.nostrsigner.commonsui.stop_service
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.service.ConnectivityService
import com.greenart7c3.nostrsigner.service.KillSwitchActions
import com.greenart7c3.nostrsigner.service.KillSwitchReceiver
import com.greenart7c3.nostrsigner.service.NotificationUtils
import com.greenart7c3.nostrsigner.service.NotificationUtils.applyAppIcon
import com.greenart7c3.nostrsigner.service.ReconnectReceiver
import com.greenart7c3.nostrsigner.service.StopServiceReceiver
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.stats.RelayStats
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.displayUrl
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

@OptIn(FlowPreview::class)
class AmberRelayStats(
    private val client: NostrClient,
    val appContext: Context,
    private val settingsStore: SettingsStore,
    private val relayStats: RelayStats,
    private val scope: CoroutineScope,
    private val availableRelays: Flow<Set<NormalizedRelayUrl>> = client.availableRelaysFlow(),
    private val killSwitchFlow: Flow<Boolean> = flow {
        emit(settingsStore.settings.killSwitch.value)
        emitAll(KillSwitchActions.updates())
    },
    private val shouldShowKillSwitchNotification: () -> Boolean = { true },
    private val isServiceRunning: () -> Boolean = { ConnectivityService.isRunning },
    private val sdkInt: () -> Int = { Build.VERSION.SDK_INT },
) {
    private val notificationLock = Any()
    private var oldNotificationSignature = ""
    private var lastForegroundIconSignature = ""
    private var lastSummaryIconSignature = ""

    private var available = emptySet<NormalizedRelayUrl>()
    private var connected = emptySet<NormalizedRelayUrl>()

    @Suppress("NoComments")
    // Android NotificationManager sheds updates past ~5/sec, freezing stale text during bursts.
    private val counterTick = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    @OptIn(FlowPreview::class)
    val relayStatus = combine(availableRelays, client.connectedRelaysFlow(), killSwitchFlow) { avail, conn, _ ->
        avail to (conn intersect avail)
    }.debounce(300.milliseconds).onEach { (avail, conn) ->
        applyRelayStatus(avail, conn)
    }

    private fun applyRelayStatus(
        availableRelays: Set<NormalizedRelayUrl>,
        connectedRelays: Set<NormalizedRelayUrl>,
    ) {
        synchronized(notificationLock) {
            available = availableRelays
            connected = connectedRelays
            postOrClearNotificationLocked(connectedRelays, availableRelays)
        }
    }

    private fun postOrClearNotificationLocked(
        connectedRelays: Set<NormalizedRelayUrl>,
        availableRelays: Set<NormalizedRelayUrl>,
        updateSummary: Boolean = true,
    ) {
        if (BuildFlavorChecker.isOfflineFlavor()) return
        if (ActivityCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        createNotificationLocked(
            connectedRelays,
            availableRelays,
            false,
        )?.let { notification ->
            AmberLog.d(Amber.TAG, "updateNotification")
            NotificationManagerCompat.from(appContext).notify(STATUS_NOTIFICATION_ID, notification)
            if (updateSummary) {
                postServiceGroupSummaryLocked()
            }
        }
    }

    lateinit var group: NotificationChannelGroupCompat
    lateinit var channel: NotificationChannelCompat
    lateinit var statusGroup: NotificationChannelGroupCompat
    lateinit var statusChannel: NotificationChannelCompat

    fun createNotificationChannel() {
        val channelId = "ServiceChannel"
        val statusId = "StatusChannel"
        group = NotificationChannelGroupCompat.Builder("ServiceGroup")
            .setName(getStringBlocking(Res.string.service))
            .setDescription(getStringBlocking(Res.string.service_description))
            .build()
        channel = NotificationChannelCompat.Builder(channelId, NotificationManager.IMPORTANCE_LOW)
            .setName(getStringBlocking(Res.string.service))
            .setDescription(getStringBlocking(Res.string.amber_is_running_in_background))
            .setSound(null, null)
            .setGroup(group.id)
            .build()

        statusGroup = NotificationChannelGroupCompat.Builder("StatusGroup")
            .setName(getStringBlocking(Res.string.status))
            .setDescription(getStringBlocking(Res.string.status_service_description))
            .build()
        statusChannel = NotificationChannelCompat.Builder(statusId, NotificationManager.IMPORTANCE_MIN)
            .setName(getStringBlocking(Res.string.status))
            .setDescription(getStringBlocking(Res.string.status_service_description))
            .setSound(null, null)
            .setGroup(statusGroup.id)
            .build()

        val notificationManager = NotificationManagerCompat.from(appContext)
        notificationManager.createNotificationChannelGroup(group)
        notificationManager.createNotificationChannel(channel)
        notificationManager.createNotificationChannelGroup(statusGroup)
        notificationManager.createNotificationChannel(statusChannel)

        startStatusNotifications()
    }

    internal fun startStatusNotifications(): Job = scope.launch {
        combine(
            availableRelays,
            client.connectedRelaysFlow(),
            killSwitchFlow,
            counterTick.onStart { emit(Unit) },
        ) { avail, conn, _, _ ->
            avail to (conn intersect avail)
        }.debounce(300.milliseconds).collect { (avail, conn) ->
            applyRelayStatus(avail, conn)
        }
    }

    private val innerCache = mutableMapOf<NormalizedRelayUrl, AmberRelayStat>()

    fun createForegroundNotification(): Notification {
        val contentIntent = Intent(appContext, AmberMainActivity::class.java)
        contentIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val contentPendingIntent =
            PendingIntent.getActivity(
                appContext,
                0,
                contentIntent,
                PendingIntent.FLAG_IMMUTABLE,
            )

        val stopServiceIntent = Intent(appContext, StopServiceReceiver::class.java)
        val stopServicePendingIntent = PendingIntent.getBroadcast(
            appContext,
            0,
            stopServiceIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val icon = AppIconManager.notificationSelection(appContext)
        synchronized(notificationLock) {
            lastForegroundIconSignature = iconSignature(icon)
        }
        return NotificationCompat.Builder(appContext, channel.id)
            .setContentTitle(getStringBlocking(Res.string.service))
            .setContentText(getStringBlocking(Res.string.amber_is_running_in_background))
            .applyAppIcon(appContext, icon, sdkInt())
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setGroup(NotificationUtils.SERVICE_NOTIFICATION_GROUP_KEY)
            .setContentIntent(contentPendingIntent)
            .addAction(
                icon.notificationIconRes,
                getStringBlocking(Res.string.stop_service),
                stopServicePendingIntent,
            )
            .build()
    }

    private fun createServiceGroupSummaryNotification(
        icon: AppIconSelection = AppIconManager.notificationSelection(appContext),
    ): Notification {
        val contentIntent = Intent(appContext, AmberMainActivity::class.java)
        contentIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val contentPendingIntent =
            PendingIntent.getActivity(
                appContext,
                0,
                contentIntent,
                PendingIntent.FLAG_IMMUTABLE,
            )

        return NotificationCompat.Builder(appContext, channel.id)
            .setContentTitle(getStringBlocking(Res.string.service))
            .setContentText(getStringBlocking(Res.string.amber_is_running_in_background))
            .applyAppIcon(appContext, icon, sdkInt())
            .setCategory(Notification.CATEGORY_SERVICE)
            .setGroup(NotificationUtils.SERVICE_NOTIFICATION_GROUP_KEY)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentPendingIntent)
            .build()
    }

    fun updateServiceGroupSummary(active: Boolean) {
        synchronized(notificationLock) {
            if (!active) {
                lastForegroundIconSignature = ""
                lastSummaryIconSignature = ""
                NotificationManagerCompat.from(appContext).cancel(SERVICE_SUMMARY_NOTIFICATION_ID)
            } else if (!BuildFlavorChecker.isOfflineFlavor()) {
                postServiceGroupSummaryLocked()
            }
        }
    }

    private fun postServiceGroupSummaryLocked() {
        if (!canRepostForegroundNotification()) return
        if (ActivityCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        val icon = AppIconManager.notificationSelection(appContext)
        try {
            NotificationManagerCompat.from(appContext).notify(
                SERVICE_SUMMARY_NOTIFICATION_ID,
                createServiceGroupSummaryNotification(icon),
            )
            lastSummaryIconSignature = iconSignature(icon)
        } catch (e: Exception) {
            AmberLog.e(Amber.TAG, "Failed to update service summary notification", e)
        }
    }

    fun createNotification(
        connected: Set<NormalizedRelayUrl>,
        available: Set<NormalizedRelayUrl>,
        forceCreate: Boolean = false,
    ): Notification? = synchronized(notificationLock) {
        createNotificationLocked(connected, available, forceCreate)
    }

    private fun createNotificationLocked(
        connected: Set<NormalizedRelayUrl>,
        available: Set<NormalizedRelayUrl>,
        forceCreate: Boolean,
    ): Notification? = try {
        statusNotificationLocked(connected, available, forceCreate)
    } catch (e: Exception) {
        AmberLog.e(Amber.TAG, "failed to create notification", e)
        null
    }

    private fun statusNotificationLocked(
        connected: Set<NormalizedRelayUrl>,
        available: Set<NormalizedRelayUrl>,
        forceCreate: Boolean,
    ): Notification? {
        val killSwitch = settingsStore.settings.killSwitch.value
        val showKillSwitchWithoutRelays = killSwitch && shouldShowKillSwitchNotification()
        if (available.isEmpty() && connected.isEmpty() && !showKillSwitchWithoutRelays) {
            removeShownStatusNotificationLocked()
            return null
        }
        val message = statusMessage(connected, available)
        val icon = AppIconManager.notificationSelection(appContext)
        val signature = notificationSignature(
            connectedCount = connected.size,
            availableCount = available.size,
            killSwitch = killSwitch,
            message = message,
            notificationIconRes = icon.smallIconRes(sdkInt()),
            notificationColor = icon.notificationColor,
        )
        if (signature == oldNotificationSignature && oldNotificationSignature.isNotBlank() && !forceCreate) {
            return null
        }
        oldNotificationSignature = signature
        return buildStatusNotification(connected, available, message, icon)
    }

    fun clearNotification() {
        synchronized(notificationLock) {
            available = emptySet()
            connected = emptySet()
            lastSummaryIconSignature = ""
            removeShownStatusNotificationLocked()
            NotificationManagerCompat.from(appContext).cancel(SERVICE_SUMMARY_NOTIFICATION_ID)
        }
    }

    private fun removeShownStatusNotificationLocked() {
        oldNotificationSignature = ""
        AmberLog.d(Amber.TAG, "No relays available, removing relay notification")
        val notificationManager = NotificationManagerCompat.from(appContext)
        notificationManager.cancel(STATUS_NOTIFICATION_ID)
    }

    private fun statusMessage(
        connected: Set<NormalizedRelayUrl>,
        available: Set<NormalizedRelayUrl>,
    ): String {
        val rows = available.map { relay ->
            val session = get(relay)
            RelayStatusRow(
                name = relay.displayUrl(),
                connected = relay in connected,
                sent = session.sent,
                failed = session.failed,
                errors = relayStats.get(relay).errorCounter.toLong(),
            )
        }
        val summary = summarizeRelayStatus(rows)
        val totals = (listOf(getStringBlocking(Res.string.relay_stat_sent, summary.sent)) + problemCounters(summary.failed, summary.errors))
            .joinToString(" · ")
        val relayLines = summary.listed.map { row ->
            val mark = if (row.connected) "⚠" else "✗"
            (listOf("$mark ${row.name}") + problemCounters(row.failed, row.errors)).joinToString(" · ")
        }
        val more = if (summary.notListed > 0) listOf(getStringBlocking(Res.string.relay_stats_more, summary.notListed)) else emptyList()
        return (listOf(totals) + relayLines + more).joinToString("\n")
    }

    private fun problemCounters(failed: Long, errors: Long): List<String> = buildList {
        if (failed > 0) add(getStringBlocking(Res.string.relay_stat_failed, failed))
        if (errors > 0) add(getStringBlocking(Res.string.relay_stat_errors, errors))
    }

    private fun buildStatusNotification(
        connected: Set<NormalizedRelayUrl>,
        available: Set<NormalizedRelayUrl>,
        message: String,
        icon: AppIconSelection,
    ): Notification {
        val contentIntent = Intent(appContext, AmberMainActivity::class.java)
        contentIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val contentPendingIntent =
            PendingIntent.getActivity(
                appContext,
                0,
                contentIntent,
                PendingIntent.FLAG_IMMUTABLE,
            )

        val reconnectIntent = Intent(appContext, ReconnectReceiver::class.java)
        val reconnectPendingIntent = PendingIntent.getBroadcast(
            appContext,
            0,
            reconnectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val killSwitchIntent = Intent(appContext, KillSwitchReceiver::class.java)
        val killSwitchPendingIntent = PendingIntent.getBroadcast(
            appContext,
            0,
            killSwitchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notificationBuilder =
            NotificationCompat.Builder(appContext, statusChannel.id)
                .setGroup(NotificationUtils.SERVICE_NOTIFICATION_GROUP_KEY)
                .setContentTitle(getStringBlocking(Res.string.of_connected_relays, connected.size, available.size))
                .setContentText(message.lineSequence().first())
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText(message.trim())
                        .setBigContentTitle(getStringBlocking(Res.string.of_connected_relays, connected.size, available.size))
                        .setSummaryText(getStringBlocking(Res.string.status_detail)),
                )
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOnlyAlertOnce(true)
                .applyAppIcon(appContext, icon, sdkInt())
                .setContentIntent(contentPendingIntent)
                .addAction(icon.notificationIconRes, getStringBlocking(Res.string.reconnect), reconnectPendingIntent)
                .addAction(
                    icon.notificationIconRes,
                    getStringBlocking(if (settingsStore.settings.killSwitch.value) Res.string.disable_kill_switch else Res.string.enable_kill_switch),
                    killSwitchPendingIntent,
                )
                .setCategory(Notification.CATEGORY_STATUS)

        return notificationBuilder.build()
    }

    fun updateNotification() {
        if (BuildFlavorChecker.isOfflineFlavor()) return
        synchronized(notificationLock) {
            postOrClearNotificationLocked(connected, available)
        }
    }

    suspend fun refreshNotificationsForIconChange(pace: suspend () -> Unit = {}) {
        if (BuildFlavorChecker.isOfflineFlavor()) return
        if (ActivityCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        val targetSignature = iconSignature(AppIconManager.notificationSelection(appContext))
        if (shouldRefreshForegroundIcon(targetSignature)) {
            pace()
            repostForegroundNotificationForIconChange()
        }
        if (shouldRefreshSummaryIcon(targetSignature)) {
            pace()
            synchronized(notificationLock) {
                postServiceGroupSummaryLocked()
            }
        }
        if (shouldRefreshStatusIcon()) {
            pace()
            synchronized(notificationLock) {
                try {
                    postOrClearNotificationLocked(connected, available, updateSummary = false)
                } catch (e: Exception) {
                    AmberLog.e(Amber.TAG, "Failed to update status notification icon", e)
                }
            }
        }
    }

    private fun repostForegroundNotificationForIconChange() {
        if (ActivityCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        synchronized(notificationLock) {
            if (!canRepostForegroundNotification()) return
            val previousSignature = lastForegroundIconSignature
            try {
                NotificationManagerCompat.from(appContext).notify(
                    FOREGROUND_NOTIFICATION_ID,
                    createForegroundNotification(),
                )
            } catch (e: Exception) {
                lastForegroundIconSignature = previousSignature
                AmberLog.e(Amber.TAG, "Failed to update foreground notification icon", e)
            }
        }
    }

    private fun iconSignature(icon: AppIconSelection): String = "${icon.smallIconRes(sdkInt())}/${icon.notificationColor}"

    private fun shouldRefreshForegroundIcon(targetSignature: String): Boolean = synchronized(notificationLock) {
        canRepostForegroundNotification() && lastForegroundIconSignature != targetSignature
    }

    private fun shouldRefreshSummaryIcon(targetSignature: String): Boolean = synchronized(notificationLock) {
        canRepostForegroundNotification() && lastSummaryIconSignature != targetSignature
    }

    private fun shouldRefreshStatusIcon(): Boolean = synchronized(notificationLock) {
        val killSwitch = settingsStore.settings.killSwitch.value
        val hasStatus = available.isNotEmpty() || connected.isNotEmpty() || (killSwitch && shouldShowKillSwitchNotification())
        if (!hasStatus) return false
        val icon = AppIconManager.notificationSelection(appContext)
        val nextSignature = notificationSignature(
            connectedCount = connected.size,
            availableCount = available.size,
            killSwitch = killSwitch,
            message = statusMessage(connected, available),
            notificationIconRes = icon.smallIconRes(sdkInt()),
            notificationColor = icon.notificationColor,
        )
        nextSignature != oldNotificationSignature || oldNotificationSignature.isBlank()
    }

    private fun canRepostForegroundNotification(): Boolean = isServiceRunning() && ::channel.isInitialized && ::group.isInitialized

    fun get(url: NormalizedRelayUrl): AmberRelayStat = innerCache.getOrPut(url) { AmberRelayStat() }

    fun addSent(url: NormalizedRelayUrl) {
        get(url).addSent()
        scheduleNotificationUpdate()
    }

    fun addFailed(url: NormalizedRelayUrl) {
        get(url).addFailed()
        scheduleNotificationUpdate()
    }

    private fun scheduleNotificationUpdate() {
        counterTick.tryEmit(Unit)
    }

    companion object {
        internal const val FOREGROUND_NOTIFICATION_ID = 1
        internal const val STATUS_NOTIFICATION_ID = 2
        internal const val SERVICE_SUMMARY_NOTIFICATION_ID = 4
    }
}

class AmberRelayStat(
    var sent: Long = 0L,
    var failed: Long = 0L,
) {
    fun addSent() {
        sent++
    }

    fun addFailed() {
        failed++
    }
}

internal fun notificationSignature(
    connectedCount: Int,
    availableCount: Int,
    killSwitch: Boolean,
    message: String,
    notificationIconRes: Int = R.drawable.ic_notification,
    notificationColor: Int = AppIconSelection.DEFAULT.notificationColor,
): String = "$connectedCount/$availableCount/$killSwitch/$notificationIconRes/$notificationColor/$message"
