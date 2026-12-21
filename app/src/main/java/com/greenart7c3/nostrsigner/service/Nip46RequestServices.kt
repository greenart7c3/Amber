package com.greenart7c3.nostrsigner.service

import com.greenart7c3.nostrsigner.common.UNVERIFIED_REPLY_ATTEMPTS
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.database.BoundedBackgroundWriter
import com.greenart7c3.nostrsigner.database.HistoryDao
import com.greenart7c3.nostrsigner.database.HistoryEntity
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip46RemoteSigner.BunkerResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class Nip46RequestServices(
    val settingsStore: SettingsStore,
    val accountRepository: AccountRepository,
    val scope: CoroutineScope,
    val bunkerResponder: BunkerResponder,
    val log: (text: String, url: String, npub: String?) -> Unit,
    val autoSignNotifier: AutoSignNotifier? = null,
    private val historyWriteLimiter: BoundedBackgroundWriter = BoundedBackgroundWriter(DEFAULT_MAX_PENDING_HISTORY_WRITES),
    private val dispatchReply: (suspend () -> Unit) -> Unit = { block -> scope.launch { block() } },
) {
    fun refuse(acc: Account, request: AmberBunkerRequest, error: String, attempts: Int = UNVERIFIED_REPLY_ATTEMPTS) {
        sendResponse(
            acc = acc,
            request = request,
            response = BunkerResponse(request.request.id, "", error),
            relays = request.relays.ifEmpty { settingsStore.settings.defaultRelays },
            attempts = attempts,
        )
    }

    fun reply(a: Admitted, result: String?, error: String? = null, onDone: (Boolean) -> Unit = { }) {
        dispatchReply {
            bunkerResponder.sendBunkerResponse(
                account = a.acc,
                bunkerRequest = a.request,
                bunkerResponse = BunkerResponse(a.id, result, error),
                relays = a.relays,
                onLoading = { },
                onDone = onDone,
            )
        }
    }

    fun sendResponse(
        acc: Account,
        request: AmberBunkerRequest,
        response: BunkerResponse,
        relays: List<NormalizedRelayUrl>,
        attempts: Int = UNVERIFIED_REPLY_ATTEMPTS,
    ) {
        dispatchReply {
            bunkerResponder.sendBunkerResponse(
                account = acc,
                bunkerRequest = request,
                bunkerResponse = response,
                relays = relays,
                onLoading = {},
                onDone = {},
                attempts = attempts,
            )
        }
    }

    fun recordHistory(npub: String, entry: HistoryEntity) {
        if (settingsStore.settings.privacyMode) return
        val boundedContent = HistoryDao.contentToStore(entry)
        val boundedEntry = if (boundedContent === entry.content) entry else entry.copy(content = boundedContent)
        historyWriteLimiter.launchIfCapacity(scope) {
            accountRepository.getHistoryDatabase(npub).dao().addHistory(listOf(boundedEntry), npub)
        }
    }

    private companion object {
        const val DEFAULT_MAX_PENDING_HISTORY_WRITES = 512
    }
}
