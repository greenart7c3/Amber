package com.greenart7c3.nostrsigner.desktop.core

import java.text.DateFormat
import java.util.Date
import java.util.Locale

object DateTimes {
    fun format(millis: Long): String = DateFormat
        .getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM, Locale.getDefault(Locale.Category.FORMAT))
        .format(Date(millis))
}
