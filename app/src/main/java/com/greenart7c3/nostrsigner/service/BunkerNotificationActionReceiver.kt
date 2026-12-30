package com.greenart7c3.nostrsigner.service

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.greenart7c3.nostrsigner.AccountStorage
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.allowsQuickApprove
import com.greenart7c3.nostrsigner.common.nip44v3Kind
import com.greenart7c3.nostrsigner.common.nip46SignerType
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.data.AccountRepository
import com.greenart7c3.nostrsigner.data.SettingsStore
import com.greenart7c3.nostrsigner.models.Account
import com.greenart7c3.nostrsigner.models.AmberBunkerRequest
import com.greenart7c3.nostrsigner.ui.RememberType
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip19Bech32.bech32.bechToBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class BunkerNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        BunkerNotificationActions.handle(context, intent)
    }

    companion object {
        const val ACTION_APPROVE = "com.greenart7c3.nostrsigner.ACTION_BUNKER_APPROVE"
        const val ACTION_DENY = "com.greenart7c3.nostrsigner.ACTION_BUNKER_DENY"
        const val EXTRA_QUEUE_KEY = "queue_key"
    }
}

object BunkerNotificationActions {
    private var handler: BunkerNotificationActionHandler? = null

    fun install(
        settingsStore: SettingsStore,
        accountRepository: AccountRepository,
        bunkerResponderProvider: () -> BunkerResponder,
        appScope: CoroutineScope,
    ) {
        handler = BunkerNotificationActionHandler(
            settingsStore = settingsStore,
            accountRepository = accountRepository,
            bunkerResponderProvider = bunkerResponderProvider,
            scope = appScope,
        )
    }

    internal fun handle(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val queueKey = intent.getStringExtra(BunkerNotificationActionReceiver.EXTRA_QUEUE_KEY) ?: return
        handler?.handle(context.applicationContext ?: context, action, queueKey)
    }
}

internal fun AmberBunkerRequest.allowsQuickApprove(): Boolean {
    val type = nip46SignerType(request.method)
    val kind = bunkerRequestKind(this, type)
    if (!allowsQuickApprove(type, kind)) return false
    return when (type) {
        SignerType.SIGN_EVENT -> {
            val event = signedEvent ?: return false
            val accountHexKey = runCatching { currentAccount.bechToBytes().toHexKey() }.getOrNull()
            event.pubKey == accountHexKey || isPrivateEvent(event.kind, event.tags)
        }
        SignerType.NIP04_ENCRYPT, SignerType.NIP44_ENCRYPT, SignerType.NIP44_V3_ENCRYPT -> encryptedData != null
        else -> true
    }
}

internal fun bunkerRequestKind(request: AmberBunkerRequest, type: SignerType): Int? = when (type) {
    SignerType.SIGN_EVENT -> request.signedEvent?.kind
    SignerType.NIP44_V3_ENCRYPT, SignerType.NIP44_V3_DECRYPT -> request.request.nip44v3Kind()
    else -> null
}

internal fun isKeyguardOrDeviceLocked(context: Context): Boolean {
    val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return true
    return keyguard.isKeyguardLocked || keyguard.isDeviceLocked
}

internal class BunkerNotificationActionHandler(
    private val settingsStore: SettingsStore,
    private val accountRepository: AccountRepository,
    private val bunkerResponderProvider: () -> BunkerResponder,
    private val scope: CoroutineScope,
    private val loadAccount: suspend (Context, String) -> Account? = { ctx, npub -> AccountStorage.load(ctx, npub) },
    private val isDeviceLocked: (Context) -> Boolean = ::isKeyguardOrDeviceLocked,
    private val cancelNotification: (Context, Int) -> Unit = { ctx, id ->
        cancelAlertingNotification(ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager, id)
    },
) {
    fun handle(context: Context, action: String, queueKey: String) {
        val isApprove = when (action) {
            BunkerNotificationActionReceiver.ACTION_APPROVE -> true
            BunkerNotificationActionReceiver.ACTION_DENY -> false
            else -> return
        }
        if (queueKey.isBlank() || isDeviceLocked(context)) return
        if (isApprove && appAuthLockEnabled()) return

        val request = BunkerRequestUtils.takeIf(queueKey) { !isApprove || it.allowsQuickApprove() }
        val notId = NotificationUtils.notificationIdKeyedLikeTheQueueNotByClientChosenId(queueKey)
        if (request == null) {
            if (BunkerRequestUtils.getBunkerRequests().none { it.queueKey == queueKey }) {
                cancelNotification(context, notId)
            }
            return
        }

        scope.launch {
            if (isApprove) approve(context, request, notId) else deny(context, request, notId)
        }
    }

    private fun appAuthLockEnabled(): Boolean = settingsStore.settings.useAuth || settingsStore.settings.usePin

    private suspend fun loadAccountOrNull(context: Context, npub: String): Account? = try {
        loadAccount(context, npub)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        AmberLog.d(Amber.TAG, "Could not load account for notification action: ${e.message}")
        null
    }

    private fun canCompleteApprove(context: Context, account: Account): Boolean = !isDeviceLocked(context) && !appAuthLockEnabled() && !isKeyAccessRefused(account)

    private suspend fun approve(context: Context, request: AmberBunkerRequest, notId: Int) {
        if (request.isExpired()) {
            cancelNotification(context, notId)
            return
        }
        val account = loadAccountOrNull(context, request.currentAccount)
        val type = nip46SignerType(request.request.method)
        val payload = account?.takeIf { canCompleteApprove(context, it) }?.let { quickApproveResponse(request, it, type) }
        if (account == null || payload == null) {
            if (request.isExpired()) cancelNotification(context, notId) else BunkerRequestUtils.addRequest(request)
            return
        }
        val (response, kind) = payload
        val appName = resolveAppName(account, request)
        cancelNotification(context, notId)
        bunkerResponderProvider().sendResult(
            account = account,
            key = request.localKey,
            response = response,
            bunkerRequest = request,
            kind = kind,
            onLoading = {},
            appName = appName,
            shouldCloseApplication = request.closeApplication,
            rememberType = RememberType.NEVER,
            closeActivity = false,
        )
    }

    private suspend fun deny(context: Context, request: AmberBunkerRequest, notId: Int) {
        if (request.isExpired()) {
            cancelNotification(context, notId)
            return
        }
        val account = loadAccountOrNull(context, request.currentAccount)
        if (account == null || isDeviceLocked(context)) {
            if (request.isExpired()) cancelNotification(context, notId) else BunkerRequestUtils.addRequest(request)
            return
        }
        val type = nip46SignerType(request.request.method)
        val kind = bunkerRequestKind(request, type)
        val appName = resolveAppName(account, request)
        cancelNotification(context, notId)
        bunkerResponderProvider().sendRejection(
            key = request.localKey,
            account = account,
            bunkerRequest = request,
            appName = appName,
            rememberType = RememberType.NEVER,
            signerType = type,
            kind = kind,
            onLoading = {},
            closeActivity = false,
        )
    }

    private fun isKeyAccessRefused(account: Account): Boolean = try {
        account.requirePrivateKeyAccess()
        false
    } catch (e: SecurityException) {
        AmberLog.d(Amber.TAG, "Refused notification quick-approve while locked: ${e.message}")
        true
    }

    private fun quickApproveResponse(
        request: AmberBunkerRequest,
        account: Account,
        type: SignerType,
    ): Pair<String, Int?>? = when (type) {
        SignerType.PING -> "pong" to null
        SignerType.GET_PUBLIC_KEY -> account.hexKey to null
        SignerType.SIGN_EVENT -> {
            val event = request.signedEvent
            if (event != null && (event.pubKey == account.hexKey || isPrivateEvent(event.kind, event.tags))) {
                event.toJson() to event.kind
            } else {
                null
            }
        }
        SignerType.NIP04_ENCRYPT, SignerType.NIP44_ENCRYPT -> request.encryptedData?.result?.let { it to null }
        SignerType.NIP44_V3_ENCRYPT -> request.encryptedData?.result?.let { it to request.request.nip44v3Kind() }
        else -> null
    }

    private suspend fun resolveAppName(account: Account, request: AmberBunkerRequest): String {
        val savedName = accountRepository.daos(account.npub).applicationDao.getByKey(request.localKey)?.application?.name
        return sanitizeAppName(savedName ?: request.name).ifBlank { request.localKey.toShortenHex() }
    }
}
