package com.greenart7c3.nostrsigner.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.greenart7c3.nostrsigner.AccountInfo
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.hasProxyRelays as accountHasProxyRelays
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val CONNECTIVITY_SERVICE_REQUEST_CODE = 10
private const val CONNECTIVITY_SERVICE_START_DELAY_MILLIS = 1000L

class ConnectivityServiceController(
    private val appContext: Context,
    private val accountRepository: AccountRepository,
    private val isOfflineFlavor: () -> Boolean = { BuildFlavorChecker.isOfflineFlavor() },
    private val isServiceRunning: () -> Boolean = { ConnectivityService.isRunning },
    private val nowSeconds: () -> Long = { TimeUtils.now() },
    private val savedAccounts: (Context) -> List<AccountInfo> = { SavedAccounts.all(it) },
    private val hasProxyRelays: (Context, String) -> Boolean = ::accountHasProxyRelays,
    private val scheduleServiceStart: (Context) -> Unit = ::scheduleConnectivityServiceStart,
    private val cancelPendingStartAndStopService: (Context) -> Unit = ::cancelPendingStartAndStopConnectivityService,
    private val onStoppedWithoutConnections: (wasServiceRunning: Boolean) -> Unit = {},
) {
    private val syncMutex = Mutex()
    private var stopRequested = false

    suspend fun hasActiveBackgroundConnections(): Boolean {
        if (isOfflineFlavor()) return false
        val now = nowSeconds()
        return savedAccounts(appContext).any { info ->
            hasProxyRelays(appContext, info.npub) ||
                accountRepository.daos(info.npub).applicationListDao.hasActiveRemoteApplications(now)
        }
    }

    suspend fun shouldContinueRunning(): Boolean {
        if (isOfflineFlavor()) return false
        return syncMutex.withLock {
            val needed = hasActiveBackgroundConnections()
            stopRequested = !needed
            needed
        }
    }

    suspend fun sync() {
        if (isOfflineFlavor()) return
        syncMutex.withLock {
            val needed = hasActiveBackgroundConnections()
            val running = isServiceRunning()
            if (needed) {
                if (!running || stopRequested) {
                    scheduleServiceStart(appContext)
                }
                stopRequested = false
            } else {
                stopRequested = true
                cancelPendingStartAndStopService(appContext)
                onStoppedWithoutConnections(running)
            }
        }
    }
}

internal fun scheduleConnectivityServiceStart(context: Context) {
    try {
        AmberLog.d(Amber.TAG, "Starting ConnectivityService")
        val operation = PendingIntent.getForegroundService(
            context,
            CONNECTIVITY_SERVICE_REQUEST_CODE,
            Intent(context, ConnectivityService::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.set(AlarmManager.RTC_WAKEUP, CONNECTIVITY_SERVICE_START_DELAY_MILLIS, operation)
    } catch (e: Exception) {
        AmberLog.e(Amber.TAG, "Failed to start ConnectivityService", e)
        if (e is CancellationException) throw e
    }
}

internal fun cancelPendingStartAndStopConnectivityService(context: Context) {
    try {
        val pending = PendingIntent.getForegroundService(
            context,
            CONNECTIVITY_SERVICE_REQUEST_CODE,
            Intent(context, ConnectivityService::class.java),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (pending != null) {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.cancel(pending)
            pending.cancel()
        }
        context.stopService(Intent(context, ConnectivityService::class.java))
    } catch (e: Exception) {
        AmberLog.e(Amber.TAG, "Failed to stop ConnectivityService", e)
        if (e is CancellationException) throw e
    }
}
