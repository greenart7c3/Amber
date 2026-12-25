package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.d_request_approved
import com.greenart7c3.nostrsigner.commonsui.d_request_rejected
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.desktop.Session
import com.greenart7c3.nostrsigner.desktop.core.AccountsStore
import com.greenart7c3.nostrsigner.desktop.core.AmberDesktop
import com.greenart7c3.nostrsigner.desktop.core.DeleteAfterType
import com.greenart7c3.nostrsigner.desktop.core.EncryptedContent
import com.greenart7c3.nostrsigner.desktop.core.EncryptionScope
import com.greenart7c3.nostrsigner.desktop.core.PassphraseLock
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.rememberTypeDisplayOrder
import kotlinx.coroutines.flow.MutableStateFlow

data class ConnectChoice(
    val signPolicy: Int,
    val granted: List<Permission>,
    val accountNpub: String,
    val deleteAfter: DeleteAfterType? = DeleteAfterType.NEVER,
)

data class RequestGroup(
    val type: SignerType,
    val kind: Int?,
    val content: EncryptedContent?,
    val requests: List<PendingBunkerRequest>,
) {
    val id: String get() = requests.first().let { "${it.account.npub}:${it.localKey}:$type:$kind:${content?.type}:${content?.eventKind}" }
}

data class RequestApp(val groups: List<RequestGroup>) {
    val first: PendingBunkerRequest get() = groups.first().requests.first()
    val requests: List<PendingBunkerRequest> get() = groups.flatMap { it.requests }
}

fun singleRequest(pending: List<PendingBunkerRequest>): PendingBunkerRequest? = pending.firstOrNull { it.type == SignerType.CONNECT } ?: pending.singleOrNull()

fun batchApps(pending: List<PendingBunkerRequest>): List<RequestApp> = pending
    .filter { it.type != SignerType.CONNECT }
    .groupBy { it.account.npub to it.localKey }
    .values
    .map { requests ->
        RequestApp(
            requests.groupBy { Triple(it.type, it.kind, it.encryptedContent) }
                .map { (key, items) -> RequestGroup(key.first, key.second, key.third, items) }
                .sortedWith(compareBy({ it.type.ordinal }, { it.content?.type?.ordinal ?: -1 }, { it.kind ?: -1 })),
        )
    }

fun displayedRequests(pending: List<PendingBunkerRequest>): List<PendingBunkerRequest> = singleRequest(pending)?.let(::listOf) ?: batchApps(pending).flatMap { it.requests }

object UiState {
    val currentRoute = MutableStateFlow<Route>(Route.Applications)
    val selectedApplication = MutableStateFlow<String?>(null)
    val selectedRequestId = MutableStateFlow<String?>(null)
    val detailsRequestId = MutableStateFlow<String?>(null)

    fun navigate(route: Route) {
        selectedApplication.value = null
        currentRoute.value = route
    }

    fun selectedRequest(): PendingBunkerRequest? {
        val shown = displayedRequests(AmberDesktop.engine.pending.value)
        return shown.firstOrNull { it.queueKey == selectedRequestId.value } ?: shown.firstOrNull()
    }

    fun moveRequestSelection(delta: Int) {
        val pending = displayedRequests(AmberDesktop.engine.pending.value)
        if (pending.isEmpty()) return
        val current = pending.indexOfFirst { it.queueKey == selectedRequestId.value }.coerceAtLeast(0)
        selectedRequestId.value = pending[(current + delta).coerceIn(0, pending.size - 1)].queueKey
    }

    fun pruneRequestState(pending: List<PendingBunkerRequest>) {
        val ids = pending.map { it.queueKey }.toSet()
        if (selectedRequestId.value !in ids) {
            selectedRequestId.value = displayedRequests(pending).firstOrNull()?.queueKey
        }
        if (RequestChoices.rememberChoices.value.keys.any { it !in ids }) {
            RequestChoices.rememberChoices.value = RequestChoices.rememberChoices.value.filterKeys { it in ids }
        }
        if (RequestChoices.connectChoices.value.keys.any { it !in ids }) {
            RequestChoices.connectChoices.value = RequestChoices.connectChoices.value.filterKeys { it in ids }
        }
        if (RequestChoices.scopeChoices.value.keys.any { it !in ids }) {
            RequestChoices.scopeChoices.value = RequestChoices.scopeChoices.value.filterKeys { it in ids }
        }
        if (BatchDecisions.batchApproved.value.keys.any { it !in ids }) {
            BatchDecisions.batchApproved.value = BatchDecisions.batchApproved.value.filterKeys { it in ids }
        }
        if (BatchDecisions.autoDeniedKeys.value.any { it !in ids }) {
            BatchDecisions.autoDeniedKeys.value = BatchDecisions.autoDeniedKeys.value.filterTo(mutableSetOf()) { it in ids }
        }
        if (detailsRequestId.value != null && detailsRequestId.value !in ids) {
            detailsRequestId.value = null
        }
    }
}

object RequestKeyboard {
    fun toggleSelectedBatchApproval(wholeGroup: Boolean = false): Boolean {
        if (singleRequest(AmberDesktop.engine.pending.value) != null) return false
        val request = UiState.selectedRequest()?.takeIf { it.queueKey in BatchDecisions.batchApproved.value } ?: return false
        val targets = if (wholeGroup) choiceTargets(request) else listOf(request)
        BatchDecisions.setBatchApproved(targets, !targets.all { BatchDecisions.batchApproved.value[it.queueKey] == true })
        return true
    }

    private fun choiceTargets(request: PendingBunkerRequest): List<PendingBunkerRequest> {
        val pending = AmberDesktop.engine.pending.value
        if (singleRequest(pending) != null) return listOf(request)
        return batchApps(pending).flatMap { it.groups }.firstOrNull { request in it.requests }?.requests ?: listOf(request)
    }

    fun cycleRememberChoice(delta: Int) {
        val request = UiState.selectedRequest() ?: return
        if (request.type == SignerType.CONNECT) {
            val choice = RequestChoices.connectChoiceFor(request)
            val order: List<DeleteAfterType?> = if (request.existingDeleteAfter > 0L) {
                listOf(null) + DeleteAfterType.entries
            } else {
                DeleteAfterType.entries
            }
            val current = order.indexOf(choice.deleteAfter).coerceAtLeast(0)
            RequestChoices.setConnectChoice(request.queueKey, choice.copy(deleteAfter = order[(current + delta).mod(order.size)]))
            return
        }
        val order = rememberTypeDisplayOrder
        val current = order.indexOf(RequestChoices.rememberChoiceFor(request.queueKey)).coerceAtLeast(0)
        val next = (current + delta).mod(order.size)
        RequestChoices.setGroupRemember(choiceTargets(request), order[next])
    }

    fun setSelectedSignPolicy(policy: Int): Boolean {
        val request = UiState.selectedRequest()?.takeIf { it.type == SignerType.CONNECT } ?: return false
        RequestChoices.setConnectChoice(request.queueKey, RequestChoices.connectChoiceFor(request).copy(signPolicy = policy))
        return true
    }

    fun showSelectedDetails(): Boolean {
        val request = UiState.selectedRequest()?.takeIf { RequestDetails.of(it) != null } ?: return false
        UiState.detailsRequestId.value = request.queueKey
        return true
    }

    fun toggleSelectedScope(): Boolean {
        val request = UiState.selectedRequest()?.takeIf { it.hasScopeChoice } ?: return false
        val next = if (RequestChoices.scopeChoiceFor(request) == EncryptionScope.ALL) EncryptionScope.SPECIFIC else EncryptionScope.ALL
        RequestChoices.setGroupScope(choiceTargets(request), next)
        return true
    }

    fun cycleSelectedAccount(): Boolean {
        val request = UiState.selectedRequest()?.takeIf { it.canSwitchAccount } ?: return false
        val npubs = AccountsStore.accounts.value.map { it.npub }
        if (npubs.size < 2) return false
        val choice = RequestChoices.connectChoiceFor(request)
        val next = npubs[(npubs.indexOf(choice.accountNpub) + 1).mod(npubs.size)]
        RequestChoices.setConnectChoice(request.queueKey, choice.copy(accountNpub = next))
        return true
    }
}

val isMacOs: Boolean = System.getProperty("os.name").lowercase().contains("mac")

fun shortcutLabel(key: String, shift: Boolean = false): String = buildString {
    append(if (isMacOs) "⌘" else "Ctrl+")
    if (shift) append(if (isMacOs) "⇧" else "Shift+")
    append(key)
}

fun handleShortcut(
    event: KeyEvent,
    hideWindow: () -> Unit,
    quit: () -> Unit,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false

    val loggedIn = Session.account.value != null && !PassphraseLock.isLocked()

    val readOnlyDetailsDialogOpen = UiState.detailsRequestId.value != null

    val ctrlOrCmdHeld = if (isMacOs) event.isMetaPressed else event.isCtrlPressed
    return if (ctrlOrCmdHeld) {
        ctrlOrCmdShortcut(event, loggedIn, readOnlyDetailsDialogOpen, hideWindow, quit)
    } else {
        plainShortcut(event, loggedIn, readOnlyDetailsDialogOpen)
    }
}

private inline fun consumed(action: () -> Unit): Boolean {
    action()
    return true
}

private fun plainShortcut(
    event: KeyEvent,
    loggedIn: Boolean,
    detailsOpen: Boolean,
): Boolean {
    if (event.key == Key.Escape && UiState.selectedApplication.value != null) {
        UiState.selectedApplication.value = null
        return true
    }
    val incomingRequestsListShown = loggedIn &&
        UiState.currentRoute.value == Route.IncomingRequest &&
        UiState.selectedApplication.value == null &&
        !detailsOpen &&
        AmberDesktop.engine.pending.value.isNotEmpty()
    return incomingRequestsListShown && incomingRequestKey(event)
}

private fun incomingRequestKey(event: KeyEvent): Boolean = when (event.key) {
    Key.DirectionUp -> consumed { UiState.moveRequestSelection(-1) }
    Key.DirectionDown -> consumed { UiState.moveRequestSelection(1) }
    Key.DirectionLeft -> consumed { RequestKeyboard.cycleRememberChoice(-1) }
    Key.DirectionRight -> consumed { RequestKeyboard.cycleRememberChoice(1) }
    Key.One -> RequestKeyboard.setSelectedSignPolicy(0)
    Key.Two -> RequestKeyboard.setSelectedSignPolicy(1)
    Key.Three -> RequestKeyboard.setSelectedSignPolicy(2)
    Key.A -> RequestKeyboard.cycleSelectedAccount()
    Key.S -> RequestKeyboard.toggleSelectedScope()
    Key.D -> RequestKeyboard.showSelectedDetails()
    Key.Spacebar -> RequestKeyboard.toggleSelectedBatchApproval(wholeGroup = event.isShiftPressed)
    else -> false
}

private fun ctrlOrCmdShortcut(
    event: KeyEvent,
    loggedIn: Boolean,
    detailsOpen: Boolean,
    hideWindow: () -> Unit,
    quit: () -> Unit,
): Boolean {
    sidebarOrderNavigationKeys[event.key]?.let { route -> return loggedIn && consumed { UiState.navigate(route) } }
    return otherCtrlOrCmdShortcut(event, loggedIn, detailsOpen, hideWindow, quit)
}

private val sidebarOrderNavigationKeys = mapOf(
    Key.One to Route.IncomingRequest,
    Key.Two to Route.Applications,
    Key.Three to Route.Relays,
    Key.Four to Route.Settings,
)

private fun otherCtrlOrCmdShortcut(
    event: KeyEvent,
    loggedIn: Boolean,
    detailsOpen: Boolean,
    hideWindow: () -> Unit,
    quit: () -> Unit,
): Boolean = when (event.key) {
    Key.Enter -> loggedIn && !detailsOpen && answerSelectedRequest(reject = event.isShiftPressed)
    Key.L -> PassphraseLock.isEnabled() && !PassphraseLock.isLocked() && consumed { PassphraseLock.lock() }
    Key.M, Key.W -> consumed(hideWindow)
    Key.Q -> consumed(quit)
    else -> false
}

private fun answerSelectedRequest(reject: Boolean): Boolean {
    val batchShown = singleRequest(AmberDesktop.engine.pending.value) == null
    if (batchShown) return !reject && BatchDecisions.confirmBatch()
    val request = UiState.selectedRequest() ?: return false
    if (reject) {
        RequestChoices.reject(request)
        Toaster.toast(getStringBlocking(Res.string.d_request_rejected))
    } else {
        RequestChoices.approve(request)
        Toaster.toast(getStringBlocking(Res.string.d_request_approved))
    }
    return true
}
