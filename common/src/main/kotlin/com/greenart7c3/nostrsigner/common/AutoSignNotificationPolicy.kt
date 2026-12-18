package com.greenart7c3.nostrsigner.common

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

enum class AutoSignFilterMode {
    ALL_EXCEPT_MUTED,
    ONLY_SELECTED,
}

val CONFIGURABLE_AUTO_SIGN_NON_EVENT_TYPES: List<SignerType> = listOf(
    SignerType.SIGN_PSBT,
    SignerType.NIP04_ENCRYPT,
    SignerType.NIP04_DECRYPT,
    SignerType.NIP44_ENCRYPT,
    SignerType.NIP44_DECRYPT,
    SignerType.NIP44_V3_ENCRYPT,
    SignerType.NIP44_V3_DECRYPT,
    SignerType.DECRYPT_ZAP_EVENT,
)

private val CONFIGURABLE_AUTO_SIGN_NON_EVENT_TYPE_SET: Set<SignerType> =
    CONFIGURABLE_AUTO_SIGN_NON_EVENT_TYPES.toSet()

val DEFAULT_AUTO_SIGN_NON_EVENT_TYPES: Set<SignerType> = setOf(
    SignerType.SIGN_PSBT,
)

@Immutable
@Serializable
data class AutoSignNotificationConfig(
    val enabled: Boolean = false,
    val mode: AutoSignFilterMode = AutoSignFilterMode.ALL_EXCEPT_MUTED,
    val kinds: Set<Int> = emptySet(),
    val nonEventTypes: Set<SignerType> = DEFAULT_AUTO_SIGN_NON_EVENT_TYPES,
)

fun shouldNotifyAutoSign(
    config: AutoSignNotificationConfig,
    type: SignerType,
    kind: Int?,
    appNotificationsEnabled: Boolean = true,
): Boolean {
    if (!config.enabled || !appNotificationsEnabled) return false
    return when (type) {
        SignerType.SIGN_EVENT -> when (config.mode) {
            AutoSignFilterMode.ALL_EXCEPT_MUTED -> kind == null || kind !in config.kinds
            AutoSignFilterMode.ONLY_SELECTED -> kind != null && kind in config.kinds
        }
        in CONFIGURABLE_AUTO_SIGN_NON_EVENT_TYPE_SET -> type in config.nonEventTypes
        else -> false
    }
}

fun decodeAutoSignNotificationConfigOrDefault(json: String?): AutoSignNotificationConfig {
    if (json.isNullOrBlank()) return AutoSignNotificationConfig()
    return runCatching { AmberJson.decode<AutoSignNotificationConfig>(json) }.getOrDefault(AutoSignNotificationConfig())
}
