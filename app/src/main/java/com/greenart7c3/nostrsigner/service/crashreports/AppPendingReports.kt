package com.greenart7c3.nostrsigner.service.crashreports

import com.greenart7c3.nostrsigner.data.PendingReports
import kotlinx.coroutines.flow.MutableStateFlow

class AppPendingReports : PendingReports {
    override var pendingCrashReport: String? = null

    override val pendingTranslationReport = MutableStateFlow<String?>(null)

    override fun clearPendingCrashReport() {
        pendingCrashReport = null
    }
}
