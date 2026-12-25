package com.greenart7c3.nostrsigner.service

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.backup.AccountExportData
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupInspectionResult
import com.greenart7c3.nostrsigner.common.backup.BackupPasswordError
import com.greenart7c3.nostrsigner.common.backup.BackupPayload
import com.greenart7c3.nostrsigner.common.backup.DecryptedBackupAccount
import com.greenart7c3.nostrsigner.common.backup.MAX_BACKUP_FILE_BYTES
import com.greenart7c3.nostrsigner.common.backup.MIN_BACKUP_PASSWORD_LENGTH
import com.greenart7c3.nostrsigner.common.backup.inspectBackupFile
import com.greenart7c3.nostrsigner.common.backup.isBackupApplicationExpired
import com.greenart7c3.nostrsigner.common.backup.isValidRecoveryPhrase
import com.greenart7c3.nostrsigner.common.backup.recoveryPhraseMatchesKey
import com.greenart7c3.nostrsigner.common.backup.sanitizeBackupAppForRestore
import com.greenart7c3.nostrsigner.common.backup.validateEncryptionPassword
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.importing_account
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.models.Account
import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.Nip01Crypto
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import com.vitorpamplona.quartz.utils.Hex
import com.vitorpamplona.quartz.utils.TimeUtils
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

sealed interface AndroidFileInspectResult {
    data class Inspected(val displayName: String, val result: BackupInspectionResult) : AndroidFileInspectResult
    data class ReadFailed(val message: String) : AndroidFileInspectResult
}

data class AndroidRestoreSelection(
    val account: DecryptedBackupAccount,
    val applications: List<BackupApplication>,
)

data class AndroidRestoreSummary(
    val accountsRestored: Int,
    val applicationsRestored: Int,
    val permissionsRestored: Int,
    val restoredAppsNpubs: Set<String>,
)

object AccountExportService {
    fun inspectBackupUri(context: Context, uri: Uri): AndroidFileInspectResult {
        val displayName = resolveDisplayName(context, uri)
        return try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return AndroidFileInspectResult.ReadFailed("Could not open file")
            stream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_BACKUP_FILE_BYTES) {
                        return AndroidFileInspectResult.Inspected(
                            displayName,
                            BackupInspectionResult.TooLarge(total, MAX_BACKUP_FILE_BYTES),
                        )
                    }
                    out.write(buffer, 0, read)
                }
                val content = out.toString(Charsets.UTF_8.name())
                AndroidFileInspectResult.Inspected(displayName, inspectBackupFile(content, total))
            }
        } catch (e: Exception) {
            AmberLog.e("Amber", "Failed to inspect backup file", e)
            AndroidFileInspectResult.ReadFailed(e.message ?: "Unknown error")
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        return queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty().ifBlank { "backup" }
    }

    suspend fun restoreSelectedAccounts(
        context: Context,
        scope: CoroutineScope,
        selections: List<AndroidRestoreSelection>,
        accountRepository: AccountRepository,
        relayClient: RelayClient,
    ): AndroidRestoreSummary = withContext(Dispatchers.IO) {
        var accountsRestored = 0
        var appsRestored = 0
        var permissionsRestored = 0
        val restoredAppsNpubs = mutableSetOf<String>()

        selections.forEach { selection ->
            val decrypted = selection.account
            val privKeyBytes = decrypted.privKeyCopy()
            val privKeyHex = privKeyBytes.toHexKey()
            if (decrypted.npubMismatchedMetadata) {
                AmberLog.e("Amber", "Backup metadata npub did not match the restored key ${decrypted.npub}; trusting the key")
            }
            val account = Account(
                name = MutableStateFlow(decrypted.name),
                picture = MutableStateFlow(decrypted.picture),
                signPolicy = decrypted.signPolicy,
                didBackup = decrypted.didBackup,
                signer = NostrSignerInternal(KeyPair(privKeyBytes)),
                scope = scope,
                appContext = context,
            )
            SavedAccounts.switchTo(context, account.npub)
            AccountStorage.login(context, account, decrypted.hexKey, privKeyHex, decrypted.seedWords)
            accountsRestored++

            val validApps = selection.applications.filterNot { it.key.isBlank() }
            if (validApps.isNotEmpty()) {
                val sanitized = validApps.map { sanitizeBackupAppForRestore(it, account.hexKey) }
                val restoreResult = ApplicationBackupRestore.restoreFromPayload(
                    npub = account.npub,
                    payload = BackupPayload(applications = sanitized),
                    accountRepository = accountRepository,
                    relayClient = relayClient,
                )
                if (restoreResult is RestoreResult.Success) {
                    appsRestored += restoreResult.apps
                    permissionsRestored += restoreResult.permissions
                    restoredAppsNpubs.add(account.npub)
                }
            }
        }

        selections.forEach { it.account.wipe() }

        AndroidRestoreSummary(
            accountsRestored = accountsRestored,
            applicationsRestored = appsRestored,
            permissionsRestored = permissionsRestored,
            restoredAppsNpubs = restoredAppsNpubs,
        )
    }

    internal suspend fun decryptExportedSeedWords(
        account: Account,
        encryptedSeedWords: String?,
        expectedPrivKeyHex: String? = null,
    ): String? {
        if (encryptedSeedWords.isNullOrBlank()) return null

        val seedWords = try {
            account.crypto.nip44Decrypt(encryptedSeedWords, account.hexKey)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AmberLog.e("Amber", "Backup seed words could not be decrypted; importing the account without them", e)
            return null
        }
        if (!isValidRecoveryPhrase(seedWords)) {
            AmberLog.e("Amber", "Backup seed words are not a valid mnemonic; importing the account without them")
            return null
        }
        if (expectedPrivKeyHex != null && !recoveryPhraseMatchesKey(seedWords, expectedPrivKeyHex)) {
            AmberLog.e("Amber", "Backup seed words derive a different key; importing the account without them")
            return null
        }
        return seedWords
    }

    suspend fun exportPerAccountNcryptsec(
        context: Context,
        password: String,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<List<Pair<String, String>>> = withContext(Dispatchers.IO) {
        when (validateEncryptionPassword(password)) {
            BackupPasswordError.REQUIRED -> return@withContext Result.failure(IllegalArgumentException("Password is required"))
            BackupPasswordError.TOO_SHORT -> return@withContext Result.failure(
                IllegalArgumentException("Password must be at least $MIN_BACKUP_PASSWORD_LENGTH characters"),
            )
            else -> Unit
        }
        try {
            val accountInfos = SavedAccounts.all(context)
            val total = accountInfos.size
            if (total == 0) return@withContext Result.failure(Exception("No accounts to export"))

            val result = mutableListOf<Pair<String, String>>()
            accountInfos.forEachIndexed { index, info ->
                onProgress(index + 1, total)
                val account = AccountStorage.load(context, info.npub)
                if (account != null && !account.isProxy) {
                    result.add(info.npub to account.keyExport.nip49Encrypt(password))
                }
            }
            Result.success(result)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun importFromNcryptsec(
        context: Context,
        scope: CoroutineScope,
        content: String,
        password: String,
        onLoading: (isLoading: Boolean) -> Unit,
        onText: (text: String) -> Unit,
        onFinish: () -> Unit,
    ) {
        onLoading(true)
        try {
            content.lines().filter { it.isNotBlank() }.forEachIndexed { index, ncryptsec ->
                try {
                    onText(getStringBlocking(Res.string.importing_account, index + 1))
                    val privKey = Nip49().decrypt(ncryptsec, password)
                    val hexKey = Nip01Crypto.pubKeyCreate(Hex.decode(privKey))
                    val account = Account(
                        name = MutableStateFlow(""),
                        picture = MutableStateFlow(""),
                        signPolicy = 1,
                        didBackup = true,
                        signer = NostrSignerInternal(KeyPair(privKey.hexToByteArray())),
                        scope = scope,
                        appContext = context,
                    )
                    SavedAccounts.switchTo(context, hexKey.toNpub())
                    AccountStorage.login(context, account, hexKey.toHexKey(), privKey, null)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    AmberLog.e("Amber", "Error importing ncryptsec at index $index", e)
                }
            }
            onFinish()
        } finally {
            onText("")
            onLoading(false)
        }
    }

    suspend fun exportAllAccountsEncrypted(
        context: Context,
        password: String,
        accountRepository: AccountRepository? = null,
        includeApplications: Boolean = false,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val accountInfos = SavedAccounts.all(context)
            val totalAccounts = accountInfos.size

            if (totalAccounts == 0) {
                return@withContext Result.failure(Exception("No accounts to export"))
            }

            val data = StringBuilder()
            accountInfos.forEachIndexed { index, accountInfo ->
                onProgress(index + 1, totalAccounts)

                val account = AccountStorage.load(context, accountInfo.npub)
                if (account != null && !account.isProxy) {
                    val exportData = accountToExportData(account, password, accountRepository, includeApplications)
                    data.append(AccountExportData.toJson(exportData)).append('\n')
                }
            }

            Result.success(data.toString())
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    private suspend fun accountToExportData(
        account: Account,
        password: String,
        accountRepository: AccountRepository?,
        includeApplications: Boolean,
    ): AccountExportData {
        val storedSeedWords = account.keyExport.seedWords()
        val seedWords = if (storedSeedWords.isNotBlank() && isValidRecoveryPhrase(storedSeedWords)) storedSeedWords else ""
        val encryptedSeedWords = if (seedWords.isNotBlank()) account.crypto.nip44Encrypt(seedWords, account.hexKey) else ""
        val encryptedNsec = account.keyExport.nip49Encrypt(password)
        val encryptedApplications = if (includeApplications && accountRepository != null) {
            val now = TimeUtils.now()
            val payload = ApplicationBackupPayloads.buildPayload(account, accountRepository.daos(account.npub))
            val activeApps = payload.applications.filterNot { isBackupApplicationExpired(it, now) }
            if (activeApps.isNotEmpty()) {
                ApplicationBackupPayloads.encryptPayload(payload.copy(applications = activeApps), account)
            } else {
                null
            }
        } else {
            null
        }

        return AccountExportData(
            npub = account.npub,
            name = account.name.value,
            nsec = encryptedNsec,
            signPolicy = account.signPolicy,
            picture = account.picture.value,
            didBackup = account.didBackup,
            seedWords = encryptedSeedWords,
            applications = encryptedApplications,
        )
    }
}
