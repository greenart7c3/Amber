package com.greenart7c3.nostrsigner.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.AmberMainActivity
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.common.shouldNotifyAutoSign
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.account
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications
import com.greenart7c3.nostrsigner.commonsui.auto_sign_notifications_channel_description
import com.greenart7c3.nostrsigner.commonsui.auto_signed_summary
import com.greenart7c3.nostrsigner.commonsui.formatAutoSignSummary
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.service.AutoSignNotificationDispatcher.sendAutoSignNotification
import com.greenart7c3.nostrsigner.service.NotificationUtils.applyAppIcon
import com.greenart7c3.nostrsigner.ui.navigation.Route
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

data class AutoSignNotificationRequest(
    val account: Account,
    val requesterId: String,
    val callerPackageName: String?,
    val type: SignerType,
    val kind: Int?,
    val eventPreview: String? = null,
)

data class AutoSignNotificationContent(
    val accountNpub: String,
    val requesterId: String,
    val type: SignerType,
    val kind: Int?,
    val title: String,
    val summaryForCount: (Int) -> String,
    val eventPreview: String?,
    val accountLine: String?,
    val targetRoute: String,
)

internal data class AutoSignDispatchPlan(
    val notificationId: Int,
    val count: Int,
    val totalCount: Int,
    val evictedIds: List<Int>,
    val fullBody: String,
    val publicBody: String,
    val onlyAlertOnce: Boolean,
)

interface AutoSignNotifier {
    fun notifyIfConfigured(request: AutoSignNotificationRequest)
}

object AutoSignNotificationDispatcher {
    private data class TrackedAutoSignNotification(
        val id: Int,
        val count: Int,
        val postTime: Long,
    )

    private val stateLock = Any()
    private val tracked = LinkedHashMap<Int, TrackedAutoSignNotification>()
    private var autoSignChannel: NotificationChannel? = null

    internal var nowMillis: () -> Long = System::currentTimeMillis

    const val AUTO_SIGN_CHANNEL_ID = "AutoSignID"
    const val AUTO_SIGN_GROUP_KEY = "AutoSignGroup"
    const val AUTO_SIGN_NOTIFICATION_TAG = "auto_sign"
    const val EXTRA_AUTO_SIGN_COUNT = "auto_sign_count"
    const val MAX_ACTIVE_AUTO_SIGN_NOTIFICATIONS = 10
    const val AUTO_SIGN_SUMMARY_ID = 99902
    internal const val IPC_GRACE_WINDOW_MS = 2_000L

    internal fun resetForTest() {
        synchronized(stateLock) {
            tracked.clear()
            autoSignChannel = null
            nowMillis = System::currentTimeMillis
        }
    }

    fun getOrCreateChannel(applicationContext: Context): NotificationChannel {
        autoSignChannel?.let { return it }

        val created = NotificationChannel(
            AUTO_SIGN_CHANNEL_ID,
            getStringBlocking(Res.string.auto_sign_notifications),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = getStringBlocking(Res.string.auto_sign_notifications_channel_description)
        }

        val notificationManager =
            applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(created)
        autoSignChannel = created
        return created
    }

    internal fun notificationId(
        accountNpub: String,
        requesterId: String,
        type: SignerType,
        kind: Int?,
    ): Int {
        val raw = "$accountNpub|$requesterId|${type.name}|${kind ?: "none"}".hashCode()
        return if (raw == AUTO_SIGN_SUMMARY_ID) AUTO_SIGN_SUMMARY_ID + 1 else raw
    }

    internal fun prepareDispatchPlan(
        content: AutoSignNotificationContent,
        activeNotifications: Array<StatusBarNotification>?,
    ): AutoSignDispatchPlan {
        val now = nowMillis()
        val notId = notificationId(content.accountNpub, content.requesterId, content.type, content.kind)
        val activeById = activeNotifications.orEmpty()
            .filter { it.tag == AUTO_SIGN_NOTIFICATION_TAG && it.id != AUTO_SIGN_SUMMARY_ID }
            .associateBy { it.id }

        tracked.entries.removeAll { (id, entry) ->
            id !in activeById && (now - entry.postTime) > IPC_GRACE_WINDOW_MS
        }
        activeById.forEach { (id, sbn) ->
            if (id !in tracked) {
                val activeCount = sbn.notification.extras?.getInt(EXTRA_AUTO_SIGN_COUNT, 1) ?: 1
                tracked[id] = TrackedAutoSignNotification(id, activeCount, sbn.postTime)
            }
        }

        val count = (tracked[notId]?.count ?: 0) + 1
        tracked[notId] = TrackedAutoSignNotification(notId, count, now)

        val evictedIds = evictOverflowTracked(notId)
        val totalCount = tracked.values.sumOf { it.count }
        val headline = content.summaryForCount(count)
        val fullBody = listOfNotNull(
            headline,
            content.eventPreview?.takeIf { it.isNotBlank() },
            content.accountLine,
        ).joinToString("\n")
        val publicBody = listOfNotNull(headline, content.accountLine).joinToString("\n")

        return AutoSignDispatchPlan(
            notificationId = notId,
            count = count,
            totalCount = totalCount,
            evictedIds = evictedIds,
            fullBody = fullBody,
            publicBody = publicBody,
            onlyAlertOnce = count > 1,
        )
    }

    private fun evictOverflowTracked(currentId: Int): List<Int> {
        if (tracked.size <= MAX_ACTIVE_AUTO_SIGN_NOTIFICATIONS) return emptyList()
        val toEvictCount = tracked.size - MAX_ACTIVE_AUTO_SIGN_NOTIFICATIONS
        val evicted = tracked.values
            .filter { it.id != currentId }
            .sortedBy { it.postTime }
            .take(toEvictCount)
            .map { it.id }
        evicted.forEach(tracked::remove)
        return evicted
    }

    fun NotificationManager.sendAutoSignNotification(
        content: AutoSignNotificationContent,
        applicationContext: Context,
    ) {
        synchronized(stateLock) {
            val channel = getOrCreateChannel(applicationContext)
            val plan = prepareDispatchPlan(content, activeNotifications)
            plan.evictedIds.forEach { cancel(AUTO_SIGN_NOTIFICATION_TAG, it) }

            val pendingIntent = contentPendingIntent(applicationContext, plan.notificationId, content.targetRoute, content.accountNpub)
            val publicNotification = baseBuilder(applicationContext, channel.id, content.title, plan.publicBody, pendingIntent).build()
            val notification = baseBuilder(applicationContext, channel.id, content.title, plan.fullBody, pendingIntent)
                .setStyle(NotificationCompat.BigTextStyle().bigText(plan.fullBody))
                .setPublicVersion(publicNotification)
                .setOnlyAlertOnce(plan.onlyAlertOnce)
                .addExtras(
                    Bundle().apply {
                        putInt(EXTRA_AUTO_SIGN_COUNT, plan.count)
                        putString("route", content.targetRoute)
                    },
                )
                .build()

            notify(AUTO_SIGN_NOTIFICATION_TAG, plan.notificationId, notification)

            val summaryPendingIntent = contentPendingIntent(applicationContext, AUTO_SIGN_SUMMARY_ID, content.targetRoute, content.accountNpub)
            val summaryNotification = NotificationCompat.Builder(applicationContext, channel.id)
                .applyAppIcon(applicationContext)
                .setContentTitle(getStringBlocking(Res.string.auto_sign_notifications))
                .setContentText(getStringBlocking(Res.string.auto_signed_summary, plan.totalCount))
                .setGroup(AUTO_SIGN_GROUP_KEY)
                .setGroupSummary(true)
                .setAutoCancel(true)
                .setSilent(true)
                .setContentIntent(summaryPendingIntent)
                .build()
            notify(AUTO_SIGN_NOTIFICATION_TAG, AUTO_SIGN_SUMMARY_ID, summaryNotification)
        }
    }

    private fun contentPendingIntent(
        applicationContext: Context,
        requestCode: Int,
        targetRoute: String,
        accountNpub: String,
    ): PendingIntent {
        val contentIntent = Intent(applicationContext, AmberMainActivity::class.java).apply {
            putExtra("route", targetRoute)
            putExtra("current_user", accountNpub)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(
            applicationContext,
            requestCode,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun baseBuilder(
        applicationContext: Context,
        channelId: String,
        title: String,
        body: String,
        contentPendingIntent: PendingIntent,
    ): NotificationCompat.Builder = NotificationCompat.Builder(applicationContext, channelId)
        .applyAppIcon(applicationContext)
        .setContentTitle(title)
        .setContentText(body)
        .setGroup(AUTO_SIGN_GROUP_KEY)
        .setContentIntent(contentPendingIntent)
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setAutoCancel(true)
}

class AndroidAutoSignNotifier(
    private val context: Context,
    private val settingsStore: SettingsStore,
    private val accountRepository: AccountRepository,
    private val scope: CoroutineScope,
) : AutoSignNotifier {
    override fun notifyIfConfigured(request: AutoSignNotificationRequest) {
        if (request.account.isProxy) return
        val settings = settingsStore.settings
        if (!shouldNotifyAutoSign(settings.autoSignNotifications, request.type, request.kind)) return

        scope.launch(Dispatchers.IO) {
            try {
                postNotification(request, settings.privacyMode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AmberLog.e(Amber.TAG, "Failed to post auto-sign notification for ${request.requesterId}", e)
            }
        }
    }

    private suspend fun postNotification(request: AutoSignNotificationRequest, privacyMode: Boolean) {
        if (!canPostNotifications()) return
        val notificationManager = ContextCompat.getSystemService(context, NotificationManager::class.java) ?: return
        if (!notificationManager.areNotificationsEnabled()) return

        val appInfo = accountRepository.getDatabase(request.account.npub).applicationListDao().getAutoSignInfo(request.requesterId)
        if (appInfo != null && !appInfo.notifyOnAutoSign) return

        val title = resolveDisplayName(request, appInfo?.name)
        val accountLine = autoSignAccountLine(context, request.account)
        val targetRoute = if (privacyMode) Route.Applications.route else Route.Activities.route
        val content = AutoSignNotificationContent(
            accountNpub = request.account.npub,
            requesterId = request.requesterId,
            type = request.type,
            kind = request.kind,
            title = title,
            summaryForCount = { count -> formatAutoSignSummary(request.type.name, request.kind, count) },
            eventPreview = if (request.type == SignerType.SIGN_EVENT) request.eventPreview else null,
            accountLine = accountLine,
            targetRoute = targetRoute,
        )
        notificationManager.sendAutoSignNotification(content, context)
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun resolveDisplayName(request: AutoSignNotificationRequest, dbName: String?): String {
        val fromDb = sanitizeAppName(dbName.orEmpty())
        if (fromDb.isNotBlank()) return fromDb

        val cacheKey = "${request.account.npub}-${request.requesterId}"
        val cached = sanitizeAppName(ApplicationNameCache[cacheKey].orEmpty())
        if (cached.isNotBlank()) return cached

        val packageName = request.callerPackageName
        if (!packageName.isNullOrBlank()) {
            val fromPackage = runCatching {
                val appInfo = context.packageManager.getApplicationInfo(packageName, 0)
                sanitizeAppName(context.packageManager.getApplicationLabel(appInfo).toString())
            }.getOrNull().orEmpty()
            if (fromPackage.isNotBlank()) return fromPackage
        }

        return request.requesterId.toShortenHex()
    }
}

private fun autoSignAccountLine(context: Context, acc: Account): String? {
    if (SavedAccounts.all(context).size < 2) return null
    val name = acc.name.value
    val label = if (name.isBlank()) acc.npub.toShortenHex() else "$name · ${acc.npub.toShortenHex()}"
    return "${getStringBlocking(Res.string.account)}: $label"
}
