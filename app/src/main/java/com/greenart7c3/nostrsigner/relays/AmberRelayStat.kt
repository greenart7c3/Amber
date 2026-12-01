package com.greenart7c3.nostrsigner.relays

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationChannelGroupCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.MainActivity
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
import com.greenart7c3.nostrsigner.service.KillSwitchReceiver
import com.greenart7c3.nostrsigner.service.ReconnectReceiver
import com.greenart7c3.nostrsigner.service.StopServiceReceiver
import com.vitorpamplona.quartz.nip01Core.relay.client.NostrClient
import com.vitorpamplona.quartz.nip01Core.relay.client.stats.RelayStats
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.displayUrl
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

@OptIn(FlowPreview::class)
class AmberRelayStats(
    private val client: NostrClient,
    val appContext: Context,
    private val settingsStore: SettingsStore,
    private val relayStats: RelayStats,
    private val scope: CoroutineScope,
) {
    var oldMessage = ""
    var available = emptySet<NormalizedRelayUrl>()
    var connected = emptySet<NormalizedRelayUrl>()

    // Counter updates arrive per relay event (NostrClientLoggerListener.onSent),
    // which can burst at 30+ events/sec and trip Android's per-app notification
    // rate limit (~5/sec): NotificationManager sheds every update and the status
    // notification freezes on stale text until the burst ends. Emitting a tick
    // defers notify() to the debounced collector started in
    // createNotificationChannel(), so a burst collapses into one notification
    // update. Connection-state changes keep their own (also debounced)
    // collectors so connect/disconnect still shows promptly.
    @Suppress("NoComments")
    private val counterTick = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    @OptIn(FlowPreview::class)
    @SuppressLint("MissingPermission")
    val relayStatus = combine(client.availableRelaysFlow(), client.connectedRelaysFlow()) { available, connected ->
        available to connected
    }.debounce(300.milliseconds).onEach {
        this.available = it.first
        this.connected = it.second
        val notificationManager = NotificationManagerCompat.from(appContext)
        if (ActivityCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            createNotification(
                client.connectedRelaysFlow().value,
                client.availableRelaysFlow().value,
                false,
            )?.let { notification ->
                AmberLog.d(Amber.TAG, "updateNotification")
                notificationManager.notify(2, notification)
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

        scope.launch {
            client.availableRelaysFlow().debounce(300.milliseconds).collect {
                available = it
                updateNotification()
            }
        }
        scope.launch {
            client.connectedRelaysFlow().debounce(300.milliseconds).collect {
                connected = it
                updateNotification()
            }
        }
        scope.launch {
            counterTick.debounce(300.milliseconds).collect {
                updateNotification()
            }
        }
    }

    private val innerCache = mutableMapOf<NormalizedRelayUrl, AmberRelayStat>()

    fun createForegroundNotification(): Notification {
        val contentIntent = Intent(appContext, MainActivity::class.java)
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

        return NotificationCompat.Builder(appContext, channel.id)
            .setContentTitle(getStringBlocking(Res.string.service))
            .setContentText(getStringBlocking(Res.string.amber_is_running_in_background))
            .setSmallIcon(R.drawable.ic_notification)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setGroup(group.id)
            .setGroupSummary(true)
            .setContentIntent(contentPendingIntent)
            .addAction(
                R.drawable.ic_notification,
                getStringBlocking(Res.string.stop_service),
                stopServicePendingIntent,
            )
            .build()
    }

    fun createNotification(
        connected: Set<NormalizedRelayUrl>,
        available: Set<NormalizedRelayUrl>,
        forceCreate: Boolean = false,
    ): Notification? = try {
        statusNotification(connected, available, forceCreate)
    } catch (e: Exception) {
        AmberLog.e(Amber.TAG, "failed to create notification", e)
        null
    }

    private fun statusNotification(
        connected: Set<NormalizedRelayUrl>,
        available: Set<NormalizedRelayUrl>,
        forceCreate: Boolean,
    ): Notification? {
        if (available.isEmpty() && connected.isEmpty() && !settingsStore.settings.killSwitch.value) {
            removeShownStatusNotification()
            return null
        }
        val message = statusMessage(connected, available)
        if (message == oldMessage && oldMessage.isNotBlank() && !forceCreate) return null
        this.oldMessage = message
        return buildStatusNotification(connected, available, message)
    }

    private fun removeShownStatusNotification() {
        AmberLog.d(Amber.TAG, "No relays available, removing relay notification")
        val notificationManager = NotificationManagerCompat.from(appContext)
        notificationManager.cancel(2)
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
    ): Notification {
        val contentIntent = Intent(appContext, MainActivity::class.java)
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
                .setGroup(statusGroup.id)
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
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(contentPendingIntent)
                .addAction(R.drawable.ic_notification, getStringBlocking(Res.string.reconnect), reconnectPendingIntent)
                .addAction(R.drawable.ic_notification, getStringBlocking(if (settingsStore.settings.killSwitch.value) Res.string.disable_kill_switch else Res.string.enable_kill_switch), killSwitchPendingIntent)
                .setCategory(Notification.CATEGORY_STATUS)

        return notificationBuilder.build()
    }

    fun updateNotification() {
        if (BuildFlavorChecker.isOfflineFlavor()) return
        val notificationManager = NotificationManagerCompat.from(appContext)
        if (ActivityCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            createNotification(
                connected,
                available,
            )?.let {
                AmberLog.d(Amber.TAG, "updateNotification")
                notificationManager.notify(2, it)
            }
        }
    }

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
