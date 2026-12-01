package com.greenart7c3.nostrsigner.ui

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.jetbrains.compose.resources.StringResource

@Immutable
open class ToastMsg

@Immutable
class StringToastMsg(
    val title: String,
    val msg: String,
    val onDismiss: () -> Unit = {},
) : ToastMsg()

@Immutable
class AcceptRejectToastMsg(
    val title: String,
    val msg: String,
    val onAccept: () -> Unit,
    val onReject: () -> Unit,
) : ToastMsg()

@Immutable
class ResourceToastMsg(
    val titleResId: StringResource,
    val resourceId: StringResource,
    val params: Array<out String>? = null,
) : ToastMsg()

object ToastManager {
    /**
     * DROP_OLDEST means tryEmit always succeeds, so callers need not spawn a
     * coroutine on the application scope just to push a message.
     */
    val toasts = MutableSharedFlow<ToastMsg?>(0, 3, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    fun clearToasts() {
        toasts.tryEmit(null)
    }

    fun toast(
        title: String,
        message: String,
        onDismiss: () -> Unit = {},
    ) {
        toasts.tryEmit(StringToastMsg(title, message, onDismiss))
    }

    fun toast(
        title: String,
        message: String,
        onAccept: () -> Unit,
        onReject: () -> Unit,
    ) {
        toasts.tryEmit(AcceptRejectToastMsg(title, message, onAccept, onReject))
    }
}
