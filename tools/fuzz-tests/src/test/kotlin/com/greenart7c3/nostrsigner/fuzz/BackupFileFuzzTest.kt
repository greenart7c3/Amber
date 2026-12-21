package com.greenart7c3.nostrsigner.fuzz

import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest
import com.greenart7c3.nostrsigner.common.backup.AccountExportData
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.common.backup.hasSensitivePermissions
import com.greenart7c3.nostrsigner.common.backup.inspectBackupFile
import com.greenart7c3.nostrsigner.common.backup.partitionDesktopCompatibleApps
import kotlinx.serialization.SerializationException

class BackupFileFuzzTest {
    @FuzzTest
    fun fuzzBackupFile(data: FuzzedDataProvider) {
        val now = data.consumeLong(0L, Long.MAX_VALUE / 2)
        val raw = data.consumeRemainingAsString()

        inspectBackupFile(raw)

        try {
            AccountExportData.fromJson(raw)
        } catch (_: SerializationException) {
        } catch (_: IllegalArgumentException) {
        }

        try {
            val payload = BackupPayload.fromJson(raw)
            val partition = partitionDesktopCompatibleApps(payload.applications, "a".repeat(64), now)
            partition.compatible.forEach { app -> hasSensitivePermissions(app, now) }
        } catch (_: SerializationException) {
        } catch (_: IllegalArgumentException) {
        }
    }
}
