package com.greenart7c3.nostrsigner.data

import kotlinx.coroutines.flow.MutableStateFlow

interface PendingReports {
    var pendingCrashReport: String?

    fun clearPendingCrashReport()

    val pendingTranslationReport: MutableStateFlow<String?>
}
