package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.Grant
import com.greenart7c3.nostrsigner.common.RequestedPermission
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.activeDecision
import com.greenart7c3.nostrsigner.common.generateBunkerPrivKey
import com.greenart7c3.nostrsigner.common.rememberedGrant
import com.greenart7c3.nostrsigner.common.replacesGrant
import com.greenart7c3.nostrsigner.common.revertedConnectKey
import com.greenart7c3.nostrsigner.common.revertedGrants
import com.greenart7c3.nostrsigner.common.signPolicyGrants
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.basicPermissions
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerRequestConnect
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val ALWAYS_GRANTED_ON_CONNECT = listOf(SignerType.GET_PUBLIC_KEY, SignerType.PING)

private val PendingBunkerRequest.isConnect: Boolean get() = request is BunkerRequestConnect || type == SignerType.CONNECT

fun BunkerEngine.approve(
    req: PendingBunkerRequest,
    rememberType: RememberType,
    grantedPermissions: List<Permission> = emptyList(),
    signPolicy: Int? = null,
    deleteAfter: Long? = null,
    accountNpub: String? = null,
    encryptionScope: EncryptionScope = req.defaultScope,
): Job = scope.launch { approveNow(req, rememberType, grantedPermissions, signPolicy, deleteAfter, accountNpub, encryptionScope) }

suspend fun BunkerEngine.approveNow(
    req: PendingBunkerRequest,
    rememberType: RememberType,
    grantedPermissions: List<Permission> = emptyList(),
    signPolicy: Int? = null,
    deleteAfter: Long? = null,
    accountNpub: String? = null,
    encryptionScope: EncryptionScope = req.defaultScope,
) = doApprove(req, rememberType, grantedPermissions, signPolicy, deleteAfter, accountNpub, encryptionScope)

fun BunkerEngine.reject(
    req: PendingBunkerRequest,
    rememberType: RememberType,
    encryptionScope: EncryptionScope = req.defaultScope,
): Job = scope.launch { rejectNow(req, rememberType, encryptionScope) }

suspend fun BunkerEngine.rejectNow(
    req: PendingBunkerRequest,
    rememberType: RememberType,
    encryptionScope: EncryptionScope = req.defaultScope,
) = doReject(req, rememberType, encryptionScope)

private suspend fun BunkerEngine.doApprove(
    req: PendingBunkerRequest,
    rememberType: RememberType,
    grantedPermissions: List<Permission>,
    signPolicy: Int?,
    deleteAfter: Long?,
    accountNpub: String?,
    encryptionScope: EncryptionScope,
) {
    PassphraseLock.touch()
    removePending(req)
    val acc = approvingAccount(req, accountNpub)
    val store = AmberDesktop.store(acc.npub)
    val savedApplication = if (req.isLocalSocket) store.savedSocketApplication(req) else savedConnection(req, acc, store)
    val grantsBefore = savedApplication?.permissions?.toList().orEmpty()
    val relays = approvalRelays(req, savedApplication)

    val connectionRevokedWhileQueued = savedApplication == null && !req.isConnect
    if (connectionRevokedWhileQueued) {
        answer(req, acc, req.signerPrivKey, BunkerResponse(req.request.id, "", PendingErrors.CONNECTION_REVOKED), relays)
        return
    }

    var application = savedApplication ?: newApplication(req, acc, relays, signPolicy ?: acc.signPolicy, deleteAfter ?: 0L)
    application = application.copy(
        app = application.app.copy(isConnected = true, lastUsed = TimeUtils.now()),
        permissions = application.permissions.toMutableList(),
    )

    if (req.type == SignerType.CONNECT) {
        application = applyConnect(application, signPolicy ?: acc.signPolicy, deleteAfter, grantedPermissions)
    } else if (rememberType != RememberType.NEVER && req.canRemember(encryptionScope)) {
        acceptOrRejectPermission(application, req.type, req.permissionKind(encryptionScope), true, rememberType, req.encryptedContent, encryptionScope, req.permissionRelay(encryptionScope))
    }

    store.upsert(application)
    val grantsAfter = application.permissions.toList()
    store.addHistory(HistoryRecord(application.app.key, req.type.toString(), req.kind, TimeUtils.now(), true))

    val response = approvedResult(req, acc)
    if (req.responder == null) checkForNewRelaysAndUpdateAllFilters()
    val delivered = answer(
        req,
        acc,
        application.app.localKey.ifEmpty { req.signerPrivKey },
        BunkerResponse(req.request.id, response, null),
        application.app.normalizedRelays().ifEmpty { relays },
    )
    if (!delivered && rememberType != RememberType.NEVER) revertApproval(req, store, application.app, grantsBefore, grantsAfter)
}

private fun approvedResult(req: PendingBunkerRequest, acc: DesktopAccount): String = when {
    req.type != SignerType.CONNECT -> req.result
    req.isLocalSocket -> acc.hexKey
    else -> req.nostrConnectSecret.ifBlank { req.result }
}

private suspend fun BunkerEngine.revertApproval(req: PendingBunkerRequest, store: AccountStore, approved: AppRecord, grantsBefore: List<AppPermissionRecord>, grantsAfter: List<AppPermissionRecord>) {
    val key = approved.key
    store.addLog(key, "bunker response", "The reply did not reach the client, so its approval was taken back")
    failedReplies.tryEmit(Unit)
    if (req.type == SignerType.CONNECT) {
        store.delete(key)
        revertedConnectKey(req.isNostrConnectUri, approved.secret)?.let { secret ->
            store.upsert(AppWithPermissions(approved.copy(key = secret, isConnected = false), grantsAfter.toMutableList()))
        }
        if (req.responder == null) checkForNewRelaysAndUpdateAllFilters()
        return
    }
    val current = store.lookup.getByKey(key) ?: return
    store.upsert(current.copy(permissions = revertedGrants(current.permissions, grantsBefore, grantsAfter).toMutableList()))
}

private suspend fun approvingAccount(req: PendingBunkerRequest, accountNpub: String?): DesktopAccount = accountNpub
    ?.takeIf { it != req.account.npub && req.canSwitchAccount }
    ?.let { AmberDesktop.account(it) }
    ?: req.account

private fun savedConnection(req: PendingBunkerRequest, acc: DesktopAccount, store: AccountStore): AppWithPermissions? {
    val key = req.localKey
    val secret = (req.request as? BunkerRequestConnect)?.secret?.takeIf { it.isNotBlank() }
    if (secret != null && acc.npub != req.account.npub) {
        val sourceStore = AmberDesktop.store(req.account.npub)
        sourceStore.lookup.getByKey(secret)?.let { placeholder ->
            sourceStore.delete(placeholder.app.key)
            store.upsert(placeholder.copy(app = placeholder.app.copy(pubKey = acc.hexKey)))
        }
    }

    var savedApplication = store.unexpiredConnection(key)
    if (connectionToReplace(req, acc.npub) != null) {
        store.discardReplacedConnectionWithGrantsAndRelays(key)
        savedApplication = null
    }
    if (savedApplication == null && secret != null) {
        store.lookup.getByKey(secret)?.let { placeholder ->
            store.delete(placeholder.app.key)
            savedApplication = placeholder.copy(app = placeholder.app.copy(key = key))
            store.upsert(savedApplication)
        }
    }
    return savedApplication
}

private fun AccountStore.savedSocketApplication(req: PendingBunkerRequest): AppWithPermissions? = unexpiredConnection(req.localKey)
    ?: req.socketSecretHash.takeIf { req.isConnect && it.isNotEmpty() }?.let(lookup::activeSocketAppBySecretHash)

private fun approvalRelays(req: PendingBunkerRequest, savedApplication: AppWithPermissions?): List<NormalizedRelayUrl> {
    if (req.isLocalSocket) return emptyList()
    val newConnectionRelays = if (req.isNostrConnectUri) req.relays.ifEmpty { AmberDesktop.newBunkerRelays() } else AmberDesktop.newBunkerRelays()
    return savedApplication?.app?.normalizedRelays()?.ifEmpty { BunkerRelays.defaultRelays() } ?: newConnectionRelays
}

private fun newApplication(
    req: PendingBunkerRequest,
    acc: DesktopAccount,
    relays: List<NormalizedRelayUrl>,
    signPolicy: Int,
    deleteAfter: Long,
): AppWithPermissions {
    val secret = (req.request as? BunkerRequestConnect)?.secret ?: ""
    return AppWithPermissions(
        app = AppRecord(
            key = req.localKey,
            name = req.appName,
            relays = relays.map { it.url },
            url = req.appUrl,
            icon = req.appIcon,
            pubKey = acc.hexKey,
            isConnected = true,
            secret = secret,
            useSecret = secret.isNotBlank(),
            signPolicy = signPolicy,
            deleteAfter = deleteAfter,
            lastUsed = TimeUtils.now(),
            transport = if (req.isLocalSocket) TRANSPORT_SOCKET else TRANSPORT_NIP46,
            socketSecretHash = req.socketSecretHash,
            localKey = if (req.request is BunkerRequestConnect && !req.isLocalSocket) generateBunkerPrivKey() else "",
        ),
    )
}

private fun applyConnect(
    application: AppWithPermissions,
    signPolicy: Int,
    deleteAfter: Long?,
    grantedPermissions: List<Permission>,
): AppWithPermissions {
    val result = application.copy(
        app = application.app.copy(signPolicy = signPolicy, deleteAfter = deleteAfter ?: application.app.deleteAfter),
        permissions = application.permissions.toMutableList(),
    )
    applySignPolicy(result, signPolicy, grantedPermissions)
    val now = TimeUtils.now()
    ALWAYS_GRANTED_ON_CONNECT.forEach { type ->
        if (result.permissions.none { it.type == type.toString() && it.isActivePermanentAllow(now) }) {
            result.permissions.removeIf { it.type == type.toString() && it.kind == null }
            result.permissions.add(AppPermissionRecord(type.toString(), null, true, RememberType.ALWAYS.screenCode, Long.MAX_VALUE / 1000, 0))
        }
    }
    return result
}

private suspend fun BunkerEngine.answer(
    req: PendingBunkerRequest,
    acc: DesktopAccount,
    signerPrivKey: String,
    response: BunkerResponse,
    relays: List<NormalizedRelayUrl>,
): Boolean {
    val respond = req.responder ?: return sendResponse(acc, signerPrivKey, req.localKey, req.encryptionType, response, relays, incomingRelay = req.requestRelay) || relays.isEmpty()
    respond(response)
    return true
}
private suspend fun BunkerEngine.doReject(
    req: PendingBunkerRequest,
    rememberType: RememberType,
    encryptionScope: EncryptionScope,
) {
    PassphraseLock.touch()
    removePending(req)
    val acc = req.account
    val store = AmberDesktop.store(acc.npub)
    val key = req.localKey

    val savedApplication = store.lookup.getByKey(key)
    val defaultRelays = BunkerRelays.defaultRelays()
    val newConnectionRelays = if (req.isNostrConnectUri) {
        req.relays.ifEmpty { defaultRelays }
    } else {
        defaultRelays
    }
    val relays = if (req.isLocalSocket) {
        emptyList()
    } else {
        savedApplication?.app?.normalizedRelays()?.ifEmpty { defaultRelays } ?: newConnectionRelays
    }

    if (savedApplication != null && !req.isConnect) {
        val updatedApplication = savedApplication.copy(permissions = savedApplication.permissions.toMutableList())
        if (rememberType != RememberType.NEVER && req.canRemember(encryptionScope)) {
            acceptOrRejectPermission(updatedApplication, req.type, req.permissionKind(encryptionScope), false, rememberType, req.encryptedContent, encryptionScope, req.permissionRelay(encryptionScope))
        }
        store.upsert(updatedApplication)
        store.addHistory(HistoryRecord(key, req.type.toString(), req.kind, TimeUtils.now(), false))
    }

    req.responder?.let { respond ->
        respond(BunkerResponse(req.request.id, "", "user rejected"))
        return
    }

    val signerPrivKey = savedApplication?.app?.localKey?.ifEmpty { null } ?: req.signerPrivKey
    sendResponse(
        acc,
        signerPrivKey,
        key,
        req.encryptionType,
        BunkerResponse(req.request.id, "", "user rejected"),
        relays,
        incomingRelay = req.requestRelay,
    )
}

private fun applySignPolicy(
    application: AppWithPermissions,
    signPolicy: Int,
    permissions: List<Permission>,
) {
    val now = TimeUtils.now()
    val grants = signPolicyGrants(signPolicy, basicPermissions.map { it.requested() }, permissions.filter { it.checked }.map { it.requested() }) { type, kind ->
        application.permissions.any { it.type == type && it.kind == kind && it.isActivePermanentAllow(now) }
    }
    grants?.forEach { grant ->
        application.permissions.removeIf { replacesGrant(grant.type, grant.kind, grant.relay, null, it.type, it.kind, it.relay) }
        application.permissions.add(grant.toRecord())
    }
}

private fun AppPermissionRecord.isActivePermanentAllow(now: Long): Boolean = acceptable &&
    rememberType == RememberType.ALWAYS.screenCode &&
    activeDecision(acceptable, acceptUntil, rejectUntil, now) == true

private fun Permission.requested() = RequestedPermission(type, kind)

private fun Grant.toRecord() = AppPermissionRecord(type, kind, acceptable, rememberType, acceptUntil, rejectUntil, relay)

private fun acceptOrRejectPermission(
    application: AppWithPermissions,
    type: SignerType,
    kind: Int?,
    accepted: Boolean,
    rememberType: RememberType,
    content: EncryptedContent? = null,
    scope: EncryptionScope = EncryptionScope.ALL,
    relay: String = "",
) {
    val remembered = rememberedGrant(type, type.contentPermissionType(content), scope == EncryptionScope.ALL, kind, accepted, rememberType.screenCode, relay, TimeUtils.now())
    application.permissions.removeIf { remembered.replaces(it.type, it.kind, it.relay) }
    application.permissions.add(remembered.grant.toRecord())
}

private fun AccountStore.unexpiredConnection(key: String): AppWithPermissions? = lookup.getByKey(key)?.takeUnless { it.app.isExpired() }

private fun AccountStore.discardReplacedConnectionWithGrantsAndRelays(key: String) = delete(key)
