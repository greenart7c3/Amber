package com.greenart7c3.nostrsigner.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import com.greenart7c3.nostrsigner.DevicePreferences
import com.greenart7c3.nostrsigner.amber
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BootReceiver internal constructor(
    private val scope: CoroutineScope,
    private val beginAsync: (BroadcastReceiver) -> PendingResult?,
) : BroadcastReceiver() {
    constructor() : this(
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
        beginAsync = { it.goAsync() },
    )

    override fun onReceive(context: Context, intent: Intent) {
        val amber = context.amber
        if (BuildFlavorChecker.isOfflineFlavor()) return
        AmberLog.d(Amber.TAG, "Received intent: ${intent.action}")

        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_BOOT_COMPLETED,
            -> {
                AmberLog.d(Amber.TAG, "Received ${intent.action}")
                val pendingResult = beginAsync(this)
                scope.launch {
                    try {
                        if (!DevicePreferences.getStartServiceOnBoot(context)) {
                            AmberLog.d(Amber.TAG, "Skipping service start (${intent.action}) (disabled in settings)")
                            return@launch
                        }
                        amber.syncConnectivityService()
                    } finally {
                        pendingResult?.finish()
                    }
                }
            }
        }
    }
}
