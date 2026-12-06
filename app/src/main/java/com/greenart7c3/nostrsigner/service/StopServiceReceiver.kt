package com.greenart7c3.nostrsigner.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.amber
import kotlin.system.exitProcess

class StopServiceReceiver internal constructor(
    private val exitSelfNormally: (Int) -> Unit,
) : BroadcastReceiver() {
    constructor() : this(::exitProcess)

    override fun onReceive(context: Context, intent: Intent) {
        val amber = context.amber
        AmberLog.d(Amber.TAG, "StopServiceReceiver: stopping service and exiting process")

        try {
            amber.relayClient.client.disconnect()
        } catch (e: Exception) {
            AmberLog.e(Amber.TAG, "Failed to disconnect client on stop", e)
        }

        try {
            context.stopService(Intent(context, ConnectivityService::class.java))
        } catch (e: Exception) {
            AmberLog.e(Amber.TAG, "Failed to stop ConnectivityService", e)
        }

        try {
            amber.getMainActivity()?.finishAndRemoveTask()
        } catch (e: Exception) {
            AmberLog.e(Amber.TAG, "Failed to finish MainActivity on stop", e)
        }

        val notificationManager = NotificationManagerCompat.from(context)
        notificationManager.cancelAll()

        exitSelfNormally(0)
    }
}
