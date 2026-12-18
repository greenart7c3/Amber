package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.allowsQuickApprove
import com.greenart7c3.nostrsigner.common.eventPreviewFromJson
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.account
import com.greenart7c3.nostrsigner.commonsui.auto_signed_summary
import com.greenart7c3.nostrsigner.commonsui.formatAutoSignSummary
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking

fun PendingBunkerRequest.allowsQuickApprove(): Boolean = allowsQuickApprove(type, kind)

fun PendingBunkerRequest.notificationAccountLine(accounts: List<AccountRecord>): String? {
    if (accounts.size < 2) return null
    val name = accounts.firstOrNull { it.npub == account.npub }?.name.orEmpty()
    val label = if (name.isBlank()) account.npub.toShortenHex() else "$name · ${account.npub.toShortenHex()}"
    return "${getStringBlocking(Res.string.account)}: $label"
}

fun PendingBunkerRequest.notificationEventPreview(): String? {
    if (type != SignerType.SIGN_EVENT) return null
    val eventJson = result.ifBlank { preview }
    return eventPreviewFromJson(eventJson)
}

fun PendingBunkerRequest.notificationMessage(accounts: List<AccountRecord>): String = listOfNotNull(
    type.describe(kind, encryptedContent),
    notificationEventPreview(),
    notificationAccountLine(accounts),
).joinToString("\n")

fun PendingBunkerRequest.notificationTitle(): String = sanitizeAppName(appName).ifBlank { localKey.toShortenHex() }

data class AutoSignedEvent(
    val account: DesktopAccount,
    val appKey: String,
    val appName: String,
    val type: SignerType,
    val kind: Int?,
    val eventPreview: String? = null,
)

fun AutoSignedEvent.notificationTitle(): String = sanitizeAppName(appName).ifBlank { appKey.toShortenHex() }

fun AutoSignedEvent.notificationMessage(accounts: List<AccountRecord>, count: Int = 1): String {
    val headline = formatAutoSignSummary(type.name, kind, count = count)
    val preview = if (type == SignerType.SIGN_EVENT) eventPreview?.takeIf { it.isNotBlank() } else null
    val accountLine = accountNotificationLine(account, accounts)
    return listOfNotNull(headline, preview, accountLine).joinToString("\n")
}

fun formatAutoSignOverflowNotification(
    count: Int,
    latestEvent: AutoSignedEvent,
    appTitles: Set<String>,
    accountNpubs: Set<String>,
    accounts: List<AccountRecord>,
): Pair<String, String> {
    if (count <= 1) {
        return latestEvent.notificationTitle() to latestEvent.notificationMessage(accounts, count = 1)
    }
    val title = appTitles.singleOrNull() ?: BuildVariant.appName
    val accountLine = if (accountNpubs.size == 1) accountNotificationLine(latestEvent.account, accounts) else null
    val message = listOfNotNull(
        getStringBlocking(Res.string.auto_signed_summary, count),
        accountLine,
    ).joinToString("\n")
    return title to message
}

private fun accountNotificationLine(account: DesktopAccount, accounts: List<AccountRecord>): String? {
    if (accounts.size < 2) return null
    val name = accounts.firstOrNull { it.npub == account.npub }?.name.orEmpty()
    val label = if (name.isBlank()) account.npub.toShortenHex() else "$name · ${account.npub.toShortenHex()}"
    return "${getStringBlocking(Res.string.account)}: $label"
}
