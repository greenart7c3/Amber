package com.greenart7c3.nostrsigner.service

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.TransactionTooLargeException
import android.widget.Toast
import androidx.core.net.toUri
import com.greenart7c3.nostrsigner.Amber
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildConfig
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.event_copied_to_the_clipboard
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.response_delivery_failed
import com.greenart7c3.nostrsigner.commonsui.response_too_large_for_clipboard
import com.greenart7c3.nostrsigner.commonsui.response_too_large_for_intent
import com.greenart7c3.nostrsigner.commonsui.signature_copied_to_the_clipboard
import com.greenart7c3.nostrsigner.commonsui.warning
import com.greenart7c3.nostrsigner.models.IntentData
import com.greenart7c3.nostrsigner.models.ReturnType
import com.greenart7c3.nostrsigner.models.decryptSignerTypes
import com.greenart7c3.nostrsigner.ui.ToastManager
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource

@Suppress("NoComments")
// Leaves headroom inside Android's ~508 KB oneway Binder async transaction buffer.
internal const val MAX_INLINE_INTENT_PARCEL_BYTES = 400 * 1024
private const val PARCEL_ENTRY_OVERHEAD_BYTES = 64L

internal fun estimatedExtrasParcelBytes(extras: Map<String, String>): Long = extras.entries.sumOf { (key, value) ->
    (key.length.toLong() + value.length.toLong()) * 2L + PARCEL_ENTRY_OVERHEAD_BYTES
}

internal fun estimatedStringParcelBytes(text: String): Long = text.length.toLong() * 2L + PARCEL_ENTRY_OVERHEAD_BYTES

internal fun isTransactionTooLarge(throwable: Throwable): Boolean {
    var current: Throwable? = throwable
    while (current != null) {
        if (current is TransactionTooLargeException) return true
        current = current.cause
    }
    return false
}

internal sealed interface IntentDeliveryPlan {
    data class Ready(val extras: Map<String, String>) : IntentDeliveryPlan
    data class TooLarge(val estimatedBytes: Long) : IntentDeliveryPlan
    data class Failed(val message: String, val cause: Throwable? = null) : IntentDeliveryPlan
}

internal fun showResponseErrorDialog(
    messageRes: StringResource,
    onDismiss: () -> Unit = {},
) {
    val title = getStringBlocking(Res.string.warning)
    val message = getStringBlocking(messageRes)
    ToastManager.toast(title, message, onDismiss)
}

internal fun closeActivity(activity: Activity?) {
    if (activity == null) return
    activity.intent = null
    runCatching { activity.finishAndRemoveTask() }
}

internal fun finishActivitySafely(
    activity: Activity?,
    closeApp: Boolean = true,
    onCloseRequested: () -> Unit = { closeActivity(activity) },
    onTooLarge: (() -> Unit) -> Unit = { onDismiss -> showResponseErrorDialog(Res.string.response_too_large_for_intent, onDismiss) },
) {
    if (activity == null) return
    activity.intent = null
    if (!closeApp) return
    try {
        activity.finishAndRemoveTask()
    } catch (e: RuntimeException) {
        if (!isTransactionTooLarge(e)) throw e
        AmberLog.e(Amber.TAG, "Result intent exceeded Binder limit on finish", e)
        activity.setResult(Activity.RESULT_CANCELED)
        onTooLarge(onCloseRequested)
    }
}

internal fun resolvePackageUid(context: Context, packageName: String): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    context.packageManager.getPackageUid(packageName, PackageManager.PackageInfoFlags.of(0))
} else {
    @Suppress("DEPRECATION")
    context.packageManager.getPackageUid(packageName, 0)
}

internal suspend fun consumeStagedIntentPayload(
    context: Context?,
    packageName: String?,
    payloadUri: String,
    payloadStore: EphemeralPayloadStore,
): StagedPayloadResult {
    if (context == null || packageName.isNullOrBlank()) {
        return StagedPayloadResult.Invalid("Missing caller context for payload_uri")
    }
    val token = EphemeralPayloadStore.extractToken(payloadUri, BuildConfig.APPLICATION_ID)
        ?: return StagedPayloadResult.Invalid("Invalid payload_uri")
    return try {
        val callerUid = resolvePackageUid(context, packageName)
        val payload = payloadStore.consumeUpload(token, callerUid, packageName).toString(Charsets.UTF_8)
        StagedPayloadResult.Ready(payload)
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        StagedPayloadResult.Invalid(e.message ?: "Failed to read staged payload", e)
    }
}

internal sealed interface StagedPayloadResult {
    data class Ready(val payload: String) : StagedPayloadResult
    data class Invalid(val message: String, val cause: Throwable? = null) : StagedPayloadResult
}

internal fun createResponseSpiller(
    context: Context,
    packageName: String,
    payloadStore: EphemeralPayloadStore,
): (ByteArray) -> String {
    val callerUid = resolvePackageUid(context, packageName)
    return { bytes: ByteArray ->
        EphemeralPayloadStore.buildPayloadUri(
            BuildConfig.APPLICATION_ID,
            payloadStore.putResponse(callerUid, packageName, bytes),
        )
    }
}

internal fun planNativeResultExtras(
    context: Context,
    packageName: String,
    intentData: IntentData,
    event: String,
    value: String,
    payloadStore: EphemeralPayloadStore?,
    maxInlineParcelBytes: Int = MAX_INLINE_INTENT_PARCEL_BYTES,
): IntentDeliveryPlan = runDeliveryPlan(maxInlineParcelBytes) {
    val spillResponse = if (intentData.acceptResultUri && payloadStore != null) {
        createResponseSpiller(context, packageName, payloadStore)
    } else {
        null
    }
    val threshold = payloadStore?.inlineThresholdBytes ?: EphemeralPayloadStore.INLINE_THRESHOLD_BYTES
    buildNativeResultExtras(intentData, event, value, threshold, spillResponse)
}

internal fun planNativeResultExtras(
    intentData: IntentData,
    event: String,
    value: String,
    inlineThresholdBytes: Int = EphemeralPayloadStore.INLINE_THRESHOLD_BYTES,
    spillResponse: ((ByteArray) -> String)? = null,
    maxInlineParcelBytes: Int = MAX_INLINE_INTENT_PARCEL_BYTES,
): IntentDeliveryPlan = runDeliveryPlan(maxInlineParcelBytes) {
    buildNativeResultExtras(intentData, event, value, inlineThresholdBytes, spillResponse)
}

internal fun planBatchResultExtras(
    resultsJson: String,
    acceptResultUri: Boolean,
    inlineThresholdBytes: Int = EphemeralPayloadStore.INLINE_THRESHOLD_BYTES,
    spillResponse: ((ByteArray) -> String)? = null,
    maxInlineParcelBytes: Int = MAX_INLINE_INTENT_PARCEL_BYTES,
): IntentDeliveryPlan = runDeliveryPlan(maxInlineParcelBytes) {
    buildBatchResultExtras(resultsJson, acceptResultUri, inlineThresholdBytes, spillResponse)
}

private fun runDeliveryPlan(
    maxInlineParcelBytes: Int,
    build: () -> Map<String, String>,
): IntentDeliveryPlan = try {
    val extras = build()
    val estimatedBytes = estimatedExtrasParcelBytes(extras)
    if (estimatedBytes > maxInlineParcelBytes.toLong()) {
        IntentDeliveryPlan.TooLarge(estimatedBytes)
    } else {
        IntentDeliveryPlan.Ready(extras)
    }
} catch (e: IOException) {
    IntentDeliveryPlan.Failed(e.message ?: "Failed to stage response payload", e)
} catch (e: PackageManager.NameNotFoundException) {
    IntentDeliveryPlan.Failed(e.message ?: "Calling package not found", e)
} catch (e: OutOfMemoryError) {
    IntentDeliveryPlan.Failed("Out of memory preparing response", e)
}

internal fun buildNativeResultExtras(
    intentData: IntentData,
    event: String,
    value: String,
    inlineThresholdBytes: Int = EphemeralPayloadStore.INLINE_THRESHOLD_BYTES,
    spillResponse: ((ByteArray) -> String)? = null,
): Map<String, String> {
    val extras = LinkedHashMap<String, String>()
    val valueBytes = value.toByteArray(Charsets.UTF_8)
    val spilledValue = intentData.acceptResultUri && spillResponse != null && valueBytes.size > inlineThresholdBytes
    if (spilledValue) {
        extras[EphemeralPayloadStore.EXTRA_RESULT_URI] = spillResponse(valueBytes)
    } else {
        extras["signature"] = value
        extras["result"] = value
    }
    extras["id"] = intentData.id

    val isNormalSignEvent = intentData.type == SignerType.SIGN_EVENT && value != event
    val omitEvent = isNormalSignEvent && intentData.explicitSignatureOnly
    if (!omitEvent && event.isNotEmpty()) {
        appendIntentEventExtra(
            extras = extras,
            type = intentData.type,
            event = event,
            acceptResultUri = intentData.acceptResultUri,
            spilledValue = spilledValue,
            inlineThresholdBytes = inlineThresholdBytes,
            spillResponse = spillResponse,
        )
    }
    if (intentData.type == SignerType.GET_PUBLIC_KEY) {
        extras["package"] = BuildConfig.APPLICATION_ID
    }
    return extras
}

private fun appendIntentEventExtra(
    extras: MutableMap<String, String>,
    type: SignerType,
    event: String,
    acceptResultUri: Boolean,
    spilledValue: Boolean,
    inlineThresholdBytes: Int,
    spillResponse: ((ByteArray) -> String)?,
) {
    if (type != SignerType.SIGN_EVENT) {
        if (!spilledValue) {
            extras["event"] = event
        }
        return
    }
    val eventBytes = event.toByteArray(Charsets.UTF_8)
    if (acceptResultUri && spillResponse != null && eventBytes.size > inlineThresholdBytes) {
        extras[EphemeralPayloadStore.EXTRA_EVENT_URI] = spillResponse(eventBytes)
    } else {
        extras["event"] = event
    }
}

internal fun buildBatchResultExtras(
    resultsJson: String,
    acceptResultUri: Boolean,
    inlineThresholdBytes: Int = EphemeralPayloadStore.INLINE_THRESHOLD_BYTES,
    spillResponse: ((ByteArray) -> String)? = null,
): Map<String, String> {
    val bytes = resultsJson.toByteArray(Charsets.UTF_8)
    if (acceptResultUri && spillResponse != null && bytes.size > inlineThresholdBytes) {
        return mapOf(EphemeralPayloadStore.EXTRA_RESULTS_URI to spillResponse(bytes))
    }
    return mapOf("results" to resultsJson)
}

internal suspend fun deliverIntentResult(
    context: Context,
    activity: Activity?,
    payloadStore: EphemeralPayloadStore,
    reply: IntentReply,
    copyToClipboard: suspend (text: String, sensitive: Boolean) -> Unit,
    onDismissClose: () -> Unit = { closeActivity(activity) },
): Boolean = when {
    reply.packageName != null -> deliverNativeResult(
        context = context,
        activity = activity,
        payloadStore = payloadStore,
        packageName = reply.packageName,
        intentData = reply.intentData,
        event = reply.event,
        value = reply.value,
        onDismissClose = onDismissClose,
    )
    !reply.intentData.callBackUrl.isNullOrBlank() -> deliverCallbackResult(
        context = context,
        activity = activity,
        intentData = reply.intentData,
        event = reply.event,
        value = reply.value,
        onDismissClose = onDismissClose,
    )
    else -> deliverClipboardResult(
        context = context,
        copyToClipboard = copyToClipboard,
        intentData = reply.intentData,
        event = reply.event,
        value = reply.value,
        onDismissClose = onDismissClose,
    )
}

private fun deliverNativeResult(
    context: Context,
    activity: Activity?,
    payloadStore: EphemeralPayloadStore,
    packageName: String,
    intentData: IntentData,
    event: String,
    value: String,
    onDismissClose: () -> Unit,
): Boolean = when (val plan = planNativeResultExtras(context, packageName, intentData, event, value, payloadStore)) {
    is IntentDeliveryPlan.Ready -> {
        val intent = Intent()
        plan.extras.forEach { (key, extraValue) -> intent.putExtra(key, extraValue) }
        activity?.setResult(Activity.RESULT_OK, intent)
        true
    }
    is IntentDeliveryPlan.TooLarge -> {
        AmberLog.w(Amber.TAG, "Refusing oversized inline intent reply (${plan.estimatedBytes} bytes) for $packageName")
        activity?.setResult(Activity.RESULT_CANCELED)
        showResponseErrorDialog(Res.string.response_too_large_for_intent, onDismissClose)
        false
    }
    is IntentDeliveryPlan.Failed -> {
        AmberLog.e(Amber.TAG, "Failed to prepare intent reply for $packageName: ${plan.message}", plan.cause)
        activity?.setResult(Activity.RESULT_CANCELED)
        showResponseErrorDialog(Res.string.response_delivery_failed, onDismissClose)
        false
    }
}

private fun deliverCallbackResult(
    context: Context,
    activity: Activity?,
    intentData: IntentData,
    event: String,
    value: String,
    onDismissClose: () -> Unit,
): Boolean {
    val destination = parseCallbackDestination(intentData.callBackUrl)
    if (destination !is CallbackDestination.WebUrl) {
        AmberLog.w(Amber.TAG, "Refusing invalid callback destination for ${intentData.type}")
        activity?.setResult(Activity.RESULT_CANCELED)
        showResponseErrorDialog(Res.string.response_delivery_failed, onDismissClose)
        return false
    }
    val callbackUri = destination.rawUrl + Uri.encode(IntentResponse.callbackPayload(intentData, event, value))
    if (estimatedStringParcelBytes(callbackUri) > MAX_INLINE_INTENT_PARCEL_BYTES.toLong()) {
        AmberLog.w(Amber.TAG, "Refusing oversized callback URI (${callbackUri.length} chars)")
        activity?.setResult(Activity.RESULT_CANCELED)
        showResponseErrorDialog(Res.string.response_too_large_for_intent, onDismissClose)
        return false
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        data = callbackUri.toUri()
    }
    return launchCallbackIntent(context, activity, intent, onDismissClose)
}

private fun launchCallbackIntent(
    context: Context,
    activity: Activity?,
    intent: Intent,
    onDismissClose: () -> Unit,
): Boolean = try {
    context.startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    AmberLog.e(Amber.TAG, "No activity found for callback URL", e)
    true
} catch (e: RuntimeException) {
    if (!isTransactionTooLarge(e)) throw e
    AmberLog.e(Amber.TAG, "Callback URI exceeded Binder limit", e)
    activity?.setResult(Activity.RESULT_CANCELED)
    showResponseErrorDialog(Res.string.response_too_large_for_intent, onDismissClose)
    false
}

private suspend fun deliverClipboardResult(
    context: Context,
    copyToClipboard: suspend (text: String, sensitive: Boolean) -> Unit,
    intentData: IntentData,
    event: String,
    value: String,
    onDismissClose: () -> Unit,
): Boolean {
    val isSignature = intentData.returnType == ReturnType.SIGNATURE
    val result = if (isSignature) value else event
    if (estimatedStringParcelBytes(result) > MAX_INLINE_INTENT_PARCEL_BYTES.toLong()) {
        AmberLog.w(Amber.TAG, "Refusing oversized clipboard result (${result.length} chars)")
        showResponseErrorDialog(Res.string.response_too_large_for_clipboard, onDismissClose)
        return false
    }
    val message = getStringBlocking(if (isSignature) Res.string.signature_copied_to_the_clipboard else Res.string.event_copied_to_the_clipboard)
    val resultIsPlaintext = intentData.type in decryptSignerTypes
    return try {
        withContext(Dispatchers.Main) {
            copyToClipboard(result, resultIsPlaintext)
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
        true
    } catch (e: RuntimeException) {
        if (!isTransactionTooLarge(e)) throw e
        AmberLog.e(Amber.TAG, "Clipboard result exceeded Binder limit", e)
        showResponseErrorDialog(Res.string.response_too_large_for_clipboard, onDismissClose)
        false
    }
}
