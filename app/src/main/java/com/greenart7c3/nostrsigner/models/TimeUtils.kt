package com.greenart7c3.nostrsigner.models

import android.content.Context
import android.icu.text.DateFormat as IcuDateFormat
import android.icu.util.TimeZone as IcuTimeZone
import android.text.format.DateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

object TimeUtils {
    private data class FormatKey(val locale: Locale, val is24Hour: Boolean, val withSeconds: Boolean)

    private val formatters = ConcurrentHashMap<FormatKey, IcuDateFormat>()

    fun warmUp(context: Context) {
        formatDateTime(context, System.currentTimeMillis())
    }

    fun formatDateTime(context: Context, millis: Long, withSeconds: Boolean = false): String {
        val key = FormatKey(
            locale = context.resources.configuration.locales[0] ?: Locale.getDefault(),
            is24Hour = DateFormat.is24HourFormat(context),
            withSeconds = withSeconds,
        )
        val formatter = formatters.getOrPut(key) {
            val skeleton = "dMMM" + (if (key.is24Hour) "Hm" else "hm") + (if (key.withSeconds) "s" else "")
            IcuDateFormat.getInstanceForSkeleton(skeleton, key.locale)
        }
        return synchronized(formatter) {
            formatter.followDeviceTimeZoneChangedWhileRunning()
            formatter.format(Date(millis))
        }
    }

    private fun IcuDateFormat.followDeviceTimeZoneChangedWhileRunning() {
        timeZone = IcuTimeZone.getTimeZone(TimeZone.getDefault().id)
    }
}
