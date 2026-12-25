package com.greenart7c3.nostrsigner.service

import android.app.Activity
import android.app.Activity.RESULT_OK
import android.content.Context
import android.content.Intent
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildConfig
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.LogEntity
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

object ProxyIntentHandler {
    private const val ACCEPT_ALL_SIGN_POLICY = 2

    private lateinit var settingsStore: SettingsStore
    private lateinit var accountRepository: AccountRepository
    private lateinit var appScope: CoroutineScope
    private lateinit var mainActivity: () -> Activity?
    internal var certResolver: CallerCertResolver = CallerCertVerifier

    fun install(
        settings: SettingsStore,
        accounts: AccountRepository,
        scope: CoroutineScope,
        mainActivity: () -> Activity?,
    ) {
        settingsStore = settings
        accountRepository = accounts
        appScope = scope
        this.mainActivity = mainActivity
    }

    suspend fun handle(
        context: Context,
        account: Account,
        intentData: IntentData,
        packageName: String?,
    ): Boolean {
        if (packageName.isNullOrBlank()) return false
        val proxyAccount = resolveTargetProxyAccount(context, account, intentData) ?: return false
        if (isGetPublicKeyForDifferentAccount(proxyAccount, intentData)) return false
        if (intentData.type == SignerType.NIP44_V3_ENCRYPT || intentData.type == SignerType.NIP44_V3_DECRYPT) {
            deliverProxyRejection(intentData)
            return true
        }
        val certPin = verifyProxyCallerCert(context, proxyAccount, packageName)
        return if (certPin == null) {
            handleUnverifiedProxyCert(intentData)
        } else {
            forwardVerifiedProxyRequest(context, proxyAccount, intentData, packageName, certPin)
        }
    }

    private fun handleUnverifiedProxyCert(intentData: IntentData): Boolean {
        if (intentData.type != SignerType.PING) return false
        deliverProxyRejection(intentData)
        return true
    }

    private suspend fun forwardVerifiedProxyRequest(
        context: Context,
        proxyAccount: Account,
        intentData: IntentData,
        packageName: String,
        certPin: String,
    ): Boolean {
        if (isBlockedByAuthWhitelist(intentData.event, settingsStore.settings.authWhitelist)) {
            recordRejectedHistory(proxyAccount, packageName, intentData)
            deliverProxyRejection(intentData)
            return true
        }
        return try {
            val result = executeProxyRequest(proxyAccount, intentData) ?: return false
            registerProxyApp(context, proxyAccount, packageName, intentData, certPin)
            deliverProxyResult(packageName, proxyAccount, intentData, result.first, result.second)
            true
        } catch (e: Exception) {
            AmberLog.e(Amber.TAG, "Bunker proxy intent forwarding failed", e)
            logProxyError(proxyAccount, packageName, e)
            deliverProxyRejection(intentData)
            true
        }
    }

    private suspend fun verifyProxyCallerCert(
        context: Context,
        account: Account,
        packageName: String,
    ): String? {
        val storedPin = accountRepository.daos(account.npub).applicationDao.getByKey(packageName)?.application?.signingCertHash
        val installed = certResolver.resolveInstalledSigners(context, packageName)
        return when (val result = CallerCertVerifier.verifyPin(storedPin, installed)) {
            CertVerificationResult.NotPinned -> installed?.canonicalPin.orEmpty()
            CertVerificationResult.Match -> storedPin.orEmpty()
            is CertVerificationResult.Unpinned -> result.newPin
            is CertVerificationResult.Rotated -> result.newPin
            CertVerificationResult.Mismatch, CertVerificationResult.Unverifiable -> {
                AmberLog.w(
                    Amber.TAG,
                    "Blocking proxy intent passthrough for $packageName due to signing certificate ${result::class.simpleName}",
                )
                null
            }
        }
    }

    private fun resolveTargetProxyAccount(
        context: Context,
        account: Account,
        intentData: IntentData,
    ): Account? {
        val requested = intentData.currentAccount
        if (requested.isNotBlank() && requested != account.npub && requested != account.hexKey) {
            val targetNpub = parsePubKey(requested) ?: return null
            return AccountStorage.loadSync(context, targetNpub)?.takeIf { it.isProxy }
        }
        return account.takeIf { it.isProxy }
    }

    private fun isGetPublicKeyForDifferentAccount(account: Account, intentData: IntentData): Boolean {
        if (intentData.type != SignerType.GET_PUBLIC_KEY) return false
        val requested = intentData.currentAccount
        return requested.isNotBlank() && requested != account.npub && requested != account.hexKey
    }

    private suspend fun executeProxyRequest(
        account: Account,
        intentData: IntentData,
    ): Pair<String, String>? = when (intentData.type) {
        SignerType.GET_PUBLIC_KEY -> Pair("", account.hexKey)
        SignerType.PING -> Pair("", "pong")
        SignerType.SIGN_EVENT -> signEventRemotely(account, intentData)
        SignerType.SIGN_PSBT -> account.signPsbt(intentData.data).let { Pair(it, it) }
        else -> executeCryptoRequest(account, intentData)
    }

    private suspend fun executeCryptoRequest(
        account: Account,
        intentData: IntentData,
    ): Pair<String, String>? {
        val result = when (intentData.type) {
            SignerType.NIP04_ENCRYPT -> account.crypto.nip04Encrypt(intentData.data, intentData.pubKey)
            SignerType.NIP44_ENCRYPT -> account.crypto.nip44Encrypt(intentData.data, intentData.pubKey)
            SignerType.NIP04_DECRYPT -> account.crypto.nip04Decrypt(intentData.data, intentData.pubKey)
            SignerType.NIP44_DECRYPT -> account.crypto.nip44Decrypt(intentData.data, intentData.pubKey)
            SignerType.DECRYPT_ZAP_EVENT -> account.decryptZapEvent(intentData.data) ?: return null
            else -> return null
        }
        return Pair(result, result)
    }

    private fun signEventRemotely(
        account: Account,
        intentData: IntentData,
    ): Pair<String, String>? {
        val unsigned = intentData.event ?: return null
        val signed = account.signSync<Event>(
            createdAt = unsigned.createdAt,
            kind = unsigned.kind,
            tags = unsigned.tags,
            content = unsigned.content,
        )
        return Pair(signed.toJson(), signed.sig)
    }

    private suspend fun registerProxyApp(
        context: Context,
        account: Account,
        packageName: String,
        intentData: IntentData,
        certPin: String,
    ) {
        val daos = accountRepository.daos(account.npub)
        val existing = daos.applicationDao.getByKey(packageName)
        val application = if (existing == null) {
            newProxyApplication(context, account, packageName, certPin)
        } else {
            val effectivePin = certPin.ifEmpty { existing.application.signingCertHash }
            existing.copy(
                application = existing.application.copy(
                    isConnected = true,
                    signPolicy = ACCEPT_ALL_SIGN_POLICY,
                    signingCertHash = effectivePin,
                ),
            )
        }
        if (application.permissions.none { it.type == intentData.type.toString() && it.kind == null }) {
            application.permissions.add(
                ApplicationPermissionsEntity(
                    null,
                    packageName,
                    intentData.type.toString(),
                    null,
                    true,
                    RememberType.ALWAYS.screenCode,
                    Long.MAX_VALUE / 1000,
                    0,
                ),
            )
        }
        daos.permissionWriteDao.insertApplicationWithPermissions(application)
        IntentUtils.persistNativeAppMetadata(context, account, packageName)
    }

    private fun newProxyApplication(
        context: Context,
        account: Account,
        packageName: String,
        certPin: String,
    ): ApplicationWithPermissions {
        val localAppName = runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            sanitizeAppName(context.packageManager.getApplicationLabel(info).toString())
        }.getOrNull()
        return ApplicationWithPermissions(
            application = ApplicationEntity(
                key = packageName,
                name = localAppName ?: "",
                relays = emptyList(),
                url = "",
                icon = "",
                description = "",
                pubKey = account.hexKey,
                isConnected = true,
                secret = "",
                useSecret = false,
                signPolicy = ACCEPT_ALL_SIGN_POLICY,
                closeApplication = true,
                deleteAfter = 0L,
                lastUsed = TimeUtils.now(),
                signingCertHash = certPin,
            ),
            permissions = mutableListOf(),
        )
    }

    private fun deliverProxyResult(
        packageName: String,
        account: Account,
        intentData: IntentData,
        event: String,
        value: String,
    ) {
        val intent = Intent()
        intent.putExtra("signature", value)
        intent.putExtra("result", value)
        intent.putExtra("id", intentData.id)
        intent.putExtra("event", event)
        if (intentData.type == SignerType.GET_PUBLIC_KEY) {
            intent.putExtra("package", BuildConfig.APPLICATION_ID)
        }
        mainActivity()?.setResult(RESULT_OK, intent)
        if (!settingsStore.settings.privacyMode) {
            val historyContent = IntentResponse.historyContent(intentData, accepted = true, event = event, value = value)
            val entry = IntentResponse.historyEntry(intentData, packageName, intentData.event?.kind, accepted = true, content = historyContent)
            appScope.launch {
                accountRepository.getHistoryDatabase(account.npub).dao().addHistory(listOf(entry), account.npub)
            }
        }
        finishActivity()
    }

    private fun recordRejectedHistory(
        account: Account,
        packageName: String,
        intentData: IntentData,
    ) {
        if (settingsStore.settings.privacyMode) return
        val historyContent = IntentResponse.historyContent(intentData, accepted = false, event = "", value = "")
        val entry = IntentResponse.historyEntry(intentData, packageName, intentData.event?.kind, accepted = false, content = historyContent)
        appScope.launch {
            accountRepository.getHistoryDatabase(account.npub).dao().addHistory(listOf(entry), account.npub)
        }
    }

    private fun deliverProxyRejection(intentData: IntentData) {
        mainActivity()?.setResult(
            RESULT_OK,
            Intent()
                .putExtra("rejected", true)
                .putExtra("id", intentData.id),
        )
        finishActivity()
    }

    private fun logProxyError(
        account: Account,
        packageName: String,
        e: Exception,
    ) {
        if (settingsStore.settings.privacyMode) return
        appScope.launch {
            accountRepository.getLogDatabase(account.npub).dao().insertLogIfEnabled(
                LogEntity(
                    0,
                    packageName,
                    "bunker proxy intent",
                    e.message ?: "unknown error",
                    System.currentTimeMillis(),
                ),
            )
        }
    }

    private fun finishActivity() {
        mainActivity()?.let {
            it.intent = null
            it.finishAndRemoveTask()
        }
    }
}
