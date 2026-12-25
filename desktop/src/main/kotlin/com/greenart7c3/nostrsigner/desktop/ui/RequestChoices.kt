package com.greenart7c3.nostrsigner.desktop.ui

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.DeleteAfterType
import com.greenart7c3.nostrsigner.desktop.core.EncryptionScope
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.RememberType
import com.greenart7c3.nostrsigner.desktop.core.approve
import com.greenart7c3.nostrsigner.desktop.core.approveNow
import com.greenart7c3.nostrsigner.desktop.core.reject
import com.greenart7c3.nostrsigner.desktop.core.rejectNow
import com.greenart7c3.nostrsigner.desktop.core.removePending
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

object RequestChoices {
    val rememberChoices = MutableStateFlow<Map<String, RememberType>>(emptyMap())
    val scopeChoices = MutableStateFlow<Map<String, EncryptionScope>>(emptyMap())

    fun scopeChoiceFor(request: PendingBunkerRequest): EncryptionScope = scopeChoices.value[request.queueKey] ?: request.defaultScope

    fun setScopeChoice(requestId: String, scope: EncryptionScope) {
        scopeChoices.value += (requestId to scope)
    }

    val connectChoices = MutableStateFlow<Map<String, ConnectChoice>>(emptyMap())

    fun connectChoiceFor(request: PendingBunkerRequest): ConnectChoice = connectChoices.value[request.queueKey] ?: ConnectChoice(
        signPolicy = request.account.signPolicy,
        granted = request.requestedPermissions.map { it.copy() },
        accountNpub = request.account.npub,
        deleteAfter = if (request.existingDeleteAfter > 0L) null else DeleteAfterType.NEVER,
    )

    fun setConnectChoice(requestId: String, choice: ConnectChoice) {
        connectChoices.value += (requestId to choice)
    }

    fun approve(request: PendingBunkerRequest) {
        if (request.type == SignerType.CONNECT) {
            val choice = connectChoiceFor(request)
            AmberDesktop.engine.approve(
                request,
                RememberType.ALWAYS,
                choice.granted,
                signPolicy = choice.signPolicy,
                deleteAfter = choice.deleteAfter?.deleteAt(),
                accountNpub = choice.accountNpub,
            )
        } else {
            AmberDesktop.engine.approve(
                request,
                rememberChoiceFor(request.queueKey),
                encryptionScope = scopeChoiceFor(request),
            )
        }
    }

    fun reject(request: PendingBunkerRequest) {
        AmberDesktop.engine.reject(request, rememberChoiceFor(request.queueKey), scopeChoiceFor(request))
    }

    fun setGroupRemember(requests: List<PendingBunkerRequest>, type: RememberType) {
        rememberChoices.value += requests.associate { it.queueKey to type }
    }

    fun setGroupScope(requests: List<PendingBunkerRequest>, scope: EncryptionScope) {
        scopeChoices.value += requests.associate { it.queueKey to scope }
    }

    fun rememberChoiceFor(requestId: String): RememberType = rememberChoices.value[requestId] ?: RememberType.NEVER

    fun setRememberChoice(requestId: String, type: RememberType) {
        rememberChoices.value += (requestId to type)
    }
}

object BatchDecisions {
    val batchApproved = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val autoDeniedKeys = MutableStateFlow<Set<String>>(emptySet())

    fun seedBatch(requests: List<PendingBunkerRequest>) {
        val missing = requests.filter { it.queueKey !in batchApproved.value }
        if (missing.isEmpty()) return
        val isNewBatch = batchApproved.value.isEmpty()
        batchApproved.value += missing.associate { it.queueKey to isNewBatch }
        if (!isNewBatch) {
            autoDeniedKeys.value += missing.map { it.queueKey }
        }
    }

    fun setBatchApproved(requests: List<PendingBunkerRequest>, approved: Boolean) {
        val keys = requests.map { it.queueKey }
        batchApproved.value += keys.associateWith { approved }
        if (autoDeniedKeys.value.isNotEmpty()) {
            autoDeniedKeys.value -= keys.toSet()
        }
    }

    fun confirmBatch(): Boolean {
        val pending = AmberDesktop.engine.pending.value
        if (singleRequest(pending) != null) return false
        val decisions = batchApproved.value
        if (decisions.isEmpty()) return false
        val autoDenied = autoDeniedKeys.value
        val actions = batchApps(pending).flatMap { it.requests }.mapNotNull { request ->
            val approved = decisions[request.queueKey] ?: return@mapNotNull null
            ConfirmedBatchAction(
                request = request,
                approved = approved,
                rememberType = if (!approved && request.queueKey in autoDenied) {
                    RememberType.NEVER
                } else {
                    RequestChoices.rememberChoiceFor(request.queueKey)
                },
                encryptionScope = RequestChoices.scopeChoiceFor(request),
            )
        }
        if (actions.isEmpty()) return false
        val answeredKeys = actions.map { it.request.queueKey }.toSet()
        actions.forEach { AmberDesktop.engine.removePending(it.request) }
        batchApproved.value -= answeredKeys
        autoDeniedKeys.value -= answeredKeys
        AmberDesktop.engine.scope.launch {
            actions.forEach { action ->
                if (action.approved) {
                    AmberDesktop.engine.approveNow(
                        action.request,
                        action.rememberType,
                        encryptionScope = action.encryptionScope,
                    )
                } else {
                    AmberDesktop.engine.rejectNow(
                        action.request,
                        action.rememberType,
                        encryptionScope = action.encryptionScope,
                    )
                }
            }
        }
        return true
    }
}

private data class ConfirmedBatchAction(
    val request: PendingBunkerRequest,
    val approved: Boolean,
    val rememberType: RememberType,
    val encryptionScope: EncryptionScope,
)
