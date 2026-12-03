package com.greenart7c3.nostrsigner.ui

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

val SENSITIVE_CLIPBOARD_CLEAR_DELAY = 60.seconds

fun newSensitivePlainText(label: CharSequence, text: CharSequence): ClipData {
    val clipData = ClipData.newPlainText(label, text)
    val extras = PersistableBundle().apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        } else {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }
    clipData.description.extras = extras
    return clipData
}

suspend fun Clipboard.setSensitiveClip(
    context: Context,
    text: CharSequence,
    clearAfter: Duration = SENSITIVE_CLIPBOARD_CLEAR_DELAY,
) {
    setClipEntry(ClipEntry(newSensitivePlainText("", text)))
    scheduleSensitiveClear(context.applicationContext, text, clearAfter)
}

private fun scheduleSensitiveClear(
    context: Context,
    copiedValue: CharSequence,
    clearAfter: Duration,
) {
    val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
    val intent = Intent(context, SensitiveClipboardClearReceiver::class.java)
        .putExtra(SensitiveClipboardClearReceiver.EXTRA_SALT, salt)
        .putExtra(SensitiveClipboardClearReceiver.EXTRA_HASH, sensitiveClipHash(salt, copiedValue.toString()))
    val pendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
        AlarmManager.ELAPSED_REALTIME_WAKEUP,
        SystemClock.elapsedRealtime() + clearAfter.inWholeMilliseconds,
        pendingIntent,
    )
}

internal fun sensitiveClipHash(salt: ByteArray, text: String): ByteArray = MessageDigest.getInstance("SHA-256").run {
    update(salt)
    digest(text.toByteArray(Charsets.UTF_8))
}

internal fun shouldClearSensitiveClip(
    clipReadable: Boolean,
    currentText: String?,
    salt: ByteArray,
    copiedHash: ByteArray,
): Boolean {
    if (!clipReadable) return true
    if (currentText == null) return false
    return MessageDigest.isEqual(sensitiveClipHash(salt, currentText), copiedHash)
}

class SensitiveClipboardClearReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val salt = intent.getByteArrayExtra(EXTRA_SALT) ?: return
        val copiedHash = intent.getByteArrayExtra(EXTRA_HASH) ?: return
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return

        val clip = runCatching { manager.primaryClip }.getOrNull()
        val currentText = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        if (shouldClearSensitiveClip(clip != null, currentText, salt, copiedHash)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                manager.clearPrimaryClip()
            } else {
                manager.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
    }

    companion object {
        const val EXTRA_SALT = "salt"
        const val EXTRA_HASH = "hash"
    }
}

@Composable
fun rememberResultCopier(): suspend (text: String, sensitive: Boolean) -> Unit {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    return remember(clipboard, context) {
        { text, sensitive ->
            if (sensitive) clipboard.setSensitiveClip(context, text) else clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", text)))
        }
    }
}
