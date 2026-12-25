package com.greenart7c3.nostrsigner.common.backup

import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.signers.NostrSignerInternal
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import kotlinx.coroutines.CancellationException

enum class BackupPasswordError {
    REQUIRED,
    TOO_SHORT,
    MISMATCH,
}

fun validateEncryptionPassword(password: String): BackupPasswordError? = when {
    password.isBlank() -> BackupPasswordError.REQUIRED
    password.length < MIN_BACKUP_PASSWORD_LENGTH -> BackupPasswordError.TOO_SHORT
    else -> null
}

fun validateBackupPassword(password: String, confirmation: String): BackupPasswordError? = validateEncryptionPassword(password)
    ?: if (password != confirmation) BackupPasswordError.MISMATCH else null

fun backupFilename(timestamp: String): String = "amber_backup_$timestamp.jsonl"

enum class BackupFileFormat {
    JSONL,
    NCRYPTSEC,
}

data class ParsedBackupLine(
    val lineNumber: Int,
    val entry: AccountExportData? = null,
    val ncryptsec: String? = null,
) {
    val encryptedSecret: String get() = entry?.nsec ?: ncryptsec.orEmpty()
}

data class ParsedBackupFile(
    val format: BackupFileFormat,
    val lines: List<ParsedBackupLine>,
    val invalidLines: List<Int> = emptyList(),
)

sealed interface BackupInspectionResult {
    data class Ready(val parsed: ParsedBackupFile) : BackupInspectionResult
    data object Empty : BackupInspectionResult
    data class TooLarge(val byteLength: Long, val maxBytes: Long) : BackupInspectionResult
    data class UnsupportedVersion(val version: String) : BackupInspectionResult
    data object UnsupportedFormat : BackupInspectionResult
}

class DecryptedBackupAccount(
    val npub: String,
    val hexKey: String,
    private val privKey: ByteArray,
    val name: String = "",
    val picture: String = "",
    val signPolicy: Int = SIGN_POLICY_MANUAL,
    val didBackup: Boolean = true,
    val seedWords: String? = null,
    val applications: BackupPayload? = null,
    val appDecryptFailed: Boolean = false,
    val npubMismatchedMetadata: Boolean = false,
) {
    fun privKeyCopy(): ByteArray = privKey.copyOf()

    fun wipe() {
        privKey.fill(0)
    }
}

sealed interface BackupDecryptResult {
    data class Success(
        val accounts: List<DecryptedBackupAccount>,
        val failedLines: List<Int> = emptyList(),
    ) : BackupDecryptResult {
        fun wipeAll() {
            accounts.forEach { it.wipe() }
        }
    }

    data object WrongPassword : BackupDecryptResult
    data class Failed(val failedLines: List<Int>) : BackupDecryptResult
}

fun inspectBackupFile(
    content: String,
    byteLength: Long = content.toByteArray(Charsets.UTF_8).size.toLong(),
): BackupInspectionResult {
    if (byteLength > MAX_BACKUP_FILE_BYTES) {
        return BackupInspectionResult.TooLarge(byteLength, MAX_BACKUP_FILE_BYTES)
    }
    val cleaned = content.removePrefix("\uFEFF")
    val numberedLines = cleaned.lines()
        .mapIndexed { index, raw -> (index + 1) to raw.trim() }
        .filter { (_, line) -> line.isNotEmpty() }
    if (numberedLines.isEmpty()) return BackupInspectionResult.Empty

    if (numberedLines.all { (_, line) -> line.startsWith("ncryptsec1") }) {
        val parsedLines = numberedLines.map { (lineNo, line) -> ParsedBackupLine(lineNumber = lineNo, ncryptsec = line) }
        return BackupInspectionResult.Ready(ParsedBackupFile(BackupFileFormat.NCRYPTSEC, parsedLines))
    }

    return inspectJsonlLines(numberedLines)
}

private fun inspectJsonlLines(numberedLines: List<Pair<Int, String>>): BackupInspectionResult {
    val validLines = mutableListOf<ParsedBackupLine>()
    val invalidLines = mutableListOf<Int>()
    var unsupportedVersion: String? = null

    numberedLines.forEach { (lineNo, line) ->
        val parsed = runCatching { AccountExportData.fromJson(line) }.getOrNull()
        when {
            parsed == null -> invalidLines.add(lineNo)
            parsed.version != BACKUP_FORMAT_VERSION -> {
                unsupportedVersion = unsupportedVersion ?: parsed.version
                invalidLines.add(lineNo)
            }
            !parsed.nsec.startsWith("ncryptsec1") -> invalidLines.add(lineNo)
            else -> validLines.add(ParsedBackupLine(lineNumber = lineNo, entry = parsed))
        }
    }

    return when {
        validLines.isNotEmpty() -> BackupInspectionResult.Ready(
            ParsedBackupFile(BackupFileFormat.JSONL, validLines, invalidLines),
        )
        unsupportedVersion != null -> BackupInspectionResult.UnsupportedVersion(unsupportedVersion)
        else -> BackupInspectionResult.UnsupportedFormat
    }
}

suspend fun decryptBackupFile(
    parsed: ParsedBackupFile,
    password: String,
    onProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
): BackupDecryptResult {
    val accounts = mutableListOf<DecryptedBackupAccount>()
    val seenNpubs = mutableSetOf<String>()
    val failedLines = mutableListOf<Int>()
    var decryptFailures = 0
    val total = parsed.lines.size

    try {
        parsed.lines.forEachIndexed { index, line ->
            onProgress(index + 1, total)
            val decrypted = decryptBackupLine(line, password)
            if (decrypted == null) {
                decryptFailures++
                failedLines.add(line.lineNumber)
            } else if (seenNpubs.add(decrypted.npub)) {
                accounts.add(decrypted)
            } else {
                decrypted.wipe()
            }
        }
    } catch (e: Throwable) {
        accounts.forEach { it.wipe() }
        throw e
    }

    val allFailedLines = (parsed.invalidLines + failedLines).sorted()
    return when {
        accounts.isNotEmpty() -> BackupDecryptResult.Success(accounts, allFailedLines)
        parsed.invalidLines.isEmpty() && decryptFailures == total -> BackupDecryptResult.WrongPassword
        else -> BackupDecryptResult.Failed(allFailedLines)
    }
}

private suspend fun decryptBackupLine(
    line: ParsedBackupLine,
    password: String,
): DecryptedBackupAccount? {
    val privKeyHex = try {
        Nip49().decrypt(line.encryptedSecret, password)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        return null
    }
    val privKeyBytes = try {
        privKeyHex.hexToByteArray()
    } catch (_: Exception) {
        return null
    }
    return buildDecryptedAccount(line.entry, privKeyHex, privKeyBytes)
}

private suspend fun buildDecryptedAccount(
    entry: AccountExportData?,
    privKeyHex: String,
    privKeyBytes: ByteArray,
): DecryptedBackupAccount? {
    return try {
        val keyPair = try {
            KeyPair(privKey = privKeyBytes)
        } catch (_: Exception) {
            privKeyBytes.fill(0)
            return null
        }
        val npub = keyPair.pubKey.toNpub()
        val hexKey = keyPair.pubKey.toHexKey()
        val signer = NostrSignerInternal(keyPair)
        val seedWords = decryptAndValidateSeedWords(entry?.seedWords, signer, privKeyHex)
        val rawApps = entry?.applications?.takeIf { it.isNotBlank() }
        val applications = if (rawApps != null) decryptBackupPayload(rawApps, privKeyBytes) else null
        val appDecryptFailed = rawApps != null && applications == null
        val signPolicy = normalizeSignPolicy(entry?.signPolicy ?: SIGN_POLICY_MANUAL)
        val metadataMismatch = entry != null && entry.npub.isNotBlank() && entry.npub != npub

        DecryptedBackupAccount(
            npub = npub,
            hexKey = hexKey,
            privKey = privKeyBytes,
            name = entry?.name.orEmpty(),
            picture = entry?.picture.orEmpty(),
            signPolicy = signPolicy,
            didBackup = entry?.didBackup ?: true,
            seedWords = seedWords,
            applications = applications,
            appDecryptFailed = appDecryptFailed,
            npubMismatchedMetadata = metadataMismatch,
        )
    } catch (e: Throwable) {
        privKeyBytes.fill(0)
        throw e
    }
}

suspend fun encodeAccountBackupEntry(
    privKey: ByteArray,
    name: String,
    picture: String?,
    signPolicy: Int,
    didBackup: Boolean,
    seedWords: String?,
    password: String,
    applications: BackupPayload? = null,
    exportDate: Long = System.currentTimeMillis() / 1000,
    logn: Int = Nip49.DEFAULT_LOG_N,
): AccountExportData {
    val copy = privKey.copyOf()
    return try {
        val keyPair = KeyPair(privKey = copy)
        val hexKey = keyPair.pubKey.toHexKey()
        val privHex = copy.toHexKey()
        val signer = NostrSignerInternal(keyPair)
        val validSeed = seedWords?.takeIf { it.isNotBlank() && isValidRecoveryPhrase(it) && recoveryPhraseMatchesKey(it, privHex) }
        val encryptedSeed = if (validSeed != null) signer.nip44Encrypt(validSeed, hexKey) else ""
        val encryptedNsec = Nip49().encrypt(privHex, password, logn = logn)
        val encryptedApps = applications?.let { encryptBackupPayload(it, copy) }

        AccountExportData(
            version = BACKUP_FORMAT_VERSION,
            exportDate = exportDate,
            npub = keyPair.pubKey.toNpub(),
            name = name,
            nsec = encryptedNsec,
            seedWords = encryptedSeed,
            signPolicy = normalizeSignPolicy(signPolicy),
            picture = picture,
            didBackup = didBackup,
            applications = encryptedApps,
        )
    } finally {
        copy.fill(0)
    }
}
