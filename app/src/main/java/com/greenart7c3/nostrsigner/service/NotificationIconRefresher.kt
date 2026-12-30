package com.greenart7c3.nostrsigner.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.core.app.ActivityCompat
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.AppIconManager
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.relays.AmberRelayStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val RANKER_BUNDLE_TAG = "ranker_bundle"
private const val AGGREGATE_GROUP_TAG_MARKER = "g:Aggregate_"
private const val FLAG_AUTOGROUP_SUMMARY = 0x2000
internal const val NOTIFICATION_REFRESH_PACE_MS = 240L

private val REFRESHABLE_TRANSIENT_CHANNEL_IDS = setOf(
    NotificationUtils.BUNKER_CHANNEL_ID,
    NotificationUtils.ERROR_CHANNEL_ID,
    NotificationUtils.UPDATES_CHANNEL_ID,
    AutoSignNotificationDispatcher.AUTO_SIGN_CHANNEL_ID,
)

internal fun isSystemAutoGroupSummary(sbn: StatusBarNotification): Boolean {
    val hasAutoGroupFlag = (sbn.notification.flags and FLAG_AUTOGROUP_SUMMARY) != 0
    val hasSystemId = sbn.id == 0 || sbn.id == Int.MAX_VALUE
    val hasSystemTag = sbn.tag == RANKER_BUNDLE_TAG || sbn.tag?.contains(AGGREGATE_GROUP_TAG_MARKER) == true
    return hasAutoGroupFlag || hasSystemId || hasSystemTag
}

private fun isRefreshableTransientNotification(sbn: StatusBarNotification): Boolean = sbn.notification.channelId in REFRESHABLE_TRANSIENT_CHANNEL_IDS &&
    !isSystemAutoGroupSummary(sbn)

@SuppressLint("NewApi")
private fun smallIconMatches(notification: Notification, expectedIconRes: Int, sdkInt: Int): Boolean {
    if (sdkInt < Build.VERSION_CODES.P) return false
    val smallIcon = notification.smallIcon ?: return false
    return smallIcon.type == Icon.TYPE_RESOURCE && smallIcon.resId == expectedIconRes
}

private fun notificationMatchesSelection(
    notification: Notification,
    selection: AppIconSelection,
    sdkInt: Int,
): Boolean {
    if (!smallIconMatches(notification, selection.smallIconRes(sdkInt), sdkInt)) return false
    if (notification.color != selection.notificationColor) return false
    if (sdkInt >= Build.VERSION_CODES.CINNAMON_BUN) {
        val prefersSmallIcon = notification.extras?.getBoolean(NotificationUtils.EXTRA_PREFER_SMALL_ICON, false) == true
        if (!prefersSmallIcon) return false
    }
    val publicVersion = notification.publicVersion
    return publicVersion == null || notificationMatchesSelection(publicVersion, selection, sdkInt)
}

class NotificationIconRefreshCoordinator(
    private val paceMs: Long = NOTIFICATION_REFRESH_PACE_MS,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val sdkInt: () -> Int = { Build.VERSION.SDK_INT },
    private val recoverBuilder: (Context, Notification) -> Notification.Builder = Notification.Builder::recoverBuilder,
) {
    private val lock = Any()
    private var activeJob: Job? = null
    private var lastNotifyTimeMs: Long = Long.MIN_VALUE

    fun scheduleRefresh(
        scope: CoroutineScope,
        context: Context,
        relayStats: AmberRelayStats,
        selection: AppIconSelection,
    ): Job = synchronized(lock) {
        val previous = activeJob
        previous?.cancel()
        scope.launch(Dispatchers.IO) {
            previous?.join()
            relayStats.refreshNotificationsForIconChange(pace = ::awaitPaceSlot)
            refreshActiveNotificationsForIconChange(
                context = context,
                selection = selection,
                sdkInt = sdkInt(),
                recoverBuilder = recoverBuilder,
                pace = ::awaitPaceSlot,
            )
        }.also { activeJob = it }
    }

    private suspend fun awaitPaceSlot() {
        val waitMs = synchronized(lock) {
            val now = clockMs()
            val remaining = if (lastNotifyTimeMs == Long.MIN_VALUE) 0L else paceMs - (now - lastNotifyTimeMs)
            remaining.coerceAtLeast(0L)
        }
        if (waitMs > 0L) {
            delayFn(waitMs)
        }
        synchronized(lock) {
            lastNotifyTimeMs = clockMs()
        }
    }
}

object AppNotificationIconRefresher {
    private val coordinator = NotificationIconRefreshCoordinator()

    fun scheduleRefresh(
        scope: CoroutineScope,
        context: Context,
        relayStats: AmberRelayStats,
        selection: AppIconSelection,
    ) {
        coordinator.scheduleRefresh(scope, context, relayStats, selection)
    }
}

suspend fun refreshActiveNotificationsForIconChange(
    context: Context,
    selection: AppIconSelection = AppIconManager.notificationSelection(context),
    sdkInt: Int = Build.VERSION.SDK_INT,
    recoverBuilder: (Context, Notification) -> Notification.Builder = Notification.Builder::recoverBuilder,
    pace: suspend () -> Unit = {},
) {
    if (ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
        return
    }
    val notificationManager = context.getSystemService(NotificationManager::class.java) ?: return
    val activeNotifications = try {
        notificationManager.activeNotifications
    } catch (e: Exception) {
        AmberLog.e(Amber.TAG, "Failed to read active notifications for icon change", e)
        return
    }
    activeNotifications
        .filter(::isRefreshableTransientNotification)
        .filterNot { notificationMatchesSelection(it.notification, selection, sdkInt) }
        .forEach { sbn ->
            pace()
            try {
                val updated = rebuildNotificationWithAppIcon(context, sbn.notification, selection, sdkInt, recoverBuilder)
                notificationManager.notify(sbn.tag, sbn.id, updated)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AmberLog.e(Amber.TAG, "Failed to refresh notification icon for id=${sbn.id}", e)
            }
        }
}

private fun rebuildNotificationWithAppIcon(
    context: Context,
    notification: Notification,
    selection: AppIconSelection,
    sdkInt: Int,
    recoverBuilder: (Context, Notification) -> Notification.Builder,
): Notification {
    val builder = recoverBuilder(context, notification)
        .setSmallIcon(selection.smallIconRes(sdkInt))
        .setColor(selection.notificationColor)
        .setOnlyAlertOnce(true)
    if (sdkInt >= Build.VERSION_CODES.CINNAMON_BUN) {
        builder.addExtras(
            Bundle().apply {
                putBoolean(NotificationUtils.EXTRA_PREFER_SMALL_ICON, true)
            },
        )
    }
    notification.publicVersion?.let { publicVersion ->
        builder.setPublicVersion(
            rebuildNotificationWithAppIcon(context, publicVersion, selection, sdkInt, recoverBuilder),
        )
    }
    return builder.build()
}
