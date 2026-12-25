package com.greenart7c3.nostrsigner.ui.components

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_MANUAL
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.response_delivery_failed
import com.greenart7c3.nostrsigner.commonsui.response_too_large_for_intent
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.HistoryEntity
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.IntentResultType
import com.greenart7c3.nostrsigner.models.Result
import com.greenart7c3.nostrsigner.models.encryptDecryptSignerTypes
import com.greenart7c3.nostrsigner.service.AmberUtils
import com.greenart7c3.nostrsigner.service.CallerCertResolver
import com.greenart7c3.nostrsigner.service.CallerCertVerifier
import com.greenart7c3.nostrsigner.service.CertVerificationResult
import com.greenart7c3.nostrsigner.service.EphemeralPayloadStore
import com.greenart7c3.nostrsigner.service.InstalledSigners
import com.greenart7c3.nostrsigner.service.IntentDeliveryPlan
import com.greenart7c3.nostrsigner.service.MultiEventScreenIntents
import com.greenart7c3.nostrsigner.service.RelayUrlUtils
import com.greenart7c3.nostrsigner.service.RemoteBunkerException
import com.greenart7c3.nostrsigner.service.closeActivity
import com.greenart7c3.nostrsigner.service.createResponseSpiller
import com.greenart7c3.nostrsigner.service.encryptOrDecryptIfNeeded
import com.greenart7c3.nostrsigner.service.finishActivitySafely
import com.greenart7c3.nostrsigner.service.isBlockedByAuthWhitelist
import com.greenart7c3.nostrsigner.service.model.AmberEvent
import com.greenart7c3.nostrsigner.service.planBatchResultExtras
import com.greenart7c3.nostrsigner.service.showResponseErrorDialog
import com.greenart7c3.nostrsigner.service.signEventIfNeeded
import com.greenart7c3.nostrsigner.service.signRememberType
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip57Zaps.ZapRequestEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import java.lang.ref.WeakReference
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class IntentMultiEventViewModel(
    private val appContext: Context,
    private val settingsStore: SettingsStore,
    private val accountRepository: AccountRepository,
    private val appScope: CoroutineScope,
    private val packageName: String?,
    private val account: Account,
    private val payloadStore: EphemeralPayloadStore = EphemeralPayloadStore(appScope),
    private val callerCertResolver: CallerCertResolver = CallerCertVerifier,
) : ViewModel() {
    val choices = RequestGroupChoices()
    private val seededKeys = mutableSetOf<String>()
    private val autoDeniedKeys = mutableSetOf<String>()
    private val _certificateMismatch = MutableStateFlow(false)
    val certificateMismatch: StateFlow<Boolean> = _certificateMismatch.asStateFlow()

    fun checkCertificateStatus(intents: List<IntentData>) {
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: run {
            _certificateMismatch.value = false
            return
        }
        val npubs = intents.map { batchAccountNpub(it.currentAccount, account.npub) }.ifEmpty { listOf(account.npub) }.distinct()
        appScope.launch(Dispatchers.IO) {
            val installed = callerCertResolver.resolveInstalledSigners(appContext, pkg)
            var mismatch = false
            npubs.forEach { npub ->
                val daos = accountRepository.daos(npub)
                val storedPin = daos.applicationDao.getByKey(pkg)?.application?.signingCertHash
                when (val result = CallerCertVerifier.verifyPin(storedPin, installed)) {
                    is CertVerificationResult.Unpinned -> daos.permissionMaintenanceDao.updateSigningCertHash(pkg, result.newPin)
                    is CertVerificationResult.Rotated -> daos.permissionMaintenanceDao.updateSigningCertHash(pkg, result.newPin)
                    CertVerificationResult.Mismatch -> mismatch = true
                    else -> Unit
                }
            }
            _certificateMismatch.value = mismatch
        }
    }

    fun initChoices(intents: List<IntentData>) {
        MultiEventScreenIntents.rememberType = RememberType.NEVER
        seededKeys.clear()
        autoDeniedKeys.clear()
        setCheckedOnlyForThisBatch(intents.associate { it.queueKey to !isBlocked(it) })
        intents.forEach { seededKeys.add(it.queueKey) }
    }

    fun syncBatch(intents: List<IntentData>) {
        val currentKeys = intents.mapTo(mutableSetOf()) { it.queueKey }
        pruneRemovedKeys(currentKeys)
        if (intents.isEmpty()) return
        if (seededKeys.isEmpty()) {
            initChoices(intents)
            return
        }
        val newArrivals = intents.filter { it.queueKey !in seededKeys }
        if (newArrivals.isNotEmpty()) {
            setCheckedOnlyForThisBatch(newArrivals.associate { it.queueKey to false })
            newArrivals.forEach {
                seededKeys.add(it.queueKey)
                autoDeniedKeys.add(it.queueKey)
            }
        }
    }

    fun setItemApproved(intent: IntentData, approve: Boolean) {
        setGroupApproved(listOf(intent), approve)
    }

    fun setGroupApproved(intents: List<IntentData>, approve: Boolean) {
        setCheckedOnlyForThisBatch(intents.associate { it.queueKey to (approve && !isBlocked(it)) })
        intents.forEach {
            seededKeys.add(it.queueKey)
            autoDeniedKeys.remove(it.queueKey)
        }
    }

    private fun pruneRemovedKeys(currentKeys: Set<String>) {
        val staleKeys = seededKeys.filter { it !in currentKeys }
        if (staleKeys.isEmpty()) return
        staleKeys.forEach { key ->
            seededKeys.remove(key)
            autoDeniedKeys.remove(key)
            MultiEventScreenIntents.checkedStates.remove(key)
        }
    }

    private fun clearBatchState(intents: List<IntentData>) {
        intents.forEach { intent ->
            seededKeys.remove(intent.queueKey)
            autoDeniedKeys.remove(intent.queueKey)
            MultiEventScreenIntents.checkedStates.remove(intent.queueKey)
        }
    }

    private fun setCheckedOnlyForThisBatch(decisionsByQueueKey: Map<String, Boolean>) {
        MultiEventScreenIntents.checkedStates.putAll(decisionsByQueueKey)
    }

    fun confirm(
        intents: List<IntentData>,
        activity: Activity?,
        onRemoveIntentData: (List<IntentData>, IntentResultType) -> Unit,
        onLoading: (Boolean) -> Unit,
    ) {
        val snapshot = snapshotConfirmedIntents(intents)
        if (snapshot.isEmpty()) return
        val snapshotIntents = snapshot.map { it.intentData }
        clearBatchState(snapshotIntents)
        onLoading(true)
        val activityRef = WeakReference(activity)
        appScope.launch(Dispatchers.IO) {
            var closeApp = true
            try {
                onRemoveIntentData(snapshotIntents, IntentResultType.REMOVE)
                val localKey = packageName ?: return@launch
                val resolvedAccounts = resolveBatchAccounts(snapshotIntents)
                val resolvedItems = resolveBatchItems(snapshot, resolvedAccounts)
                val results = resolvedItems.mapNotNull { item -> batchResult(item.intentData, item.approved) }
                val delivered = if (results.isNotEmpty()) {
                    sendResultIntent(
                        appContext = appContext,
                        packageName = localKey,
                        activityRef = activityRef,
                        results = results,
                        acceptResultUri = snapshotIntents.any { it.acceptResultUri },
                        payloadStore = payloadStore,
                        closeOnDismiss = { if (closeApp) closeActivity(activityRef.get()) },
                    )
                } else {
                    true
                }
                if (!delivered) return@launch
                for ((npub, accountItems) in resolvedItems.groupBy { batchAccountNpub(it.intentData.currentAccount, account.npub) }) {
                    val thisAccount = resolvedAccounts[npub]
                    if (thisAccount != null && !confirmForAccount(thisAccount, localKey, accountItems)) {
                        closeApp = false
                    }
                }
                finishActivitySafely(
                    activity = activityRef.get(),
                    closeApp = closeApp,
                    onCloseRequested = { if (closeApp) closeActivity(activityRef.get()) },
                )
            } catch (e: OutOfMemoryError) {
                AmberLog.e(Amber.TAG, "Out of memory sending batch intent results", e)
                activityRef.get()?.setResult(Activity.RESULT_CANCELED)
                showResponseErrorDialog(Res.string.response_delivery_failed) {
                    if (closeApp) closeActivity(activityRef.get())
                }
            } finally {
                onLoading(false)
            }
        }
    }

    private fun snapshotConfirmedIntents(intents: List<IntentData>): List<ConfirmedIntentItem> = intents.map { intentData ->
        val blocked = isBlocked(intentData)
        val inChecked = intentData.queueKey in MultiEventScreenIntents.checkedStates
        val selected = !blocked && (MultiEventScreenIntents.checkedStates[intentData.queueKey] == true)
        ConfirmedIntentItem(
            intentData = intentData,
            blocked = blocked,
            selected = selected,
            autoDenied = !inChecked || intentData.queueKey in autoDeniedKeys,
        )
    }

    private suspend fun resolveBatchAccounts(intents: List<IntentData>): Map<String, Account?> = intents
        .map { batchAccountNpub(it.currentAccount, account.npub) }
        .distinct()
        .associateWith { npub -> if (npub == account.npub) account else AccountStorage.load(appContext, npub) }

    private suspend fun resolveBatchItems(
        snapshot: List<ConfirmedIntentItem>,
        accounts: Map<String, Account?>,
    ): List<ResolvedBatchItem> = snapshot.map { item ->
        if (!item.selected) {
            ResolvedBatchItem(item.intentData, blocked = item.blocked, approved = false, failed = false, autoDenied = item.autoDenied)
        } else {
            resolveApprovedItem(item.intentData, accounts[batchAccountNpub(item.intentData.currentAccount, account.npub)])
        }
    }

    private suspend fun resolveApprovedItem(
        intentData: IntentData,
        targetAccount: Account?,
    ): ResolvedBatchItem {
        if (targetAccount == null || !targetAccount.isProxy) {
            return ResolvedBatchItem(intentData, blocked = false, approved = true, failed = false, autoDenied = false)
        }
        return try {
            ResolvedBatchItem(resolveProxyIntent(targetAccount, intentData), blocked = false, approved = true, failed = false, autoDenied = false)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            AmberLog.e(Amber.TAG, "Failed to resolve batched proxy intent ${intentData.id}", e)
            ResolvedBatchItem(intentData, blocked = false, approved = false, failed = true, autoDenied = false)
        }
    }

    private suspend fun resolveProxyIntent(
        targetAccount: Account,
        intentData: IntentData,
    ): IntentData = when (intentData.type) {
        SignerType.SIGN_EVENT -> {
            val event = intentData.event ?: throw RemoteBunkerException("Missing event to sign")
            val signed = signEventIfNeeded(targetAccount, event)
            if (signed === event) intentData else intentData.copy(event = signed)
        }
        in encryptDecryptSignerTypes -> encryptOrDecryptIfNeeded(targetAccount, intentData)
        SignerType.SIGN_PSBT -> {
            val signedPsbt = targetAccount.signPsbt(intentData.data)
            intentData.copy(encryptedData = ClearTextEncryptedDataKind(intentData.data, signedPsbt))
        }
        else -> intentData
    }

    private suspend fun confirmForAccount(account: Account, localKey: String, items: List<ResolvedBatchItem>): Boolean {
        val daos = accountRepository.daos(account.npub)
        val existing = daos.applicationDao.getByKey(localKey)
        val installed = callerCertResolver.resolveInstalledSigners(appContext, localKey)
        val anyApproved = items.any { it.approved }
        val resolution = resolveBatchApplication(account, localKey, existing, installed, anyApproved)
        if (resolution == null) {
            val history = items.map { item -> batchHistoryEntry(localKey, item.intentData, item.approved) }
            accountRepository.getHistoryDatabase(account.npub).dao().addHistory(history, account.npub)
            return true
        }
        val application = resolution.application
        var permissionsChanged = false
        val history = items.map { item ->
            val intentData = item.intentData
            val groupKey = requestGroupKey(intentData.type, intentData.event?.kind, intentData.encryptedData, intentData.nip44v3Kind)
            val rememberType = if (item.blocked || item.failed || item.autoDenied) RememberType.NEVER else choices.rememberType(groupKey)
            if (rememberType != RememberType.NEVER) {
                rememberChoice(application, localKey, intentData, groupKey, item.approved, rememberType)
                permissionsChanged = true
            }
            batchHistoryEntry(localKey, intentData, item.approved)
        }
        if (permissionsChanged || resolution.forcePersist || application.application.key.isBlank()) {
            daos.permissionWriteDao.insertApplicationWithPermissions(application)
        }
        accountRepository.getHistoryDatabase(account.npub).dao().addHistory(history, account.npub)
        return application.application.closeApplication
    }

    private fun rememberChoice(
        application: ApplicationWithPermissions,
        localKey: String,
        intentData: IntentData,
        groupKey: RequestGroupKey,
        approved: Boolean,
        rememberType: RememberType,
    ) {
        val type = intentData.type
        if (type == SignerType.SIGN_EVENT) {
            val event = intentData.event!!
            val allRelays = event.kind == RELAY_AUTH_KIND && choices.relayAuthScope(groupKey) == RelayAuthScope.ALL
            val signRelay = when {
                event.kind != RELAY_AUTH_KIND -> ""
                allRelays -> "*"
                else -> RelayUrlUtils.extractHostAndPort(AmberEvent.relay(event))
            }
            AmberUtils.updatePermission(
                application,
                localKey,
                type,
                event.kind,
                approved,
                signRememberType(event.kind, allRelays, signRelay, rememberType),
                relay = signRelay,
                encryptedData = intentData.encryptedData,
            )
        } else {
            val decryptTypeScope = choices.decryptScope(groupKey)
            val isV3 = type == SignerType.NIP44_V3_ENCRYPT || type == SignerType.NIP44_V3_DECRYPT
            AmberUtils.updatePermission(
                application,
                localKey,
                type,
                if (isV3 && decryptTypeScope == DecryptTypeScope.SPECIFIC) intentData.nip44v3Kind else null,
                approved,
                rememberType,
                encryptedData = intentData.encryptedData,
                decryptTypeScope = decryptTypeScope,
            )
        }
    }

    private fun isBlocked(intentData: IntentData) = isBlockedByAuthWhitelist(intentData.event, settingsStore.settings.authWhitelist)

    companion object {
        fun factory(
            appContext: Context,
            settingsStore: SettingsStore,
            accountRepository: AccountRepository,
            appScope: CoroutineScope,
            packageName: String?,
            account: Account,
            payloadStore: EphemeralPayloadStore,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { IntentMultiEventViewModel(appContext, settingsStore, accountRepository, appScope, packageName, account, payloadStore) }
        }
    }
}

private const val RELAY_AUTH_KIND = 22242

private data class ConfirmedIntentItem(
    val intentData: IntentData,
    val blocked: Boolean,
    val selected: Boolean,
    val autoDenied: Boolean,
)

private data class ResolvedBatchItem(
    val intentData: IntentData,
    val blocked: Boolean,
    val approved: Boolean,
    val failed: Boolean,
    val autoDenied: Boolean,
)

@Stable
class RequestGroupChoices {
    private val rememberTypes = mutableStateMapOf<RequestGroupKey, RememberType>()
    private val relayAuthScopes = mutableStateMapOf<RequestGroupKey, RelayAuthScope>()
    private val decryptScopes = mutableStateMapOf<RequestGroupKey, DecryptTypeScope>()

    fun rememberType(key: RequestGroupKey): RememberType = rememberTypes[key] ?: RememberType.NEVER

    fun setRememberType(key: RequestGroupKey, value: RememberType) {
        rememberTypes[key] = value
    }

    fun relayAuthScope(key: RequestGroupKey): RelayAuthScope = relayAuthScopes[key] ?: RelayAuthScope.SPECIFIC

    fun setRelayAuthScope(key: RequestGroupKey, value: RelayAuthScope) {
        relayAuthScopes[key] = value
    }

    fun decryptScope(key: RequestGroupKey): DecryptTypeScope = decryptScopes[key] ?: defaultDecryptTypeScope(key.type)

    fun setDecryptScope(key: RequestGroupKey, value: DecryptTypeScope) {
        decryptScopes[key] = value
    }
}

internal fun batchResult(intentData: IntentData, approved: Boolean): Result? {
    if (!approved) return Result(null, signature = null, result = null, id = intentData.id, rejected = true)
    val value = if (intentData.type == SignerType.SIGN_EVENT) {
        val event = intentData.event!!
        val isAnonymousZapSignedByThrowawayKey = event is ZapRequestEvent && event.tags.any { tag -> tag.any { it == "anon" } }
        if (isAnonymousZapSignedByThrowawayKey) event.toJson() else event.sig
    } else {
        intentData.encryptedData?.result ?: return null
    }
    return Result(null, signature = value, result = value, id = intentData.id, rejected = null)
}

internal fun batchHistoryEntry(localKey: String, intentData: IntentData, approved: Boolean): HistoryEntity {
    val type = intentData.type
    if (type == SignerType.SIGN_EVENT) {
        val event = intentData.event!!
        return HistoryEntity(0, localKey, type.toString(), event.kind, TimeUtils.now(), approved, content = event.toJson())
    }
    val isDecrypt = type == SignerType.NIP04_DECRYPT || type == SignerType.NIP44_DECRYPT || type == SignerType.DECRYPT_ZAP_EVENT
    return HistoryEntity(0, localKey, type.toString(), null, TimeUtils.now(), approved, content = if (isDecrypt) intentData.encryptedData?.result ?: "" else intentData.data)
}

private data class BatchAppResolution(
    val application: ApplicationWithPermissions,
    val forcePersist: Boolean,
)

private fun resolveBatchApplication(
    account: Account,
    localKey: String,
    existing: ApplicationWithPermissions?,
    installed: InstalledSigners?,
    anyApproved: Boolean,
): BatchAppResolution? {
    val verification = CallerCertVerifier.verifyPin(existing?.application?.signingCertHash, installed)
    if (verification is CertVerificationResult.Unverifiable) return null
    if (verification is CertVerificationResult.Mismatch && !anyApproved) return null
    val isMismatch = verification is CertVerificationResult.Mismatch
    val newPin = batchResolvedPin(verification, existing?.application?.signingCertHash, installed)
    if (existing == null || isMismatch) {
        val created = newApplication(
            localKey = localKey,
            account = account,
            signPolicy = if (isMismatch) SIGN_POLICY_MANUAL else account.signPolicy,
            signingCertHash = newPin,
        )
        return BatchAppResolution(created, forcePersist = isMismatch || (anyApproved && newPin.isNotEmpty()))
    }
    val pinChanged = newPin != existing.application.signingCertHash
    val updated = if (pinChanged) {
        existing.copy(application = existing.application.copy(signingCertHash = newPin))
    } else {
        existing
    }
    return BatchAppResolution(updated, forcePersist = pinChanged)
}

private fun batchResolvedPin(
    verification: CertVerificationResult,
    storedPin: String?,
    installed: InstalledSigners?,
): String = when (verification) {
    CertVerificationResult.NotPinned, CertVerificationResult.Mismatch -> installed?.canonicalPin.orEmpty()
    CertVerificationResult.Match -> storedPin.orEmpty()
    is CertVerificationResult.Unpinned -> verification.newPin
    is CertVerificationResult.Rotated -> verification.newPin
    CertVerificationResult.Unverifiable -> ""
}

private fun newApplication(
    localKey: String,
    account: Account,
    signPolicy: Int = account.signPolicy,
    signingCertHash: String = "",
) = ApplicationWithPermissions(
    application = ApplicationEntity(
        localKey,
        "",
        listOf(),
        "",
        "",
        "",
        account.hexKey,
        true,
        "",
        false,
        signPolicy,
        true,
        0L,
        lastUsed = TimeUtils.now(),
        signingCertHash = signingCertHash,
    ),
    permissions = mutableListOf(),
)

private fun sendResultIntent(
    appContext: Context,
    packageName: String,
    activityRef: WeakReference<Activity?>,
    results: List<Result>,
    acceptResultUri: Boolean,
    payloadStore: EphemeralPayloadStore,
    closeOnDismiss: () -> Unit,
): Boolean {
    val json = AmberJson.encode(results)
    val spillResponse = if (acceptResultUri) {
        createResponseSpiller(appContext, packageName, payloadStore)
    } else {
        null
    }
    return when (
        val plan = planBatchResultExtras(
            resultsJson = json,
            acceptResultUri = acceptResultUri,
            inlineThresholdBytes = payloadStore.inlineThresholdBytes,
            spillResponse = spillResponse,
        )
    ) {
        is IntentDeliveryPlan.Ready -> {
            val intent = Intent()
            plan.extras.forEach { (key, value) -> intent.putExtra(key, value) }
            activityRef.get()?.setResult(Activity.RESULT_OK, intent)
            true
        }
        is IntentDeliveryPlan.TooLarge -> {
            AmberLog.w(Amber.TAG, "Refusing oversized inline batch reply (${plan.estimatedBytes} bytes) for $packageName")
            activityRef.get()?.setResult(Activity.RESULT_CANCELED)
            showResponseErrorDialog(Res.string.response_too_large_for_intent, closeOnDismiss)
            false
        }
        is IntentDeliveryPlan.Failed -> {
            AmberLog.e(Amber.TAG, "Failed to prepare batch reply for $packageName: ${plan.message}", plan.cause)
            activityRef.get()?.setResult(Activity.RESULT_CANCELED)
            showResponseErrorDialog(Res.string.response_delivery_failed, closeOnDismiss)
            false
        }
    }
}
