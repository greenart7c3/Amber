package com.greenart7c3.nostrsigner.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.backup.BackupApplication
import com.greenart7c3.nostrsigner.common.backup.BackupDecryptResult
import com.greenart7c3.nostrsigner.common.backup.BackupInspectionResult
import com.greenart7c3.nostrsigner.common.backup.DecryptedBackupAccount
import com.greenart7c3.nostrsigner.common.backup.ParsedBackupFile
import com.greenart7c3.nostrsigner.common.backup.decryptBackupFile
import com.greenart7c3.nostrsigner.common.backup.isBackupApplicationExpired
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.backup_accounts_found
import com.greenart7c3.nostrsigner.commonsui.backup_decrypting
import com.greenart7c3.nostrsigner.commonsui.backup_error_empty
import com.greenart7c3.nostrsigner.commonsui.backup_error_invalid_format
import com.greenart7c3.nostrsigner.commonsui.backup_error_read_failed
import com.greenart7c3.nostrsigner.commonsui.backup_error_too_large
import com.greenart7c3.nostrsigner.commonsui.backup_error_unsupported_version
import com.greenart7c3.nostrsigner.commonsui.backup_error_wrong_password
import com.greenart7c3.nostrsigner.commonsui.backup_partial_warning
import com.greenart7c3.nostrsigner.commonsui.backup_restoring
import com.greenart7c3.nostrsigner.commonsui.restore_failed
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.RelayClient
import com.greenart7c3.nostrsigner.service.AccountExportService
import com.greenart7c3.nostrsigner.service.AndroidFileInspectResult
import com.greenart7c3.nostrsigner.service.AndroidRestoreSelection
import com.greenart7c3.nostrsigner.service.AndroidRestoreSummary
import com.vitorpamplona.crypto.random.RandomInstance
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip06KeyDerivation.Bip39Mnemonics
import com.vitorpamplona.quartz.nip06KeyDerivation.Nip06
import com.vitorpamplona.quartz.nip19Bech32.bech32.bechToBytes
import com.vitorpamplona.quartz.nip49PrivKeyEnc.Nip49
import com.vitorpamplona.quartz.utils.Hex
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource

fun parseLoginKey(key: String, password: String, accountIndex: Long = 0): Pair<KeyPair?, String> = try {
    val keyPair = when {
        key.startsWith("ncryptsec") -> KeyPair(Hex.decode(Nip49().decrypt(key, password)))
        key.startsWith("nsec") -> KeyPair(privKey = key.bechToBytes())
        key.contains(" ") && Nip06().isValidMnemonic(key) -> KeyPair(privKey = Nip06().privateKeyFromMnemonic(key, accountIndex))
        else -> KeyPair(Hex.decode(key))
    }
    Pair(keyPair, "")
} catch (e: Exception) {
    Pair(null, e.message ?: "Unknown error")
}

internal fun normalizeKeyInput(text: String): String = text.filter { it.code in 33..126 || it.code == 32 }.lowercase().trim()

class AddKeyViewModel(
    private val appScope: CoroutineScope,
) : ViewModel() {
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow("")
    val error: StateFlow<String> = _error.asStateFlow()

    private var checkedKeyUntilLogin: KeyPair? = null

    fun showError(message: String) {
        _error.value = message
    }

    fun submitKey(input: String, password: String, onValid: () -> Unit) = check(normalizeKeyInput(input), password, 0, onValid)

    fun submitMnemonic(words: List<String>, accountIndex: Int, onValid: () -> Unit) = check(words.joinToString(" "), "", accountIndex.toLong(), onValid)

    private fun check(key: String, password: String, accountIndex: Long, onValid: () -> Unit) {
        _isLoading.value = true
        viewModelScope.launch(Dispatchers.Default) {
            val (parsed, reason) = parseLoginKey(key, password, accountIndex)
            _isLoading.value = false
            if (parsed == null) {
                _error.value = reason
            } else {
                checkedKeyUntilLogin = parsed
                withContext(Dispatchers.Main) { onValid() }
            }
        }
    }

    fun login(setup: ConnectionSetup, onLogin: suspend (KeyPair, ConnectionSetup) -> Unit, onFinish: () -> Unit) {
        val checked = checkedKeyUntilLogin ?: return
        _isLoading.value = true
        appScope.launch {
            onLogin(checked, setup)
            checkedKeyUntilLogin = null
            _isLoading.value = false
            withContext(Dispatchers.Main) { onFinish() }
        }
    }

    companion object {
        fun factory(appScope: CoroutineScope): ViewModelProvider.Factory = viewModelFactory {
            initializer { AddKeyViewModel(appScope) }
        }
    }
}

class NewKey(val seedWords: Set<String>, val keyPair: KeyPair)

internal fun generateNewKey(): NewKey {
    var seedWords = setOf<String>()
    while (seedWords.size < 12) {
        seedWords = Bip39Mnemonics.toMnemonics(RandomInstance.bytes(16)).toSet()
    }
    return NewKey(seedWords, KeyPair(privKey = Nip06().privateKeyFromMnemonic(seedWords.joinToString(" "))))
}

class SignUpViewModel(
    private val appScope: CoroutineScope,
) : ViewModel() {
    private val _newKey = MutableStateFlow<NewKey?>(null)
    val newKey: StateFlow<NewKey?> = _newKey.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.Default) { _newKey.value = generateNewKey() }
    }

    fun create(setup: ConnectionSetup, name: String, onCreate: suspend (ConnectionSetup, Set<String>, String) -> Unit, onFinish: () -> Unit) {
        val key = _newKey.value ?: return
        _newKey.value = null
        appScope.launch {
            onCreate(setup, key.seedWords, name)
            withContext(Dispatchers.Main) { onFinish() }
        }
    }

    companion object {
        fun factory(appScope: CoroutineScope): ViewModelProvider.Factory = viewModelFactory {
            initializer { SignUpViewModel(appScope) }
        }
    }
}

data class BackupUiText(
    val resource: StringResource,
    val args: List<Any> = emptyList(),
)

data class AndroidAccountRestoreItem(
    val decrypted: DecryptedBackupAccount,
    val alreadyExists: Boolean,
    val activeApps: List<BackupApplication>,
)

class AccountImportViewModel(
    private val appContext: Context,
    private val appScope: CoroutineScope,
) : ViewModel() {
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _progress = MutableStateFlow<BackupUiText?>(null)
    val progress: StateFlow<BackupUiText?> = _progress.asStateFlow()

    private val _statusMessage = MutableStateFlow<BackupUiText?>(null)
    val statusMessage: StateFlow<BackupUiText?> = _statusMessage.asStateFlow()

    private val _errorMessage = MutableStateFlow<BackupUiText?>(null)
    val errorMessage: StateFlow<BackupUiText?> = _errorMessage.asStateFlow()

    private val _parsedFile = MutableStateFlow<ParsedBackupFile?>(null)
    val parsedFile: StateFlow<ParsedBackupFile?> = _parsedFile.asStateFlow()

    private val _decryptedItems = MutableStateFlow<List<AndroidAccountRestoreItem>?>(null)
    val decryptedItems: StateFlow<List<AndroidAccountRestoreItem>?> = _decryptedItems.asStateFlow()

    private val _partialFailedLines = MutableStateFlow<List<Int>>(emptyList())
    val partialFailedLines: StateFlow<List<Int>> = _partialFailedLines.asStateFlow()

    fun inspectUri(uri: Uri) {
        clearDecrypted()
        _parsedFile.value = null
        _statusMessage.value = null
        _errorMessage.value = null
        _isLoading.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val inspected = AccountExportService.inspectBackupUri(appContext, uri)
            applyInspection(inspected)
            _isLoading.value = false
        }
    }

    internal fun applyInspection(inspected: AndroidFileInspectResult) {
        when (inspected) {
            is AndroidFileInspectResult.ReadFailed -> {
                _errorMessage.value = BackupUiText(Res.string.backup_error_read_failed, listOf(inspected.message))
            }
            is AndroidFileInspectResult.Inspected -> when (val result = inspected.result) {
                is BackupInspectionResult.Ready -> {
                    _parsedFile.value = result.parsed
                    _statusMessage.value = BackupUiText(Res.string.backup_accounts_found, listOf(result.parsed.lines.size, inspected.displayName))
                }
                BackupInspectionResult.Empty -> _errorMessage.value = BackupUiText(Res.string.backup_error_empty)
                is BackupInspectionResult.TooLarge -> _errorMessage.value = BackupUiText(Res.string.backup_error_too_large)
                is BackupInspectionResult.UnsupportedVersion ->
                    _errorMessage.value = BackupUiText(Res.string.backup_error_unsupported_version, listOf(result.version))
                BackupInspectionResult.UnsupportedFormat -> _errorMessage.value = BackupUiText(Res.string.backup_error_invalid_format)
            }
        }
    }

    fun decrypt(password: String) {
        val parsed = _parsedFile.value ?: return
        _isLoading.value = true
        _errorMessage.value = null
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val result = decryptBackupFile(parsed, password) { current, total ->
                    _progress.value = BackupUiText(Res.string.backup_decrypting, listOf(current, total))
                }
                applyDecryptResult(result)
            } finally {
                _progress.value = null
                _isLoading.value = false
            }
        }
    }

    internal fun applyDecryptResult(result: BackupDecryptResult) {
        when (result) {
            is BackupDecryptResult.Success -> {
                clearDecrypted()
                val now = TimeUtils.now()
                val existingNpubs = SavedAccounts.all(appContext).mapTo(mutableSetOf()) { it.npub }
                _decryptedItems.value = result.accounts.map { account ->
                    val apps = account.applications?.applications.orEmpty()
                        .filterNot { it.key.isBlank() || isBackupApplicationExpired(it, now) }
                    AndroidAccountRestoreItem(
                        decrypted = account,
                        alreadyExists = account.npub in existingNpubs,
                        activeApps = apps,
                    )
                }
                _partialFailedLines.value = result.failedLines
            }
            BackupDecryptResult.WrongPassword -> {
                _errorMessage.value = BackupUiText(Res.string.backup_error_wrong_password)
            }
            is BackupDecryptResult.Failed -> {
                _errorMessage.value = BackupUiText(Res.string.backup_partial_warning, listOf(result.failedLines.joinToString(", ")))
            }
        }
    }

    fun restore(
        selections: List<AndroidRestoreSelection>,
        accountRepository: AccountRepository,
        relayClient: RelayClient,
        onComplete: (hadAccounts: Boolean, summary: AndroidRestoreSummary) -> Unit,
    ) {
        if (selections.isEmpty()) return
        _isLoading.value = true
        _errorMessage.value = null
        _progress.value = BackupUiText(Res.string.backup_restoring)
        appScope.launch {
            try {
                val hadAccounts = AccountStorage.all(appContext).isNotEmpty()
                val summary = AccountExportService.restoreSelectedAccounts(
                    context = appContext,
                    scope = appScope,
                    selections = selections,
                    accountRepository = accountRepository,
                    relayClient = relayClient,
                )
                reset()
                withContext(Dispatchers.Main) {
                    onComplete(hadAccounts, summary)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _errorMessage.value = BackupUiText(Res.string.restore_failed, listOf(e.message ?: "Unknown error"))
            } finally {
                _progress.value = null
                _isLoading.value = false
            }
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun clearDecrypted() {
        _decryptedItems.value.orEmpty().forEach { it.decrypted.wipe() }
        _decryptedItems.value = null
        _partialFailedLines.value = emptyList()
    }

    fun reset() {
        clearDecrypted()
        _parsedFile.value = null
        _statusMessage.value = null
        _errorMessage.value = null
        _progress.value = null
    }

    override fun onCleared() {
        clearDecrypted()
    }

    companion object {
        fun factory(appContext: Context, appScope: CoroutineScope): ViewModelProvider.Factory = viewModelFactory {
            initializer { AccountImportViewModel(appContext, appScope) }
        }
    }
}
