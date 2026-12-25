package com.greenart7c3.nostrsigner.service

import android.app.Activity
import android.app.Activity.RESULT_CANCELED
import android.app.Activity.RESULT_OK
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.EXTRA_MALFORMED_EXTRAS
import com.greenart7c3.nostrsigner.FailedMigrationException
import com.greenart7c3.nostrsigner.SavedAccounts
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_MANUAL
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.eventPreview
import com.greenart7c3.nostrsigner.common.hasAmbiguousRelayTags
import com.greenart7c3.nostrsigner.common.nip44v3SignerTypes
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.nip44v3PayloadText
import com.greenart7c3.nostrsigner.commonsui.response_delivery_failed
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.ApplicationWithPermissions
import com.greenart7c3.nostrsigner.database.LogEntity
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.ClearTextEncryptedDataKind
import com.greenart7c3.nostrsigner.models.EncryptedDataKind
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.IntentResultType
import com.greenart7c3.nostrsigner.models.PrivateZapEncryptedDataKind
import com.greenart7c3.nostrsigner.models.encryptDecryptSignerTypes
import com.greenart7c3.nostrsigner.models.encryptSignerTypes
import com.greenart7c3.nostrsigner.service.model.AmberEvent
import com.greenart7c3.nostrsigner.ui.RememberType
import com.greenart7c3.nostrsigner.ui.components.DecryptTypeScope
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.nip19Bech32.toNpub
import com.vitorpamplona.quartz.utils.Hex
import java.util.UUID
import java.util.WeakHashMap
import kotlin.io.encoding.Base64
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

object IntentUtils {
    private lateinit var accountRepository: AccountRepository
    private lateinit var appScope: CoroutineScope
    private lateinit var payloadStore: EphemeralPayloadStore
    private var autoSignNotifier: AutoSignNotifier? = null
    private lateinit var mainActivity: () -> Activity?
    internal var certResolver: CallerCertResolver = CallerCertVerifier

    fun install(
        accounts: AccountRepository,
        scope: CoroutineScope,
        payloadStore: EphemeralPayloadStore,
        autoSignNotifier: AutoSignNotifier? = null,
        mainActivity: () -> Activity?,
    ) {
        accountRepository = accounts
        appScope = scope
        this.payloadStore = payloadStore
        this.autoSignNotifier = autoSignNotifier
        this.mainActivity = mainActivity
    }

    private val _intents = MutableStateFlow<ImmutableList<IntentData>>(persistentListOf())
    val intents = _intents.asStateFlow()

    private val parsesByIntent = WeakHashMap<Intent, Deferred<IntentData?>>()

    private val _requestsBeingParsed = MutableStateFlow(0)

    val requestsBeingParsed = _requestsBeingParsed.asStateFlow()

    internal fun clearNativeAppMetadataCache() {
        NativeAppMetadataCapture.clear()
    }

    suspend fun persistNativeAppMetadata(
        context: Context,
        account: Account,
        packageName: String?,
    ) = NativeAppMetadataCapture.persist(accountRepository, context, account, packageName)

    data class InvalidIntentInfo(
        val id: String,
        val dataString: String?,
        val callingPackage: String?,
        val typeExtra: String?,
        val message: String,
        val stackTrace: String?,
        val timestampMs: Long = System.currentTimeMillis(),
    )

    private val _invalidIntents = MutableSharedFlow<InvalidIntentInfo>(
        replay = 1,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val invalidIntents = _invalidIntents.asSharedFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun clearInvalidIntents() {
        _invalidIntents.resetReplayCache()
    }

    private const val MAX_INVALID_INTENT_DATA_CHARS = 4_096

    private fun emitInvalid(
        intent: Intent,
        packageName: String?,
        message: String,
        t: Throwable? = null,
    ) {
        AmberLog.e(Amber.TAG, "Invalid intent from $packageName: $message", t)
        _invalidIntents.tryEmit(
            InvalidIntentInfo(
                id = UUID.randomUUID().toString(),
                dataString = intent.dataString?.take(MAX_INVALID_INTENT_DATA_CHARS),
                callingPackage = packageName,
                typeExtra = intent.safeBundleString("type"),
                message = message,
                stackTrace = t?.stackTraceToString()?.take(MAX_INVALID_INTENT_DATA_CHARS),
            ),
        )
    }

    fun addAll(list: List<IntentData>) {
        _intents.update { current ->
            val existingKeys = current.mapTo(mutableSetOf()) { it.queueKey }
            val newList = list.filter { existingKeys.add(it.queueKey) }
            (current + newList).toPersistentList()
        }
    }

    fun removeAll(list: List<IntentData>) {
        val keys = list.mapTo(mutableSetOf()) { it.queueKey }
        _intents.update { current -> current.filterNot { it.queueKey in keys }.toPersistentList() }
    }

    fun clear() {
        _intents.value = persistentListOf()
    }

    private suspend fun getIntentDataWithoutExtras(
        data: String,
        intent: Intent,
        packageName: String?,
        route: String?,
        account: Account,
        isWebCaller: Boolean,
    ): IntentData? {
        val request = NostrSignerRequestParser.fromUri(data)
            ?: return parseNativeIntent(null, intent, packageName, route, account, isWebCaller)
        return buildIntentData(request, intent, packageName, route, account, isWebCaller)
    }

    private suspend fun parseNativeIntent(
        context: Context?,
        intent: Intent,
        packageName: String?,
        route: String?,
        account: Account,
        isWebCaller: Boolean,
    ): IntentData? {
        val payloadUri = intent.safeBundleString(EphemeralPayloadStore.EXTRA_PAYLOAD_URI)
        val payloadOverride = if (!payloadUri.isNullOrBlank()) {
            when (val staged = consumeStagedIntentPayload(context, packageName, payloadUri, payloadStore)) {
                is StagedPayloadResult.Ready -> staged.payload
                is StagedPayloadResult.Invalid -> {
                    emitInvalid(intent, packageName, staged.message, staged.cause)
                    return null
                }
            }
        } else {
            null
        }
        val acceptResultUri = intent.safeBooleanExtra(EphemeralPayloadStore.EXTRA_ACCEPT_RESULT_URI, false)
        val request = NostrSignerRequestParser.fromExtras(
            uri = intent.data?.toString() ?: "",
            payloadOverride = payloadOverride,
            acceptResultUri = acceptResultUri,
        ) { intent.safeBundleString(it) }
        return buildIntentData(request, intent, packageName, route, account, isWebCaller)
    }

    private suspend fun buildIntentData(
        request: NostrSignerRequest,
        intent: Intent,
        packageName: String?,
        route: String?,
        account: Account,
        isWebCaller: Boolean,
    ): IntentData? {
        request.rejection()?.let {
            emitInvalid(intent, packageName, it)
            return null
        }
        val callbackDestination = if (isWebCaller) parseCallbackDestination(request.callbackUrl) else null
        if (callbackDestination is CallbackDestination.Invalid) {
            emitInvalid(intent, packageName, callbackDestination.reason)
            return null
        }
        val base = buildBaseIntentData(request, intent, route, isWebCaller, callbackDestination)
        return when (request.type) {
            SignerType.SIGN_EVENT -> signedIntentData(base, request, intent, packageName, account)
            in encryptDecryptSignerTypes -> encryptDecryptIntentData(base, request, intent, packageName, account, isWebCaller)
            SignerType.GET_PUBLIC_KEY -> base.copy(currentAccount = getPublicKeyAccount(request))
            SignerType.SIGN_PSBT -> base.copy(currentAccount = if (request.fromUri) "" else request.currentUser ?: account.npub)
            SignerType.PING -> base.copy(currentAccount = request.currentUser ?: account.npub).takeIf { account.isProxy && !isWebCaller }
            else -> null
        }
    }

    private suspend fun encryptDecryptIntentData(
        base: IntentData,
        request: NostrSignerRequest,
        intent: Intent,
        packageName: String?,
        account: Account,
        isWebCaller: Boolean,
    ): IntentData? {
        if (account.isProxy) {
            if (isWebCaller && request.type in nip44v3SignerTypes) {
                emitInvalid(intent, packageName, "NIP-44 v3 is not supported for bunker proxy accounts")
                return null
            }
            val preview = if (request.type in encryptSignerTypes) {
                localEncryptPreviewOf(request.data, request.data) { AmberLog.e("IntentUtils", it) }
            } else {
                null
            }
            return base.copy(
                currentAccount = request.currentUser ?: account.npub,
                encryptedData = preview,
                nip44v3Kind = request.nip44v3Kind,
                nip44v3Scope = request.nip44v3Scope,
            )
        }
        return encryptOrDecrypt(request, intent, packageName, account)?.let { result ->
            base.copy(
                currentAccount = request.currentUser ?: account.npub,
                encryptedData = getEncryptedDataKind(request.type, result, request.data, account),
                nip44v3Kind = request.nip44v3Kind,
                nip44v3Scope = request.nip44v3Scope,
            )
        }
    }

    private fun signedIntentData(
        base: IntentData,
        request: NostrSignerRequest,
        intent: Intent,
        packageName: String?,
        account: Account,
    ): IntentData? {
        val unsignedEvent = getUnsignedEvent(request.data, account)
        if (hasAmbiguousRelayTags(unsignedEvent.kind, unsignedEvent.tags)) {
            emitInvalid(intent, packageName, "Refusing a multi-relay auth event")
            return null
        }
        if (account.isProxy) {
            return base.copy(
                currentAccount = request.currentUser ?: account.npub,
                event = unsignedEvent,
                unsignedEventKey = unsignedEvent.pubKey,
            )
        }
        val signed = account.signSync<Event>(
            unsignedEvent.createdAt,
            unsignedEvent.kind,
            unsignedEvent.tags,
            unsignedEvent.content,
        )
        return base.copy(
            currentAccount = request.currentUser ?: Hex.decode(signed.pubKey).toNpub(),
            event = signed,
            unsignedEventKey = unsignedEvent.pubKey,
        )
    }

    private suspend fun encryptOrDecrypt(
        request: NostrSignerRequest,
        intent: Intent,
        packageName: String?,
        account: Account,
    ): String? = try {
        AmberUtils.encryptOrDecryptData(
            request.data,
            request.type,
            account,
            request.pubKey,
            request.nip44v3Kind,
            request.nip44v3Scope,
        ) ?: "Could not decrypt the message"
    } catch (e: Exception) {
        if (e is FailedMigrationException) throw e
        if (request.type == SignerType.NIP44_V3_ENCRYPT || request.type == SignerType.NIP44_V3_DECRYPT) {
            emitInvalid(intent, packageName, "Invalid NIP-44 v3 request: ${e.message}", e)
            null
        } else {
            appScope.launch {
                accountRepository.getLogDatabase(account.npub).dao().insertLogIfEnabled(
                    LogEntity(
                        0,
                        packageName ?: "",
                        request.type.toString(),
                        e.message ?: "Could not decrypt the message",
                        System.currentTimeMillis(),
                    ),
                )
            }
            "Could not decrypt the message"
        }
    }

    private suspend fun getEncryptedDataKind(
        type: SignerType,
        result: String,
        data: String,
        account: Account,
    ): EncryptedDataKind = when (type) {
        SignerType.DECRYPT_ZAP_EVENT -> PrivateZapEncryptedDataKind(result)
        SignerType.NIP44_V3_ENCRYPT -> ClearTextEncryptedDataKind(nip44v3WireToPlaintext(data), result)
        SignerType.NIP44_V3_DECRYPT -> ClearTextEncryptedDataKind(nip44v3WireToPlaintext(result), result)
        else -> {
            val plaintextSide = if (type.name.contains("ENCRYPT")) data else result
            previewOf(plaintextSide, data, result, account) { AmberLog.e("IntentUtils", it) }
        }
    }

    suspend fun getIntentData(
        context: Context,
        intent: Intent,
        packageName: String?,
        route: String?,
        currentLoggedInAccount: Account,
        referrer: Uri? = null,
    ): IntentData? = parseOncePerIntent(intent) {
        if (!intent.hasValidExtras() || intent.safeBooleanExtra(EXTRA_MALFORMED_EXTRAS, false)) {
            emitInvalid(intent, packageName, "Malformed intent extras")
            null
        } else if (isNotNewRequest(intent)) {
            null
        } else {
            parseNewRequest(context, intent, packageName, route, currentLoggedInAccount, referrer)
        }
    }.await()

    private fun parseOncePerIntent(intent: Intent, parse: suspend () -> IntentData?): Deferred<IntentData?> = synchronized(parsesByIntent) {
        parsesByIntent.getOrPut(intent) {
            appScope.async {
                _requestsBeingParsed.update { it + 1 }
                try {
                    parse()
                } finally {
                    _requestsBeingParsed.update { it - 1 }
                }
            }
        }
    }

    private suspend fun parseNewRequest(
        context: Context,
        intent: Intent,
        packageName: String?,
        route: String?,
        currentLoggedInAccount: Account,
        referrer: Uri?,
    ): IntentData? = try {
        val account = currentUserAccount(context, intent) ?: currentLoggedInAccount
        val webIntent = isWebIntent(context, intent, referrer)
        val isWebCaller = packageName.isNullOrBlank() || webIntent
        val parsed = when {
            intent.dataString?.startsWith("nostrconnect:") == true -> {
                NostrConnectUtils.getIntentFromNostrConnect(intent, account, accountRepository, appScope)
                null
            }
            webIntent -> getIntentDataWithoutExtras(intent.data?.toString() ?: "", intent, packageName, route, account, isWebCaller)
            else -> parseNativeIntent(context, intent, packageName, route, account, isWebCaller)
        }
        if (isWebCaller) parsed?.copy(referrerOrigin = parseWebOrigin(referrer)) else parsed
    } catch (e: OutOfMemoryError) {
        emitInvalid(intent, packageName, "Request payload is too large to process", e)
        null
    } catch (e: Exception) {
        reportParseError(context, intent, packageName, e)
        null
    }

    private fun isNotNewRequest(intent: Intent): Boolean {
        if (intent.data == null) return true
        if (isWakeUpWhileBunkerRequestWaits(intent)) return true
        val id = requestIdAssigningOne(intent)
        return intents.value.any { it.id == id }
    }

    private fun isWakeUpWhileBunkerRequestWaits(intent: Intent): Boolean {
        if (intent.dataString != "nostrsigner:") return false
        val hasTypeOrPayload = !intent.safeBundleString("type").isNullOrBlank() ||
            !intent.safeBundleString(EphemeralPayloadStore.EXTRA_PAYLOAD_URI).isNullOrBlank()
        return !hasTypeOrPayload && BunkerRequestUtils.getBunkerRequests().isNotEmpty()
    }

    private fun requestIdAssigningOne(intent: Intent): String {
        if (intent.safeBundleString("id").isNullOrEmpty()) {
            intent.putExtra("id", UUID.randomUUID().toString())
        }
        return intent.safeBundleString("id") ?: ""
    }

    private suspend fun currentUserAccount(context: Context, intent: Intent): Account? {
        val currentUser = intent.safeStringExtra("current_user") ?: return null
        return AccountStorage.load(context, parsePubKey(currentUser))
    }

    private fun reportParseError(context: Context, intent: Intent, packageName: String?, e: Exception) {
        AmberLog.e(Amber.TAG, "Error parsing intent: ${e.message}", e)
        emitInvalid(intent, packageName, "Error parsing intent: ${e.message}", e)
        logParseErrorInEveryAccount(context, e)
    }

    fun getUnsignedEvent(
        data: String,
        account: Account,
    ): Event {
        val event = AmberEvent.fromJson(data)
        if (event.pubKey.isEmpty()) {
            event.pubKey = account.hexKey
        }
        if (event.id.isEmpty()) {
            event.id =
                EventHasher.hashId(
                    event.pubKey,
                    event.createdAt,
                    event.kind,
                    event.tags,
                    event.content,
                )
        }

        return event.toEvent()
    }

    fun sendResult(
        context: Context,
        account: Account,
        reply: IntentReply,
        approval: IntentApproval,
        copyToClipboard: suspend (text: String, sensitive: Boolean) -> Unit,
        onLoading: (Boolean) -> Unit,
        onRemoveIntentData: (List<IntentData>, IntentResultType) -> Unit,
    ) {
        onLoading(true)
        appScope.launch {
            try {
                val delivered = try {
                    deliverIntentResult(
                        context = context,
                        activity = mainActivity(),
                        payloadStore = payloadStore,
                        reply = reply,
                        copyToClipboard = copyToClipboard,
                        onDismissClose = { closeActivity(mainActivity()) },
                    )
                } catch (e: OutOfMemoryError) {
                    AmberLog.e(Amber.TAG, "Out of memory sending intent result", e)
                    mainActivity()?.setResult(RESULT_CANCELED)
                    showResponseErrorDialog(Res.string.response_delivery_failed) { closeActivity(mainActivity()) }
                    false
                }
                if (delivered) {
                    persistApprovalAndHistory(context, account, reply, approval)
                }
                onRemoveIntentData(listOf(reply.intentData), IntentResultType.REMOVE)
                if (delivered) {
                    finishActivitySafely(
                        activity = mainActivity(),
                        onCloseRequested = { closeActivity(mainActivity()) },
                    )
                }
            } finally {
                onLoading(false)
            }
        }
    }

    private suspend fun persistApprovalAndHistory(
        context: Context,
        account: Account,
        reply: IntentReply,
        approval: IntentApproval,
    ) {
        val packageName = reply.packageName ?: return
        val intentData = reply.intentData
        val (rememberType, kind, signPolicy, permissions, appName, shouldCloseApplication, deleteAfter, relay, decryptTypeScope) = approval
        val key = packageName
        val daos = accountRepository.daos(account.npub)
        val application = resolveApplicationForApproval(
            context = context,
            account = account,
            existing = daos.applicationDao.getByKey(key),
            packageName = packageName,
            approval = approval,
            certResolver = certResolver,
        )
        application.application.isConnected = true

        if (signPolicy != null) {
            AmberUtils.configureSignPolicy(application, signPolicy, key, permissions)
        }

        if (rememberType != RememberType.NEVER) {
            AmberUtils.acceptPermission(
                application = application,
                key = key,
                type = intentData.type,
                kind = kind,
                rememberType = rememberType,
                relay = relay,
                encryptedData = intentData.encryptedData,
                decryptTypeScope = decryptTypeScope,
            )
        }

        if (intentData.type == SignerType.GET_PUBLIC_KEY) {
            rememberPublicKeyGrant(application, key, shouldCloseApplication)
        }

        daos.permissionWriteDao.insertApplicationWithPermissions(application)
        persistNativeAppMetadata(context, account, packageName)
        val content = IntentResponse.historyContent(intentData, accepted = true, event = reply.event, value = reply.value)
        val entry = IntentResponse.historyEntry(intentData, key, kind, accepted = true, content = content)
        appScope.launch {
            accountRepository.getHistoryDatabase(account.npub).dao().addHistory(listOf(entry), account.npub)
        }
        if (approval.autoApproved) {
            notifyAutoApprovedIntent(account, key, packageName, intentData, kind)
        }
    }

    private fun notifyAutoApprovedIntent(
        account: Account,
        key: String,
        packageName: String,
        intentData: IntentData,
        kind: Int?,
    ) {
        val effectiveKind = if (intentData.type in nip44v3SignerTypes) intentData.nip44v3Kind else kind
        val preview = if (intentData.type == SignerType.SIGN_EVENT) {
            intentData.event?.let { eventPreview(it.kind, it.content, it.tags) }
        } else {
            null
        }
        autoSignNotifier?.notifyIfConfigured(
            AutoSignNotificationRequest(
                account = account,
                requesterId = key,
                callerPackageName = packageName,
                type = intentData.type,
                kind = effectiveKind,
                eventPreview = preview,
            ),
        )
    }

    fun sendRejection(
        key: String,
        account: Account,
        intentData: IntentData,
        appName: String,
        rememberType: RememberType,
        onLoading: (Boolean) -> Unit,
        onRemoveIntentData: (List<IntentData>, IntentResultType) -> Unit,
        kind: Int? = null,
        relay: String = "",
        decryptTypeScope: DecryptTypeScope = DecryptTypeScope.ALL,
        context: Context? = null,
    ) {
        onLoading(true)
        val rejectionContext = context ?: mainActivity()?.applicationContext
        val rejection = IntentRejection(key, intentData, appName, rememberType, kind, relay, decryptTypeScope)
        appScope.launch(Dispatchers.IO) {
            try {
                val closeApplication = storeRejection(rejectionContext, account, rejection)
                val activity = mainActivity()
                activity?.intent = null
                activity?.setResult(
                    RESULT_OK,
                    Intent()
                        .also { it.putExtra("rejected", true) }
                        .also { it.putExtra("id", intentData.id) },
                )
                if (closeApplication) {
                    activity?.finishAndRemoveTask()
                }
                onRemoveIntentData(listOf(intentData), IntentResultType.REMOVE)
            } finally {
                onLoading(false)
            }
        }
    }

    private suspend fun storeRejection(
        context: Context?,
        account: Account,
        rejection: IntentRejection,
    ): Boolean {
        val key = rejection.key
        if (key == "null") return true
        val daos = accountRepository.daos(account.npub)
        val existing = daos.applicationDao.getByKey(key)
        val installed = context?.let { certResolver.resolveInstalledSigners(it, key) }
        val verification = CallerCertVerifier.verifyPin(existing?.application?.signingCertHash, installed)
        val content = IntentResponse.historyContent(rejection.intentData, accepted = false, event = "", value = "")
        val historyEntry = IntentResponse.historyEntry(rejection.intentData, key, rejection.kind, accepted = false, content = content)
        if (verification is CertVerificationResult.Mismatch || verification is CertVerificationResult.Unverifiable) {
            accountRepository.getHistoryDatabase(account.npub).dao().addHistory(listOf(historyEntry), account.npub)
            return true
        }
        val application = resolveApplicationForRejection(account, existing, rejection, verification, installed)
        if (rejection.rememberType != RememberType.NEVER) {
            AmberUtils.acceptOrRejectPermission(
                application,
                key,
                rejection.intentData.type,
                rejection.kind,
                false,
                rejection.rememberType,
                rejection.relay,
                rejection.intentData.encryptedData,
                rejection.decryptTypeScope,
                dao = daos.permissionWriteDao,
            )
        }
        daos.permissionWriteDao.insertApplicationWithPermissions(application)
        accountRepository.getHistoryDatabase(account.npub).dao().addHistory(listOf(historyEntry), account.npub)
        return application.application.closeApplication
    }

    private fun logParseErrorInEveryAccount(context: Context, e: Exception) {
        appScope.launch {
            SavedAccounts.all(context).forEach {
                accountRepository.getLogDatabase(it.npub).dao().insertLogIfEnabled(
                    LogEntity(
                        id = 0,
                        url = "IntentUtils",
                        type = "Error",
                        message = e.stackTraceToString(),
                        time = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }
}

data class IntentReply(
    val intentData: IntentData,
    val packageName: String?,
    val event: String,
    val value: String,
)

data class IntentApproval(
    val rememberType: RememberType,
    val kind: Int? = null,
    val signPolicy: Int? = null,
    val permissions: List<Permission>? = null,
    val appName: String? = null,
    val shouldCloseApplication: Boolean? = null,
    val deleteAfter: Long = 0L,
    val relay: String = "",
    val decryptTypeScope: DecryptTypeScope = DecryptTypeScope.ALL,
    val autoApproved: Boolean = false,
)

fun Activity.safeReferrer(): Uri? = try {
    referrer
} catch (_: Exception) {
    null
}

private fun getPublicKeyAccount(request: NostrSignerRequest): String {
    if (request.fromUri) return ""
    return request.currentUser ?: request.pubKey.takeIf { it.isNotBlank() }?.let {
        runCatching { Hex.decode(it).toNpub() }.getOrNull()
    } ?: ""
}

private fun buildBaseIntentData(
    request: NostrSignerRequest,
    intent: Intent,
    route: String?,
    isWebCaller: Boolean,
    callbackDestination: CallbackDestination?,
): IntentData {
    val validatedCallbackUrl = when (callbackDestination) {
        is CallbackDestination.WebUrl -> callbackDestination.rawUrl
        CallbackDestination.Clipboard -> null
        else -> request.callbackUrl
    }
    return IntentData(
        data = request.data,
        name = displayName(request, isWebCaller, callbackDestination),
        type = request.type,
        pubKey = request.pubKey,
        id = intent.safeBundleString("id") ?: "",
        callBackUrl = validatedCallbackUrl,
        compression = request.compression,
        returnType = request.returnType,
        permissions = request.permissions,
        currentAccount = "",
        route = route,
        event = null,
        encryptedData = null,
        acceptResultUri = request.acceptResultUri,
        explicitSignatureOnly = request.explicitSignatureOnly,
    )
}

private fun displayName(
    request: NostrSignerRequest,
    isWebCaller: Boolean,
    callbackDestination: CallbackDestination?,
): String = if (isWebCaller) {
    (callbackDestination as? CallbackDestination.WebUrl)?.host.orEmpty()
} else {
    request.appName
}

private fun nip44v3WireToPlaintext(base64Wire: String): String = try {
    nip44v3PayloadText(Base64.decode(base64Wire))
} catch (_: Exception) {
    base64Wire
}

private fun installedAppName(context: Context, packageName: String): String? = try {
    val info = context.packageManager.getApplicationInfo(packageName, 0)
    sanitizeAppName(context.packageManager.getApplicationLabel(info).toString())
} catch (_: Exception) {
    null
}

private data class IntentRejection(
    val key: String,
    val intentData: IntentData,
    val appName: String,
    val rememberType: RememberType,
    val kind: Int?,
    val relay: String,
    val decryptTypeScope: DecryptTypeScope,
)

private fun resolveApplicationForApproval(
    context: Context,
    account: Account,
    existing: ApplicationWithPermissions?,
    packageName: String,
    approval: IntentApproval,
    certResolver: CallerCertResolver,
): ApplicationWithPermissions {
    val installed = certResolver.resolveInstalledSigners(context, packageName)
    val verification = CallerCertVerifier.verifyPin(existing?.application?.signingCertHash, installed)
    val isMismatch = verification is CertVerificationResult.Mismatch
    val newPin = resolvedPin(verification, existing?.application?.signingCertHash, installed)
    if (existing == null || isMismatch) {
        return IntentResponse.newApplication(
            key = packageName,
            name = approval.appName ?: installedAppName(context, packageName) ?: "",
            account = account,
            closeApplication = approval.shouldCloseApplication != false,
            deleteAfter = approval.deleteAfter,
            signPolicy = if (isMismatch && approval.signPolicy == null) SIGN_POLICY_MANUAL else account.signPolicy,
            signingCertHash = newPin,
        )
    }
    return if (newPin != existing.application.signingCertHash) {
        existing.copy(application = existing.application.copy(signingCertHash = newPin))
    } else {
        existing
    }
}

private fun resolveApplicationForRejection(
    account: Account,
    existing: ApplicationWithPermissions?,
    rejection: IntentRejection,
    verification: CertVerificationResult,
    installed: InstalledSigners?,
): ApplicationWithPermissions {
    val newPin = resolvedPin(verification, existing?.application?.signingCertHash, installed)
    return when {
        existing == null -> IntentResponse.newApplication(
            key = rejection.key,
            name = rejection.appName,
            account = account,
            closeApplication = true,
            deleteAfter = 0L,
            signingCertHash = newPin,
        )
        newPin != existing.application.signingCertHash -> existing.copy(
            application = existing.application.copy(signingCertHash = newPin),
        )
        else -> existing
    }
}

private fun resolvedPin(
    verification: CertVerificationResult,
    storedPin: String?,
    installed: InstalledSigners?,
): String = when (verification) {
    CertVerificationResult.NotPinned -> installed?.canonicalPin.orEmpty()
    CertVerificationResult.Match -> storedPin.orEmpty()
    is CertVerificationResult.Unpinned -> verification.newPin
    is CertVerificationResult.Rotated -> verification.newPin
    CertVerificationResult.Mismatch -> installed?.canonicalPin.orEmpty()
    CertVerificationResult.Unverifiable -> storedPin.orEmpty()
}

private fun rememberPublicKeyGrant(application: ApplicationWithPermissions, key: String, shouldCloseApplication: Boolean?) {
    shouldCloseApplication?.let { application.application.closeApplication = it }
    if (application.permissions.none { it.type == SignerType.GET_PUBLIC_KEY.toString() }) {
        application.permissions.add(
            ApplicationPermissionsEntity(
                null,
                key,
                SignerType.GET_PUBLIC_KEY.toString(),
                null,
                true,
                RememberType.ALWAYS.screenCode,
                Long.MAX_VALUE / 1000,
                0,
            ),
        )
    }
}
