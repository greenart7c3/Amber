package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.backup.AccountExportData
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupInspectionResult
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.common.backup.BackupPermission
import com.greenart7c3.nostrsigner.common.backup.DecryptedBackupAccount
import com.greenart7c3.nostrsigner.common.backup.MAX_BACKUP_FILE_BYTES
import com.greenart7c3.nostrsigner.common.backup.encodeAccountBackupEntry
import com.greenart7c3.nostrsigner.common.backup.inspectBackupFile
import com.greenart7c3.nostrsigner.common.backup.partitionDesktopCompatibleApps
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class DesktopRestoreSelection(
    val account: DecryptedBackupAccount,
    val applications: List<BackupApplication>,
)

data class DesktopRestoreSummary(
    val accountsRestored: Int,
    val applicationsRestored: Int,
    val permissionsRestored: Int,
    val firstRestoredNpub: String?,
    val accountsWithoutEmbeddedApps: List<String>,
)

sealed interface DesktopFileInspectResult {
    data class Inspected(val file: File, val result: BackupInspectionResult) : DesktopFileInspectResult
    data class ReadFailed(val file: File, val message: String) : DesktopFileInspectResult
}

internal fun BackupApplication.toDesktopAppRecord(ownerHexKey: String): AppRecord = AppRecord(
    key = key,
    name = name,
    relays = relays,
    url = url,
    icon = icon,
    description = description,
    pubKey = ownerHexKey,
    isConnected = isConnected,
    secret = secret,
    useSecret = useSecret,
    signPolicy = signPolicy,
    deleteAfter = deleteAfter,
    lastUsed = lastUsed,
    localKey = localKey,
    transport = TRANSPORT_NIP46,
    socketSecretHash = "",
    notifyOnAutoSign = notifyOnAutoSign,
)

internal fun BackupPermission.toDesktopPermissionRecord(): AppPermissionRecord = AppPermissionRecord(
    type = type,
    kind = kind,
    acceptable = acceptable,
    rememberType = rememberType,
    acceptUntil = acceptUntil,
    rejectUntil = rejectUntil,
    relay = relay,
)

object DesktopAccountBackup {
    fun buildDesktopBackupPayload(npub: String, now: Long = TimeUtils.now()): BackupPayload {
        val entries = AmberDesktop.store(npub).apps.value
            .filterNot { it.app.isLocalSocket || it.app.isExpired(now) }
            .map { entry ->
                BackupApplication(
                    key = entry.app.key,
                    name = entry.app.name,
                    relays = entry.app.relays,
                    url = entry.app.url,
                    icon = entry.app.icon,
                    description = entry.app.description,
                    pubKey = entry.app.pubKey,
                    isConnected = entry.app.isConnected,
                    secret = entry.app.secret,
                    useSecret = entry.app.useSecret,
                    signPolicy = entry.app.signPolicy,
                    closeApplication = false,
                    deleteAfter = entry.app.deleteAfter,
                    lastUsed = entry.app.lastUsed,
                    localKey = entry.app.localKey,
                    notifyOnAutoSign = entry.app.notifyOnAutoSign,
                    permissions = entry.permissions.map { p ->
                        BackupPermission(
                            type = p.type,
                            kind = p.kind,
                            acceptable = p.acceptable,
                            rememberType = p.rememberType,
                            acceptUntil = p.acceptUntil,
                            rejectUntil = p.rejectUntil,
                            relay = p.relay,
                        )
                    },
                )
            }
        return BackupPayload(timestamp = now, applications = entries)
    }

    suspend fun exportAccountsToJsonl(
        npubs: List<String>,
        password: String,
        includeApplications: Boolean,
        now: Long = TimeUtils.now(),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        logn: Int = Nip49.DEFAULT_LOG_N,
    ): Result<String> = withContext(Dispatchers.Default) {
        if (PassphraseLock.isLocked()) {
            return@withContext Result.failure(DesktopKeyStore.LockedException())
        }
        val uniqueNpubs = npubs.distinct()
        if (uniqueNpubs.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No accounts selected"))
        }
        try {
            val out = StringBuilder()
            uniqueNpubs.forEachIndexed { index, npub ->
                onProgress(index + 1, uniqueNpubs.size)
                val line = encodeAccountLine(npub, password, includeApplications, now, logn)
                if (line != null) {
                    out.append(line).append('\n')
                }
            }
            if (out.isEmpty()) {
                Result.failure(IllegalStateException("No accounts could be exported"))
            } else {
                Result.success(out.toString())
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    private suspend fun encodeAccountLine(
        npub: String,
        password: String,
        includeApplications: Boolean,
        now: Long,
        logn: Int,
    ): String? {
        val account = AmberDesktop.account(npub) ?: return null
        val privKey = account.signer.keyPair.privKey ?: return null
        val record = AccountsStore.get(npub)
        val seedWords = AccountManager.seedWords(npub).takeIf { it.isNotBlank() }
        val payload = if (includeApplications) {
            buildDesktopBackupPayload(npub, now).takeIf { it.applications.isNotEmpty() }
        } else {
            null
        }
        val entry = encodeAccountBackupEntry(
            privKey = privKey,
            name = account.name.value,
            picture = record?.picture?.ifBlank { null },
            signPolicy = account.signPolicy,
            didBackup = true,
            seedWords = seedWords,
            password = password,
            applications = payload,
            exportDate = now,
            logn = logn,
        )
        return AccountExportData.toJson(entry)
    }

    fun markAccountsBackedUp(npubs: List<String>) {
        npubs.distinct().forEach { npub ->
            AmberDesktop.loadedAccount(npub)?.let { it.didBackup = true }
            AccountsStore.update(npub) { it.copy(didBackup = true) }
        }
    }

    fun writeBackupFile(file: File, content: String): Result<Unit> = runCatching {
        file.parentFile?.mkdirs()
        try {
            AppDirs.privateOutput(file).use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            AppDirs.restrictToOwner(file)
        } catch (e: Exception) {
            runCatching { file.delete() }
            throw e
        }
    }

    fun inspectFile(file: File): DesktopFileInspectResult {
        if (!file.exists() || !file.isFile || !file.canRead()) {
            return DesktopFileInspectResult.ReadFailed(file, "File cannot be read")
        }
        val byteLength = file.length()
        if (byteLength > MAX_BACKUP_FILE_BYTES) {
            return DesktopFileInspectResult.Inspected(
                file,
                BackupInspectionResult.TooLarge(byteLength, MAX_BACKUP_FILE_BYTES),
            )
        }
        return try {
            val content = file.readText(Charsets.UTF_8)
            DesktopFileInspectResult.Inspected(file, inspectBackupFile(content, byteLength))
        } catch (e: Exception) {
            DesktopFileInspectResult.ReadFailed(file, e.message ?: "Read error")
        }
    }

    suspend fun restoreSelected(
        selections: List<DesktopRestoreSelection>,
        setFirstAsCurrent: Boolean,
        now: Long = TimeUtils.now(),
        refreshProfiles: Boolean = true,
        updateFilters: Boolean = true,
    ): DesktopRestoreSummary {
        if (PassphraseLock.isLocked()) throw DesktopKeyStore.LockedException()
        var accountsRestored = 0
        var appsRestored = 0
        var permissionsRestored = 0
        var firstNpub: String? = null
        val accountsWithoutEmbeddedApps = mutableListOf<String>()

        selections.forEach { selection ->
            val decrypted = selection.account
            val restored = AccountManager.restoreAccount(
                keyPair = KeyPair(privKey = decrypted.privKeyCopy()),
                name = decrypted.name,
                picture = decrypted.picture,
                seedWords = decrypted.seedWords,
                signPolicy = decrypted.signPolicy,
                didBackup = decrypted.didBackup,
                setAsCurrent = setFirstAsCurrent && firstNpub == null,
            )
            if (firstNpub == null) firstNpub = restored.npub
            accountsRestored++

            val store = AmberDesktop.store(restored.npub)
            val compatible = partitionDesktopCompatibleApps(selection.applications, restored.hexKey, now).compatible
            compatible.forEach { app ->
                store.upsert(
                    AppWithPermissions(
                        app = app.toDesktopAppRecord(restored.hexKey),
                        permissions = app.permissions.map { it.toDesktopPermissionRecord() }.toMutableList(),
                    ),
                )
                appsRestored++
                permissionsRestored += app.permissions.size
            }
            if (decrypted.applications == null && !decrypted.appDecryptFailed) {
                accountsWithoutEmbeddedApps.add(restored.npub)
            }
            if (refreshProfiles) ProfileFetcher.refresh(restored.npub)
        }

        selections.forEach { it.account.wipe() }

        if (updateFilters && accountsRestored > 0) {
            AmberDesktop.engine.checkForNewRelaysAndUpdateAllFilters()
        }
        return DesktopRestoreSummary(
            accountsRestored = accountsRestored,
            applicationsRestored = appsRestored,
            permissionsRestored = permissionsRestored,
            firstRestoredNpub = firstNpub,
            accountsWithoutEmbeddedApps = accountsWithoutEmbeddedApps,
        )
    }
}
