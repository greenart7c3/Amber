/**
 * Copyright (c) 2024 Vitor Pamplona
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of
 * this software and associated documentation files (the "Software"), to deal in
 * the Software without restriction, including without limitation the rights to use,
 * copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the
 * Software, and to permit persons to whom the Software is furnished to do so,
 * subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS
 * FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR
 * COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN
 * AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION
 * WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package com.greenart7c3.nostrsigner.service

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.greenart7c3.nostrsigner.AmberMainActivity
import com.greenart7c3.nostrsigner.AppIconManager
import com.greenart7c3.nostrsigner.SignerActivity
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.approve
import com.greenart7c3.nostrsigner.commonsui.bunker_notifications
import com.greenart7c3.nostrsigner.commonsui.deny
import com.greenart7c3.nostrsigner.commonsui.error_notifications
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.new_event_to_sign
import com.greenart7c3.nostrsigner.commonsui.notifications_for_approving_or_rejecting_bunker_requests
import com.greenart7c3.nostrsigner.commonsui.update_available
import com.greenart7c3.nostrsigner.commonsui.update_available_notification_body
import com.greenart7c3.nostrsigner.commonsui.update_notifications
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.models.AppIconSelection
import com.greenart7c3.nostrsigner.ui.navigation.Route

object NotificationUtils {
    private var bunkerChannel: NotificationChannel? = null
    private var errorsChannel: NotificationChannel? = null
    private var updatesChannel: NotificationChannel? = null
    private var bunkerGroup: NotificationChannelGroup? = null
    private var errorsGroup: NotificationChannelGroup? = null

    const val BUNKER_CHANNEL_ID = "BunkerID"
    internal const val ERROR_CHANNEL_ID = "ErrorID"
    internal const val UPDATES_CHANNEL_ID = "UpdatesID"
    const val UPDATE_NOTIFICATION_ID = 99901
    internal const val ALERTING_SUMMARY_NOTIFICATION_ID = 99903
    internal const val EXTRA_PREFER_SMALL_ICON = "android.app.preferSmallIcon"
    internal const val SERVICE_NOTIFICATION_GROUP_KEY = "ServiceGroup"
    internal const val ALERTING_NOTIFICATION_GROUP_KEY = "AmberAlertsGroup"

    fun NotificationCompat.Builder.applyAppIcon(
        context: Context,
        selection: AppIconSelection = AppIconManager.notificationSelection(context),
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): NotificationCompat.Builder = setSmallIcon(selection.smallIconRes(sdkInt))
        .setColor(selection.notificationColor)
        .apply {
            if (sdkInt >= Build.VERSION_CODES.CINNAMON_BUN) {
                addExtras(
                    Bundle().apply {
                        putBoolean(EXTRA_PREFER_SMALL_ICON, true)
                    },
                )
            }
        }

    fun getOrCreateBunkerGroup(): NotificationChannelGroup {
        if (bunkerGroup != null) return bunkerGroup!!
        bunkerGroup =
            NotificationChannelGroup(
                "BunkerGroup",
                getStringBlocking(Res.string.bunker_notifications),
            )
        return bunkerGroup!!
    }

    fun getOrCreateErrorsGroup(): NotificationChannelGroup {
        if (errorsGroup != null) return errorsGroup!!
        errorsGroup =
            NotificationChannelGroup(
                "ErrorsGroup",
                getStringBlocking(Res.string.error_notifications),
            )
        return errorsGroup!!
    }

    fun getOrCreateBunkerChannel(applicationContext: Context): NotificationChannel {
        if (bunkerChannel != null) return bunkerChannel!!

        val bunkerGroup = getOrCreateBunkerGroup()

        bunkerChannel =
            NotificationChannel(
                BUNKER_CHANNEL_ID,
                getStringBlocking(Res.string.bunker_notifications),
                NotificationManager.IMPORTANCE_HIGH,
            )
                .apply {
                    description = getStringBlocking(Res.string.notifications_for_approving_or_rejecting_bunker_requests)
                    group = bunkerGroup.id
                }

        val notificationManager: NotificationManager =
            applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        notificationManager.createNotificationChannelGroup(bunkerGroup)
        notificationManager.createNotificationChannel(bunkerChannel!!)

        return bunkerChannel!!
    }

    fun getOrCreateErrorsChannel(applicationContext: Context): NotificationChannel {
        if (errorsChannel != null) return errorsChannel!!

        getOrCreateErrorsGroup()

        errorsChannel =
            NotificationChannel(
                ERROR_CHANNEL_ID,
                getStringBlocking(Res.string.error_notifications),
                NotificationManager.IMPORTANCE_HIGH,
            )
                .apply {
                    description = getStringBlocking(Res.string.notifications_for_approving_or_rejecting_bunker_requests)
                    group = errorsGroup?.id
                }

        val notificationManager: NotificationManager =
            applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        notificationManager.createNotificationChannelGroup(errorsGroup!!)
        notificationManager.createNotificationChannel(errorsChannel!!)

        return errorsChannel!!
    }

    internal fun notificationIdKeyedLikeTheQueueNotByClientChosenId(queueKey: String): Int = queueKey.hashCode()

    private fun notificationIdKeyedLikeTheQueueNotByClientChosenId(bunkerRequest: AmberBunkerRequest): Int = notificationIdKeyedLikeTheQueueNotByClientChosenId(bunkerRequest.queueKey)

    fun NotificationManager.sendNotification(
        messageBody: String,
        messageTitle: String,
        channelId: String,
        applicationContext: Context,
        bunkerRequest: AmberBunkerRequest,
        allowQuickApprove: Boolean = bunkerRequest.allowsQuickApprove(),
        publicMessageBody: String = messageBody,
    ) {
        BunkerRequestUtils.pruneExpired(applicationContext)
        val notId = notificationIdKeyedLikeTheQueueNotByClientChosenId(bunkerRequest)
        if (activeNotifications.any { it.id == notId }) return

        val contentPendingIntent = bunkerContentPendingIntent(applicationContext, notId)
        BunkerRequestUtils.addRequest(bunkerRequest)
        if (BunkerRequestUtils.state.value.none { it.queueKey == bunkerRequest.queueKey }) return

        val builderPublic = bunkerNotificationBuilder(applicationContext, channelId, messageTitle, publicMessageBody, contentPendingIntent)
        val builder = bunkerNotificationBuilder(applicationContext, channelId, messageTitle, messageBody, contentPendingIntent)
            .setStyle(NotificationCompat.BigTextStyle().bigText(messageBody))
            .setPublicVersion(builderPublic.build())
        addBunkerActions(builder, applicationContext, notId, bunkerRequest, allowQuickApprove)

        notify(notId, builder.build())
        postAlertingGroupSummary(applicationContext, channelId)
    }

    private fun bunkerContentPendingIntent(applicationContext: Context, notId: Int): PendingIntent {
        val contentIntent = Intent(applicationContext, SignerActivity::class.java).apply {
            putExtra("route", Route.IncomingRequest.route)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(applicationContext, notId, contentIntent, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun bunkerNotificationBuilder(
        applicationContext: Context,
        channelId: String,
        messageTitle: String,
        messageBody: String,
        contentPendingIntent: PendingIntent,
    ): NotificationCompat.Builder = NotificationCompat.Builder(applicationContext, channelId)
        .applyAppIcon(applicationContext)
        .setContentTitle(messageTitle)
        .setContentText(messageBody)
        .setGroup(ALERTING_NOTIFICATION_GROUP_KEY)
        .setContentIntent(contentPendingIntent)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .addExtras(
            Bundle().apply {
                putString("route", Route.IncomingRequest.route)
            },
        )

    private fun addBunkerActions(
        builder: NotificationCompat.Builder,
        applicationContext: Context,
        notId: Int,
        bunkerRequest: AmberBunkerRequest,
        allowQuickApprove: Boolean,
    ) {
        if (allowQuickApprove) {
            builder.addAction(
                bunkerAction(
                    applicationContext,
                    notId,
                    bunkerRequest.queueKey,
                    BunkerNotificationActionReceiver.ACTION_APPROVE,
                    getStringBlocking(Res.string.approve),
                ),
            )
        }
        builder.addAction(
            bunkerAction(
                applicationContext,
                notId,
                bunkerRequest.queueKey,
                BunkerNotificationActionReceiver.ACTION_DENY,
                getStringBlocking(Res.string.deny),
            ),
        )
    }

    private fun bunkerAction(
        applicationContext: Context,
        notId: Int,
        queueKey: String,
        action: String,
        label: String,
    ): NotificationCompat.Action {
        val intent = Intent(applicationContext, BunkerNotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(BunkerNotificationActionReceiver.EXTRA_QUEUE_KEY, queueKey)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            applicationContext,
            notId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action.Builder(0, label, pendingIntent)
            .setAuthenticationRequired(true)
            .setShowsUserInterface(false)
            .build()
    }

    fun getOrCreateUpdatesChannel(applicationContext: Context): NotificationChannel {
        if (updatesChannel != null) return updatesChannel!!

        updatesChannel =
            NotificationChannel(
                UPDATES_CHANNEL_ID,
                getStringBlocking(Res.string.update_notifications),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = getStringBlocking(Res.string.update_notifications)
            }

        val notificationManager: NotificationManager =
            applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(updatesChannel!!)

        return updatesChannel!!
    }

    fun NotificationManager.sendUpdateAvailableNotification(
        version: String,
        applicationContext: Context,
    ) {
        val channel = getOrCreateUpdatesChannel(applicationContext)

        val contentIntent = Intent(applicationContext, AmberMainActivity::class.java).apply {
            putExtra("route", Route.UpdateSettings.route)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent =
            PendingIntent.getActivity(
                applicationContext,
                UPDATE_NOTIFICATION_ID,
                contentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val builder =
            NotificationCompat.Builder(applicationContext, channel.id)
                .applyAppIcon(applicationContext)
                .setContentTitle(getStringBlocking(Res.string.update_available, version))
                .setContentText(getStringBlocking(Res.string.update_available_notification_body))
                .setGroup(ALERTING_NOTIFICATION_GROUP_KEY)
                .setContentIntent(pendingIntent)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)

        notify(UPDATE_NOTIFICATION_ID, builder.build())
        postAlertingGroupSummary(applicationContext, channel.id)
    }

    private fun errorContentPendingIntent(applicationContext: Context, notId: Int): PendingIntent {
        val contentIntent = Intent(applicationContext, SignerActivity::class.java)
        contentIntent.putExtra("route", Route.IncomingRequest.route)
        contentIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            applicationContext,
            notId,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun NotificationManager.sendErrorNotification(
        id: String,
        messageBody: String,
        messageTitle: String,
        picture: BitmapDrawable?,
        channelId: String,
        applicationContext: Context,
    ) {
        val notId = id.hashCode()
        val notifications: Array<StatusBarNotification> = activeNotifications
        for (notification in notifications) {
            if (notification.id == notId) {
                return
            }
        }

        val contentPendingIntent = errorContentPendingIntent(applicationContext, notId)

        val builderPublic =
            NotificationCompat.Builder(
                applicationContext,
                channelId,
            )
                .applyAppIcon(applicationContext)
                .setContentTitle(messageTitle)
                .setContentText(getStringBlocking(Res.string.new_event_to_sign))
                .setLargeIcon(picture?.bitmap)
                .setGroup(ALERTING_NOTIFICATION_GROUP_KEY)
                .setContentIntent(contentPendingIntent)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .addExtras(
                    Bundle().apply {
                        putString("route", Route.IncomingRequest.route)
                    },
                )

        val builder =
            NotificationCompat.Builder(
                applicationContext,
                channelId,
            )
                .applyAppIcon(applicationContext)
                .setContentTitle(messageTitle)
                .setContentText(messageBody)
                .setLargeIcon(picture?.bitmap)
                .setGroup(ALERTING_NOTIFICATION_GROUP_KEY)
                .setContentIntent(contentPendingIntent)
                .setPublicVersion(builderPublic.build())
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .addExtras(
                    Bundle().apply {
                        putString("route", Route.IncomingRequest.route)
                    },
                )

        notify(notId, builder.build())
        postAlertingGroupSummary(applicationContext, channelId)
    }

    private fun NotificationManager.postAlertingGroupSummary(
        applicationContext: Context,
        channelId: String,
    ) {
        val contentIntent = Intent(applicationContext, AmberMainActivity::class.java).apply {
            putExtra("route", Route.IncomingRequest.route)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val summaryPendingIntent = PendingIntent.getActivity(
            applicationContext,
            ALERTING_SUMMARY_NOTIFICATION_ID,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val summary = NotificationCompat.Builder(applicationContext, channelId)
            .applyAppIcon(applicationContext)
            .setContentTitle(getStringBlocking(Res.string.bunker_notifications))
            .setGroup(ALERTING_NOTIFICATION_GROUP_KEY)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(summaryPendingIntent)
            .build()
        notify(ALERTING_SUMMARY_NOTIFICATION_ID, summary)
    }

    fun cancelBunkerNotifications(notificationManager: NotificationManager?) {
        if (notificationManager == null) return
        val toCancel = notificationManager.activeNotifications.filter { sbn ->
            sbn.id != ALERTING_SUMMARY_NOTIFICATION_ID &&
                !isSystemAutoGroupSummary(sbn) &&
                sbn.notification.channelId == BUNKER_CHANNEL_ID
        }
        toCancel.forEach { notificationManager.cancel(it.tag, it.id) }
        cancelAlertingSummaryIfNoChildrenRemain(
            notificationManager = notificationManager,
            cancelledIds = toCancel.map { it.id }.toSet(),
        )
    }
}

private val ALERTING_CHANNEL_IDS = setOf(
    NotificationUtils.BUNKER_CHANNEL_ID,
    NotificationUtils.ERROR_CHANNEL_ID,
    NotificationUtils.UPDATES_CHANNEL_ID,
)

fun cancelAlertingNotification(notificationManager: NotificationManager?, id: Int) {
    cancelAlertingNotifications(notificationManager, listOf(id))
}

fun cancelAlertingNotifications(notificationManager: NotificationManager?, ids: Collection<Int>) {
    if (notificationManager == null || ids.isEmpty()) return
    ids.forEach(notificationManager::cancel)
    cancelAlertingSummaryIfNoChildrenRemain(notificationManager, ids.toSet())
}

private fun cancelAlertingSummaryIfNoChildrenRemain(
    notificationManager: NotificationManager,
    cancelledIds: Set<Int>,
) {
    val hasRemainingAlertingChild = notificationManager.activeNotifications.any { sbn ->
        isRemainingAlertingChild(sbn, cancelledIds)
    }
    if (!hasRemainingAlertingChild) {
        notificationManager.cancel(NotificationUtils.ALERTING_SUMMARY_NOTIFICATION_ID)
    }
}

private fun isRemainingAlertingChild(
    sbn: StatusBarNotification,
    cancelledIds: Set<Int>,
): Boolean {
    val isSummaryOrCancelled = sbn.id == NotificationUtils.ALERTING_SUMMARY_NOTIFICATION_ID ||
        sbn.id in cancelledIds ||
        isSystemAutoGroupSummary(sbn)
    return !isSummaryOrCancelled && sbn.notification.channelId in ALERTING_CHANNEL_IDS
}
