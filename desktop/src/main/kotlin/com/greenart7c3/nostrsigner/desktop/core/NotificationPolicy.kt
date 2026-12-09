package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.allowsQuickApprove
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.account
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking

fun PendingBunkerRequest.allowsQuickApprove(): Boolean = allowsQuickApprove(type, kind)

fun PendingBunkerRequest.notificationAccountLine(accounts: List<AccountRecord>): String? {
    if (accounts.size < 2) return null
    val name = accounts.firstOrNull { it.npub == account.npub }?.name.orEmpty()
    val label = if (name.isBlank()) account.npub.toShortenHex() else "$name · ${account.npub.toShortenHex()}"
    return "${getStringBlocking(Res.string.account)}: $label"
}

fun PendingBunkerRequest.notificationTitle(): String = sanitizeAppName(appName).ifBlank { localKey.toShortenHex() }
