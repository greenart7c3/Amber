package com.greenart7c3.nostrsigner

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import com.greenart7c3.nostrsigner.common.PermissionKey
import com.greenart7c3.nostrsigner.common.RELAY_AUTH_KIND
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.eventPreview
import com.greenart7c3.nostrsigner.common.hasAmbiguousRelayTags
import com.greenart7c3.nostrsigner.common.nip55.parseNip55QueryOptions
import com.greenart7c3.nostrsigner.common.permissionLookupOrder
import com.greenart7c3.nostrsigner.commonsui.kindToNip
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.ApplicationPermissionsEntity
import com.greenart7c3.nostrsigner.database.BoundedBackgroundWriter
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryEntity
import com.greenart7c3.nostrsigner.database.LogDao
import com.greenart7c3.nostrsigner.database.LogEntity
import com.greenart7c3.nostrsigner.database.PermissionLookupDao
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.encryptDecryptSignerTypes
import com.greenart7c3.nostrsigner.models.permissionTypeFromContent
import com.greenart7c3.nostrsigner.service.AmberUtils
import com.greenart7c3.nostrsigner.service.AutoSignNotificationRequest
import com.greenart7c3.nostrsigner.service.AutoSignNotifier
import com.greenart7c3.nostrsigner.service.CallerCertResolver
import com.greenart7c3.nostrsigner.service.CallerCertVerifier
import com.greenart7c3.nostrsigner.service.CertVerificationResult
import com.greenart7c3.nostrsigner.service.EphemeralPayloadStore
import com.greenart7c3.nostrsigner.service.IntentUtils
import com.greenart7c3.nostrsigner.service.NativeAppMetadataCapture
import com.greenart7c3.nostrsigner.service.RelayUrlUtils
import com.greenart7c3.nostrsigner.service.RemoteBunkerException
import com.greenart7c3.nostrsigner.service.isBlockedByAuthWhitelist
import com.greenart7c3.nostrsigner.service.isRemembered
import com.greenart7c3.nostrsigner.service.model.AmberEvent
import com.greenart7c3.nostrsigner.service.parsePubKey
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip57Zaps.ZapRequestEvent
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking

class SignerProviderQuery(
    private val settingsStore: SettingsStore,
    private val accountRepository: AccountRepository,
    private val scope: CoroutineScope,
    private val autoSignNotifier: AutoSignNotifier? = null,
    private val callerCertResolver: CallerCertResolver = CallerCertVerifier,
) {

    private fun rejectedCursor(): Cursor = MatrixCursor(arrayOf("rejected")).also { it.addRow(arrayOf("true")) }

    private fun cursorFor(caller: Caller, payload: SignerCursorPayload): Cursor? {
        val maxBytes = caller.response.maxCursorRowBytes
        if (maxBytes != null) {
            val rowBytes = payload.estimatedRowBytes()
            if (rowBytes > maxBytes.toLong()) {
                AmberLog.w(
                    Amber.TAG,
                    "Refusing oversized inline cursor ($rowBytes bytes) for ${caller.requesterId} ${caller.operation}",
                )
                return null
            }
        }
        return MatrixCursor(payload.columns).also { it.addRow(payload.values) }
    }

    private fun singleValueCursor(
        caller: Caller,
        result: String,
    ): Cursor? = cursorFor(
        caller,
        buildSingleValueCursorPayload(
            result = result,
            acceptResultUri = caller.response.acceptResultUri,
            inlineThresholdBytes = caller.response.inlineThresholdBytes,
            spillResponse = caller.response.spillResponse,
        ),
    )

    private fun captureCallerMetadataOffBinderThread(
        context: Context,
        callerPackageName: String?,
        account: Account,
    ) {
        NativeAppMetadataCapture.launchIfNotCaptured(
            scope = scope,
            limiter = metadataCaptureLimiter,
            accountRepository = accountRepository,
            context = context,
            account = account,
            packageName = callerPackageName,
        )
    }

    fun query(
        context: Context,
        requesterId: String,
        callerPackageName: String?,
        operationUri: Uri,
        arguments: Array<String>?,
        acceptResultUri: Boolean = false,
        returnType: String? = null,
        inlineThresholdBytes: Int = EphemeralPayloadStore.INLINE_THRESHOLD_BYTES,
        spillResponse: ((ByteArray) -> String)? = null,
        maxCursorRowBytes: Int? = null,
    ): Cursor? {
        AmberLog.d(Amber.TAG, "Querying $operationUri")

        val appId = BuildConfig.APPLICATION_ID
        val uriString = operationUri.toString()
        val options = parseNip55QueryOptions(uriString)
        val baseUri = options.baseUri
        val operation = baseUri.replace("content://$appId.", "")
        val caller = Caller(
            context = context,
            requesterId = requesterId,
            packageName = callerPackageName,
            operation = operation,
            response = ResponsePolicy(
                acceptResultUri = acceptResultUri || options.acceptResultUri,
                returnType = returnType ?: options.returnType,
                inlineThresholdBytes = inlineThresholdBytes,
                spillResponse = spillResponse,
                maxCursorRowBytes = maxCursorRowBytes,
            ),
        )
        return try {
            when (baseUri) {
                "content://$appId.SIGN_EVENT" -> signEvent(caller, arguments)

                "content://$appId.NIP04_DECRYPT",
                "content://$appId.NIP44_DECRYPT",
                "content://$appId.NIP04_ENCRYPT",
                "content://$appId.NIP44_ENCRYPT",
                "content://$appId.NIP44_V3_DECRYPT",
                "content://$appId.NIP44_V3_ENCRYPT",
                "content://$appId.DECRYPT_ZAP_EVENT",
                -> encryptOrDecrypt(caller, arguments)

                "content://$appId.SIGN_PSBT" -> signPsbt(caller, arguments)

                "content://$appId.PING" -> ping(caller, arguments)

                else -> null
            }
        } catch (e: OutOfMemoryError) {
            AmberLog.e(Amber.TAG, "Out of memory answering $operationUri for $requesterId", e)
            null
        } catch (e: Exception) {
            logQueryError(caller, operationUri, e)
            null
        }
    }

    private fun logQueryError(
        caller: Caller,
        operationUri: Uri,
        e: Exception,
    ) {
        if (settingsStore.settings.privacyMode) return
        val boundedMessage = LogDao.truncateMessage(
            e.message ?: "Error from ${caller.packageName ?: caller.requesterId} $operationUri",
        )
        logWriteLimiter.launchIfCapacity(scope) {
            SavedAccounts.all(caller.context).forEach { accInfo ->
                val database = accountRepository.getLogDatabase(accInfo.npub)
                database.dao().insertLogIfEnabled(
                    LogEntity(
                        0,
                        caller.requesterId,
                        caller.operation,
                        boundedMessage,
                        System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    private class ResponsePolicy(
        val acceptResultUri: Boolean,
        val returnType: String?,
        val inlineThresholdBytes: Int,
        val spillResponse: ((ByteArray) -> String)?,
        val maxCursorRowBytes: Int?,
    )

    private class Caller(
        val context: Context,
        val requesterId: String,
        val packageName: String?,
        val operation: String,
        val response: ResponsePolicy,
    )

    private fun requestAccount(
        caller: Caller,
        npubArgument: String,
    ): Account? {
        val npub = parsePubKey(npubArgument)
        if (npub == null) {
            AmberLog.d(Amber.TAG, "No npub")
            return null
        }
        val account = AccountStorage.loadSync(caller.context, npub)
        if (account == null) {
            AmberLog.d(Amber.TAG, "No account from storage")
            return null
        }
        if (!verifyNativeCallerCertificate(account, caller)) return null
        captureCallerMetadataOffBinderThread(caller.context, caller.packageName, account)
        return account
    }

    private fun verifyNativeCallerCertificate(
        account: Account,
        caller: Caller,
    ): Boolean {
        val packageName = caller.packageName ?: return true
        val daos = accountRepository.daos(account.npub)
        val storedPin = daos.permissionLookupDao.getSigningCertHash(caller.requesterId) ?: return true
        val installed = callerCertResolver.resolveInstalledSigners(caller.context, packageName)
        return when (val result = CallerCertVerifier.verifyPin(storedPin, installed)) {
            CertVerificationResult.NotPinned, CertVerificationResult.Match -> true
            is CertVerificationResult.Unpinned -> {
                daos.permissionMaintenanceDao.updateSigningCertHash(caller.requesterId, result.newPin)
                true
            }
            is CertVerificationResult.Rotated -> {
                daos.permissionMaintenanceDao.updateSigningCertHash(caller.requesterId, result.newPin)
                true
            }
            CertVerificationResult.Mismatch, CertVerificationResult.Unverifiable -> {
                AmberLog.w(
                    Amber.TAG,
                    "Blocking background provider query for $packageName due to signing certificate ${result::class.simpleName}",
                )
                false
            }
        }
    }

    private fun rememberedDecision(
        account: Account,
        caller: Caller,
        type: String,
    ): Boolean? {
        if (account.isProxy) return true
        val permDao = accountRepository.daos(account.npub).permissionLookupDao
        val permission = permDao.getPermission(caller.requesterId, type)
        return isRemembered(permDao.getSignPolicy(caller.requesterId), permission)
    }

    private fun history(
        caller: Caller,
        kind: Int?,
        accepted: Boolean,
        content: String = "",
    ) = HistoryEntity(0, caller.requesterId, caller.operation, kind, TimeUtils.now(), accepted, content = content)

    private fun recordHistory(
        account: Account,
        entry: HistoryEntity,
    ) {
        if (settingsStore.settings.privacyMode) return
        val boundedContent = HistoryDao.contentToStore(entry)
        val boundedEntry = if (boundedContent === entry.content) entry else entry.copy(content = boundedContent)
        val historyDatabase = accountRepository.getHistoryDatabase(account.npub)
        historyWriteLimiter.launchIfCapacity(scope) {
            historyDatabase.dao().addHistory(listOf(boundedEntry), account.npub)
        }
    }

    private fun rejected(
        account: Account,
        entry: HistoryEntity,
    ): Cursor {
        recordHistory(account, entry)
        return rejectedCursor()
    }

    private fun logFailure(
        account: Account,
        caller: Caller,
        message: String,
    ) {
        if (settingsStore.settings.privacyMode) return
        val boundedMessage = LogDao.truncateMessage(message)
        val logDatabase = accountRepository.getLogDatabase(account.npub)
        logWriteLimiter.launchIfCapacity(scope) {
            logDatabase.dao().insertLogIfEnabled(LogEntity(0, caller.requesterId, caller.operation, boundedMessage, System.currentTimeMillis()))
        }
    }

    private fun signEvent(
        caller: Caller,
        arguments: Array<String>?,
    ): Cursor? {
        val json = arguments?.first() ?: run {
            AmberLog.d(Amber.TAG, "No json")
            return null
        }
        val account = requestAccount(caller, arguments[2]) ?: return null
        val event = try {
            IntentUtils.getUnsignedEvent(json, account)
        } catch (e: Exception) {
            AmberLog.d(Amber.TAG, "Failed to parse event from ${caller.requesterId}", e)
            return null
        }
        val allowed = rememberedSignDecision(caller, account, event) ?: return null
        if (!allowed) return rejected(account, history(caller, event.kind, accepted = false, content = event.toJson()))

        val signedEvent = try {
            account.signSync<Event>(event.createdAt, event.kind, event.tags, event.content)
        } catch (e: RemoteBunkerException) {
            logFailure(account, caller, e.message ?: "Remote bunker sign_event failed")
            return rejected(account, history(caller, event.kind, accepted = false, content = event.toJson()))
        } catch (e: SecurityException) {
            if (!account.isProxy) throw e
            logFailure(account, caller, e.message ?: "Device locked")
            return rejected(account, history(caller, event.kind, accepted = false, content = event.toJson()))
        }
        val signedEventJson = signedEvent.toJson()
        val isAnonZap = event.isAnonymousZapRequest()
        val resultValue = if (!isAnonZap) signedEvent.sig else signedEventJson
        val cursor = cursorFor(
            caller,
            buildSignEventCursorPayload(
                result = resultValue,
                signedEventJson = signedEventJson,
                isAnonymousZap = isAnonZap,
                acceptResultUri = caller.response.acceptResultUri,
                returnType = caller.response.returnType,
                inlineThresholdBytes = caller.response.inlineThresholdBytes,
                spillResponse = caller.response.spillResponse,
            ),
        ) ?: return null
        recordHistory(account, history(caller, event.kind, accepted = true, content = signedEventJson))
        autoSignNotifier?.notifyIfConfigured(
            AutoSignNotificationRequest(
                account = account,
                requesterId = caller.requesterId,
                callerPackageName = caller.packageName,
                type = SignerType.SIGN_EVENT,
                kind = event.kind,
                eventPreview = eventPreview(event.kind, event.content, event.tags),
            ),
        )
        return cursor
    }

    private fun Event.isAnonymousZapRequest(): Boolean = kind == ZapRequestEvent.KIND && tags.any { tag -> tag.any { it == "anon" } }

    private fun rememberedSignDecision(
        caller: Caller,
        account: Account,
        event: Event,
    ): Boolean? {
        if (hasAmbiguousRelayTags(event.kind, event.tags)) return false

        val isRelayAuth = event.kind == RELAY_AUTH_KIND
        val relayHost = if (isRelayAuth) {
            RelayUrlUtils.extractHostAndPort(AmberEvent.relay(event))
        } else {
            ""
        }

        if (isRelayAuth && isBlockedByAuthWhitelist(event.kind, relayHost, settingsStore.settings.authWhitelist)) return false
        if (account.isProxy) return true

        val requesterId = caller.requesterId
        val permDao = accountRepository.daos(account.npub).permissionLookupDao
        val permission = if (isRelayAuth) {
            relayHost.takeIf { it.isNotEmpty() }?.let {
                permDao.getPermissionForRelay(requesterId, "SIGN_EVENT", RELAY_AUTH_KIND, it)
            } ?: permDao.getWildcardRelayPermission(requesterId, "SIGN_EVENT", RELAY_AUTH_KIND)
        } else {
            permDao.firstGrant(requesterId, permissionLookupOrder(SignerType.SIGN_EVENT, event.kind, signNip = event.kind.kindToNip()?.toIntOrNull()))
        }
        return isRemembered(permDao.getSignPolicy(requesterId), permission)
    }

    private class CryptoRequest(
        val type: SignerType,
        val content: String,
        val peerPubKey: String,
        val v3Kind: Int?,
        val v3Scope: String,
    ) {
        val isV3 get() = type == SignerType.NIP44_V3_ENCRYPT || type == SignerType.NIP44_V3_DECRYPT
    }

    private fun encryptOrDecrypt(
        caller: Caller,
        arguments: Array<String>?,
    ): Cursor? {
        val content = arguments?.first() ?: return null
        val account = requestAccount(caller, arguments[2]) ?: return null
        val type = cryptoSignerTypesByName[caller.operation] ?: return null
        val isV3 = type == SignerType.NIP44_V3_ENCRYPT || type == SignerType.NIP44_V3_DECRYPT
        if (isV3 && account.isProxy) return rejectedCursor()
        val v3Kind = if (isV3) arguments.getOrNull(3)?.toIntOrNull() else null
        if (isV3 && v3Kind == null) {
            AmberLog.d(Amber.TAG, "NIP-44 v3 request missing/invalid kind")
            return rejectedCursor()
        }
        val request = CryptoRequest(type, content, arguments[1], v3Kind, if (isV3) arguments.getOrNull(4) ?: "" else "")
        val isEncrypt = type == SignerType.NIP04_ENCRYPT || type == SignerType.NIP44_ENCRYPT || type == SignerType.NIP44_V3_ENCRYPT
        return if (isEncrypt) encrypt(caller, account, request) else decrypt(caller, account, request)
    }

    private fun encrypt(
        caller: Caller,
        account: Account,
        request: CryptoRequest,
    ): Cursor? {
        val allowed = rememberedCryptoDecision(caller, account, request, plaintext = request.content, isEncrypt = true) ?: return null
        if (!allowed) return rejected(account, cryptoHistory(caller, request, accepted = false, ciphertext = NO_CIPHERTEXT_WAS_MADE))
        val ciphertext = runCrypto(caller, account, request)
            ?: if (account.isProxy) return rejected(account, cryptoHistory(caller, request, accepted = false, ciphertext = NO_CIPHERTEXT_WAS_MADE)) else COULD_NOT_DECRYPT
        val cursor = singleValueCursor(caller, ciphertext) ?: return null
        recordHistory(account, cryptoHistory(caller, request, accepted = true, ciphertext = ciphertext))
        autoSignNotifier?.notifyIfConfigured(
            AutoSignNotificationRequest(
                account = account,
                requesterId = caller.requesterId,
                callerPackageName = caller.packageName,
                type = request.type,
                kind = request.v3Kind,
            ),
        )
        return cursor
    }

    private fun decrypt(
        caller: Caller,
        account: Account,
        request: CryptoRequest,
    ): Cursor? {
        if (!isDecryptPreAuthorized(caller, account, request)) return null
        val plaintext = runCrypto(caller, account, request)
            ?: if (request.isV3 || account.isProxy) return rejected(account, cryptoHistory(caller, request, accepted = false, ciphertext = request.content)) else COULD_NOT_DECRYPT
        val allowed = rememberedCryptoDecision(caller, account, request, plaintext, isEncrypt = false) ?: return null
        val entry = cryptoHistory(caller, request, accepted = allowed, ciphertext = request.content)
        return if (allowed) {
            val cursor = singleValueCursor(caller, plaintext) ?: return null
            recordHistory(account, entry)
            autoSignNotifier?.notifyIfConfigured(
                AutoSignNotificationRequest(
                    account = account,
                    requesterId = caller.requesterId,
                    callerPackageName = caller.packageName,
                    type = request.type,
                    kind = request.v3Kind,
                ),
            )
            cursor
        } else {
            rejected(account, entry)
        }
    }

    private fun isDecryptPreAuthorized(
        caller: Caller,
        account: Account,
        request: CryptoRequest,
    ): Boolean {
        if (account.isProxy && !request.isV3) return true
        val permDao = accountRepository.daos(account.npub).permissionLookupDao
        val preAuthorized = permDao.getSignPolicy(caller.requesterId) == ACCEPT_ALL_SIGN_POLICY ||
            hasAnyAcceptingDecryptPermission(permDao, caller.requesterId, request.type, request.v3Kind, caller.operation)
        if (!preAuthorized) {
            AmberLog.d(
                Amber.TAG,
                "Skipping decrypt for ${caller.requesterId}: no relevant permission and signPolicy != 2 (I1 pre-auth)",
            )
        }
        return preAuthorized
    }

    private fun rememberedCryptoDecision(
        caller: Caller,
        account: Account,
        request: CryptoRequest,
        plaintext: String,
        isEncrypt: Boolean,
    ): Boolean? {
        if (account.isProxy && !request.isV3) return true
        val permDao = accountRepository.daos(account.npub).permissionLookupDao
        val contentType = if (request.isV3) null else permissionTypeFromContent(plaintext, isEncrypt, request.type)
        val permission = permDao.firstGrant(caller.requesterId, permissionLookupOrder(request.type, request.v3Kind, contentType))
        return isRemembered(permDao.getSignPolicy(caller.requesterId), permission)
    }

    @Suppress("RunBlocking")
    private fun runCrypto(
        caller: Caller,
        account: Account,
        request: CryptoRequest,
    ): String? = try {
        runBlocking {
            AmberUtils.encryptOrDecryptData(
                request.content,
                request.type,
                account,
                request.peerPubKey,
                request.v3Kind,
                request.v3Scope,
            ) ?: COULD_NOT_DECRYPT
        }
    } catch (e: Exception) {
        logFailure(account, caller, e.message ?: COULD_NOT_DECRYPT)
        null
    }

    private fun cryptoHistory(
        caller: Caller,
        request: CryptoRequest,
        accepted: Boolean,
        ciphertext: String,
    ): HistoryEntity {
        val keepsPeerKeyToDecryptOnDemand = (accepted || ciphertext.isNotEmpty()) && request.type in encryptDecryptSignerTypes && request.type != SignerType.DECRYPT_ZAP_EVENT
        return HistoryEntity(
            0,
            caller.requesterId,
            caller.operation,
            request.v3Kind,
            TimeUtils.now(),
            accepted,
            content = ciphertext,
            encryptionPubKey = if (keepsPeerKeyToDecryptOnDemand) request.peerPubKey else "",
            encryptionScope = if (request.isV3) request.v3Scope else "",
        )
    }

    @Suppress("RunBlocking")
    private fun signPsbt(
        caller: Caller,
        arguments: Array<String>?,
    ): Cursor? {
        val psbtHex = arguments?.first() ?: run {
            AmberLog.d(Amber.TAG, "No psbt")
            return null
        }
        val account = requestAccount(caller, arguments[2]) ?: return null
        val allowed = rememberedDecision(account, caller, "SIGN_PSBT") ?: return null
        if (!allowed) return rejected(account, history(caller, null, accepted = false, content = psbtHex))

        val result = try {
            runBlocking { account.signPsbt(psbtHex) }
        } catch (e: RemoteBunkerException) {
            AmberLog.d(Amber.TAG, "Failed to sign psbt via bunker", e)
            logFailure(account, caller, e.message ?: "Could not sign the psbt")
            return rejected(account, history(caller, null, accepted = false, content = psbtHex))
        } catch (e: Exception) {
            AmberLog.d(Amber.TAG, "Failed to sign psbt", e)
            logFailure(account, caller, e.message ?: "Could not sign the psbt")
            return if (account.isProxy) rejected(account, history(caller, null, accepted = false, content = psbtHex)) else null
        }
        val cursor = singleValueCursor(caller, result) ?: return null
        recordHistory(account, history(caller, null, accepted = true, content = psbtHex))
        autoSignNotifier?.notifyIfConfigured(
            AutoSignNotificationRequest(
                account = account,
                requesterId = caller.requesterId,
                callerPackageName = caller.packageName,
                type = SignerType.SIGN_PSBT,
                kind = null,
            ),
        )
        return cursor
    }

    private fun ping(
        caller: Caller,
        arguments: Array<String>?,
    ): Cursor? {
        val account = pingAccount(caller, arguments) ?: return null
        if (!verifyNativeCallerCertificate(account, caller)) return null
        captureCallerMetadataOffBinderThread(caller.context, caller.packageName, account)
        val allowed = rememberedDecision(account, caller, "PING") ?: return null
        recordHistory(account, history(caller, null, accepted = allowed))
        return if (allowed) MatrixCursor(arrayOf("signature", "result")).also { it.addRow(arrayOf<Any>("pong", "pong")) } else rejectedCursor()
    }

    private fun pingAccount(
        caller: Caller,
        arguments: Array<String>?,
    ): Account? {
        val npub = if (!arguments.isNullOrEmpty()) parsePubKey(arguments[0]) else null
        if (npub != null) return AccountStorage.loadSync(caller.context, npub)
        val savedAccounts = SavedAccounts.all(caller.context)
        return savedAccounts.firstNotNullOfOrNull { accountInfo ->
            val hasAccount = accountRepository.daos(accountInfo.npub).applicationDao.getByKeySyncRaw(caller.requesterId) != null
            if (hasAccount) AccountStorage.loadSync(caller.context, accountInfo.npub) else null
        } ?: AccountStorage.loadSync(caller.context)?.takeIf { it.isProxy }
            ?: savedAccounts.firstNotNullOfOrNull { accountInfo ->
                AccountStorage.loadSync(caller.context, accountInfo.npub)?.takeIf { it.isProxy }
            }
    }

    private fun hasAnyAcceptingDecryptPermission(
        permDao: PermissionLookupDao,
        requesterId: String,
        type: SignerType,
        v3Kind: Int?,
        stringType: String,
    ): Boolean {
        val now = TimeUtils.now()
        val lazyLookupsUntilOneAccepts: List<() -> ApplicationPermissionsEntity?> = if (v3Kind != null) {
            listOf(
                { permDao.getPermission(requesterId, type.toString(), v3Kind) },
                { permDao.getPermissionAllKinds(requesterId, type.toString()) },
            )
        } else {
            val nip = when (stringType) {
                "NIP04_DECRYPT" -> 4
                "NIP44_DECRYPT" -> 44
                else -> null
            }
            listOf<() -> ApplicationPermissionsEntity?>(
                { permDao.getPermission(requesterId, type.toString()) },
                { permDao.getPermission(requesterId, "DECRYPT_CLEAR_TEXT") },
                { permDao.getPermission(requesterId, "DECRYPT_EVENT") },
                { permDao.getPermission(requesterId, "DECRYPT_TAG_ARRAY") },
                { permDao.getPermission(requesterId, "DECRYPT_ZAP_EVENT") },
            ) + listOfNotNull(nip?.let { { permDao.getPermission(requesterId, "NIP", it) } })
        }
        return lazyLookupsUntilOneAccepts.any { it()?.activeDecision(now) == true }
    }

    private companion object {
        const val COULD_NOT_DECRYPT = "Could not decrypt the message"

        const val NO_CIPHERTEXT_WAS_MADE = ""

        const val ACCEPT_ALL_SIGN_POLICY = 2

        const val MAX_PENDING_HISTORY_WRITES = 512

        const val MAX_PENDING_LOG_WRITES = 256

        const val MAX_PENDING_METADATA_CAPTURES = 64

        val historyWriteLimiter = BoundedBackgroundWriter(MAX_PENDING_HISTORY_WRITES)

        val logWriteLimiter = BoundedBackgroundWriter(MAX_PENDING_LOG_WRITES)

        val metadataCaptureLimiter = BoundedBackgroundWriter(MAX_PENDING_METADATA_CAPTURES)

        val cryptoSignerTypesByName = listOf(
            SignerType.NIP04_DECRYPT,
            SignerType.NIP44_DECRYPT,
            SignerType.NIP04_ENCRYPT,
            SignerType.NIP44_ENCRYPT,
            SignerType.NIP44_V3_DECRYPT,
            SignerType.NIP44_V3_ENCRYPT,
            SignerType.DECRYPT_ZAP_EVENT,
        ).associateBy { it.name }
    }
}

private fun PermissionLookupDao.firstGrant(requesterId: String, order: List<PermissionKey>): ApplicationPermissionsEntity? = order.firstNotNullOfOrNull { (type, kind) ->
    when {
        kind != null -> getPermission(requesterId, type, kind)
        type == SignerType.NIP44_V3_ENCRYPT.name || type == SignerType.NIP44_V3_DECRYPT.name -> getPermissionAllKinds(requesterId, type)
        else -> getPermission(requesterId, type)
    }
}
