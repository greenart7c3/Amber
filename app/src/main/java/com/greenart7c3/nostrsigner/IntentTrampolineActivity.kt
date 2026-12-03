package com.greenart7c3.nostrsigner

import android.app.Activity
import android.app.Application
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import com.greenart7c3.nostrsigner.service.hasValidExtras
import com.greenart7c3.nostrsigner.service.isTransactionTooLarge
import com.greenart7c3.nostrsigner.service.safeReferrer
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val INTENT_PROCESS_SUFFIX = ":intent"
internal const val EXTRA_FROM_TRAMPOLINE = "com.greenart7c3.nostrsigner.extra.FROM_TRAMPOLINE"
internal const val EXTRA_FORWARDED_CALLING_PACKAGE = "com.greenart7c3.nostrsigner.extra.CALLING_PACKAGE"
internal const val EXTRA_FORWARDED_REFERRER = "com.greenart7c3.nostrsigner.extra.REFERRER"
internal const val EXTRA_MALFORMED_EXTRAS = "com.greenart7c3.nostrsigner.extra.MALFORMED_EXTRAS"

@Suppress("NoComments")
// Measured against real Parcel.dataSize() before crossing oneway IApplicationThread.scheduleTransaction
// (~508 KB async Binder limit) into the main process, leaving headroom for ClientTransaction overhead.
internal const val MAX_FORWARDED_INTENT_PARCEL_BYTES = 480 * 1024

internal fun isIntentTrampolineProcessName(processName: String?): Boolean = processName?.endsWith(INTENT_PROCESS_SUFFIX) == true

internal fun isIntentTrampolineProcess(): Boolean = isIntentTrampolineProcessName(currentProcessName())

private fun currentProcessName(): String = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Application.getProcessName().orEmpty()
    } else {
        File("/proc/self/cmdline").readText().substringBefore('\u0000')
    }
} catch (_: Throwable) {
    ""
}

internal fun buildForwardedSignerIntent(
    context: Context,
    incoming: Intent,
    callerPackage: String?,
    callerReferrer: Uri?,
    expectResult: Boolean,
): Intent = Intent(context, SignerActivity::class.java).apply {
    action = incoming.action
    data = incoming.data
    incoming.categories?.forEach { addCategory(it) }
    if (incoming.hasValidExtras()) {
        incoming.extras?.let { putExtras(it) }
        removeExtra(EXTRA_MALFORMED_EXTRAS)
    } else {
        putExtra(EXTRA_MALFORMED_EXTRAS, true)
    }
    putExtra(EXTRA_FROM_TRAMPOLINE, true)
    if (callerPackage != null) {
        putExtra(EXTRA_FORWARDED_CALLING_PACKAGE, callerPackage)
    } else {
        removeExtra(EXTRA_FORWARDED_CALLING_PACKAGE)
    }
    if (callerReferrer != null) {
        putExtra(EXTRA_FORWARDED_REFERRER, callerReferrer.toString())
    } else {
        removeExtra(EXTRA_FORWARDED_REFERRER)
    }
    if (expectResult) {
        addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)
    }
}

private fun measureIntentParcelBytes(intent: Intent): Int {
    val parcel = Parcel.obtain()
    return try {
        intent.writeToParcel(parcel, 0)
        parcel.dataSize()
    } catch (_: RuntimeException) {
        Int.MAX_VALUE
    } finally {
        parcel.recycle()
    }
}

/**
 * Empty service hosted in `:intent` so Amber's main process can keep `:intent` warm.
 *
 * When `:intent` is cold and receives an oversized (>508 KB) Intent, Android's
 * `finishAttachApplicationInner` kills the new process with `"error during init"` without
 * finishing the `ActivityRecord`, leaving an invisible resumed trampoline on top of the
 * calling app until the user presses Back or Home. Keeping `:intent` warm guarantees the
 * existing process fails first and the retry hits `2nd-crash`, which cleanly finishes the
 * `ActivityRecord` and resumes the caller.
 */
class IntentTrampolineKeepAliveService : Service() {
    private val binder = Binder()

    override fun onBind(intent: Intent?): IBinder = binder
}

internal class IntentTrampolineWarmup(
    private val appContext: Context,
    private val scope: CoroutineScope,
) {
    private val lock = Any()

    @Volatile
    private var connected = false
    private var bound = false
    private var rebindJob: Job? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            synchronized(lock) {
                connected = true
                rebindJob?.cancel()
                rebindJob = null
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(lock) {
                connected = false
                scheduleRebindLocked()
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            synchronized(lock) {
                connected = false
                scheduleRebindLocked()
            }
        }
    }

    fun ensureWarm() {
        if (connected) return
        synchronized(lock) {
            if (connected || bound) return
            bindLocked()
        }
    }

    private fun scheduleRebindLocked() {
        if (rebindJob?.isActive == true) return
        rebindJob = scope.launch {
            delay(REBIND_DELAY_MS)
            synchronized(lock) {
                rebindJob = null
                if (connected) return@synchronized
                if (bound) {
                    runCatching { appContext.unbindService(connection) }
                    bound = false
                }
                bindLocked()
            }
        }
    }

    private fun bindLocked() {
        val intent = Intent(appContext, IntentTrampolineKeepAliveService::class.java)
        bound = try {
            appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (e: RuntimeException) {
            AmberLog.w(Amber.TAG, "Could not warm up intent trampoline process: ${e.message}")
            false
        }
    }

    private companion object {
        const val REBIND_DELAY_MS = 500L
    }
}

/**
 * Isolated entry activity for external `nostrsigner:` / `nostrconnect:` intents.
 *
 * Runs in `:intent` so an oversized incoming Intent (508 KB–1 MB, which passes synchronous
 * `startActivity` in the caller and then fails `system_server`'s oneway `scheduleTransaction`)
 * can only kill this disposable process instead of tearing down Amber's main process,
 * `SignerProvider`, `ConnectivityService`, or the calling app.
 */
class IntentTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent
        if (incoming == null || incoming.isLaunchFromHistory()) {
            finish()
            return
        }
        val expectResult = callingActivity != null
        val forwarded = buildForwardedSignerIntent(
            context = this,
            incoming = incoming,
            callerPackage = callingPackage,
            callerReferrer = safeReferrer(),
            expectResult = expectResult,
        )
        if (measureIntentParcelBytes(forwarded) > MAX_FORWARDED_INTENT_PARCEL_BYTES) {
            if (expectResult) {
                setResult(RESULT_CANCELED)
            }
            finish()
            return
        }
        try {
            startActivity(forwarded)
        } catch (e: RuntimeException) {
            if (!isTransactionTooLarge(e)) throw e
            if (expectResult) {
                setResult(RESULT_CANCELED)
            }
        } finally {
            finish()
        }
    }
}
