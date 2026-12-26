package com.greenart7c3.nostrsigner.desktop.core

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.AutoSignNotificationConfig
import com.greenart7c3.nostrsigner.common.DEFAULT_APP_RELAY_URLS
import com.greenart7c3.nostrsigner.common.SIGN_POLICY_MANUAL
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.common.activeDecision
import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.contentScopedSignerTypes
import com.greenart7c3.nostrsigner.common.normalizeAsciiRelayUrlOrNull
import com.greenart7c3.nostrsigner.common.rememberUntil
import com.greenart7c3.nostrsigner.common.rememberedDecision
import com.greenart7c3.nostrsigner.common.signPolicyForFullTrust
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.greenart7c3.nostrsigner.commonsui.Permission
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.always
import com.greenart7c3.nostrsigner.commonsui.d_remember_10m
import com.greenart7c3.nostrsigner.commonsui.d_remember_1d
import com.greenart7c3.nostrsigner.commonsui.d_remember_1h
import com.greenart7c3.nostrsigner.commonsui.d_remember_1m
import com.greenart7c3.nostrsigner.commonsui.d_remember_1w
import com.greenart7c3.nostrsigner.commonsui.d_remember_5m
import com.greenart7c3.nostrsigner.commonsui.d_remember_always
import com.greenart7c3.nostrsigner.commonsui.d_remember_never
import com.greenart7c3.nostrsigner.commonsui.five_minutes
import com.greenart7c3.nostrsigner.commonsui.five_minutes_short
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.commonsui.invalid_request
import com.greenart7c3.nostrsigner.commonsui.localizedBlocking
import com.greenart7c3.nostrsigner.commonsui.logout
import com.greenart7c3.nostrsigner.commonsui.never
import com.greenart7c3.nostrsigner.commonsui.nip44_v3_wants_to_decrypt
import com.greenart7c3.nostrsigner.commonsui.nip44_v3_wants_to_encrypt
import com.greenart7c3.nostrsigner.commonsui.one_day
import com.greenart7c3.nostrsigner.commonsui.one_day_short
import com.greenart7c3.nostrsigner.commonsui.one_hour
import com.greenart7c3.nostrsigner.commonsui.one_hour_short
import com.greenart7c3.nostrsigner.commonsui.one_minute_short
import com.greenart7c3.nostrsigner.commonsui.one_week
import com.greenart7c3.nostrsigner.commonsui.one_week_short
import com.greenart7c3.nostrsigner.commonsui.ping
import com.greenart7c3.nostrsigner.commonsui.requests
import com.greenart7c3.nostrsigner.commonsui.switch_relays
import com.greenart7c3.nostrsigner.commonsui.ten_minutes
import com.greenart7c3.nostrsigner.commonsui.ten_minutes_short
import com.greenart7c3.nostrsigner.commonsui.wants_to_encrypt_this_list_of_tags_with
import com.greenart7c3.nostrsigner.commonsui.wants_to_encrypt_this_text_with
import com.greenart7c3.nostrsigner.commonsui.wants_to_encrypt_with
import com.greenart7c3.nostrsigner.commonsui.wants_to_read_from_encrypted_content
import com.greenart7c3.nostrsigner.commonsui.wants_to_read_this_list_of_tags_from_encrypted_content
import com.greenart7c3.nostrsigner.commonsui.wants_to_read_this_text_from_encrypted_content
import com.greenart7c3.nostrsigner.commonsui.wants_you_to_sign_a
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.RelayUrlNormalizer
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import org.jetbrains.compose.resources.StringResource

enum class RememberType(val screenCode: Int, val labelRes: StringResource) {
    NEVER(0, Res.string.d_remember_never),
    ONE_MINUTE(1, Res.string.d_remember_1m),
    FIVE_MINUTES(2, Res.string.d_remember_5m),
    TEN_MINUTES(3, Res.string.d_remember_10m),
    ALWAYS(4, Res.string.d_remember_always),
    ONE_HOUR(5, Res.string.d_remember_1h),
    ONE_DAY(6, Res.string.d_remember_1d),
    ONE_WEEK(7, Res.string.d_remember_1w),
    ;

    fun label(): String = getStringBlocking(labelRes)

    fun shortLabel(): String = when (this) {
        NEVER -> getStringBlocking(Res.string.never)
        ONE_MINUTE -> getStringBlocking(Res.string.one_minute_short)
        FIVE_MINUTES -> getStringBlocking(Res.string.five_minutes_short)
        TEN_MINUTES -> getStringBlocking(Res.string.ten_minutes_short)
        ALWAYS -> getStringBlocking(Res.string.always)
        ONE_HOUR -> getStringBlocking(Res.string.one_hour_short)
        ONE_DAY -> getStringBlocking(Res.string.one_day_short)
        ONE_WEEK -> getStringBlocking(Res.string.one_week_short)
    }

    fun acceptUntil(): Long = rememberUntil(screenCode, TimeUtils.now())
}

enum class DeleteAfterType(val labelRes: StringResource, val seconds: Long) {
    NEVER(Res.string.never, 0L),
    FIVE_MINUTES(Res.string.five_minutes, 300L),
    TEN_MINUTES(Res.string.ten_minutes, 600L),
    ONE_HOUR(Res.string.one_hour, 3600L),
    ONE_DAY(Res.string.one_day, 86400L),
    ONE_WEEK(Res.string.one_week, 604800L),
    ;

    fun label(): String = getStringBlocking(labelRes)

    fun deleteAt(now: Long = TimeUtils.now()): Long = if (this == NEVER) 0L else now + seconds
}

val rememberTypeDisplayOrder = listOf(
    RememberType.NEVER,
    RememberType.FIVE_MINUTES,
    RememberType.TEN_MINUTES,
    RememberType.ONE_HOUR,
    RememberType.ONE_DAY,
    RememberType.ONE_WEEK,
    RememberType.ALWAYS,
)

enum class EncryptedContentType {
    CLEAR_TEXT,
    EVENT,
    TAG_ARRAY,
}

data class EncryptedContent(
    val type: EncryptedContentType,
    val eventKind: Int? = null,
) {
    companion object {
        fun classify(plaintext: String): EncryptedContent {
            val trimmed = plaintext.trimStart()
            if (trimmed.startsWith("{")) {
                val kind = runCatching { AmberJson.parse(trimmed) }.getOrNull().asJsonObjectOrNull()?.get("kind").intValueOrNull()
                if (kind != null) return EncryptedContent(EncryptedContentType.EVENT, kind)
            } else if (trimmed.startsWith("[")) {
                val node = runCatching { AmberJson.parse(trimmed) }.getOrNull().asJsonArrayOrNull()
                if (node != null && node.all { tag -> tag is JsonArray && tag.all { it.stringValueOrNull() != null } }) {
                    return EncryptedContent(EncryptedContentType.TAG_ARRAY)
                }
            }
            return EncryptedContent(EncryptedContentType.CLEAR_TEXT)
        }
    }
}

enum class EncryptionScope {
    SPECIFIC,
    ALL,
}

fun SignerType.contentPermissionType(content: EncryptedContent?): String {
    val isEncrypt = this == SignerType.NIP04_ENCRYPT || this == SignerType.NIP44_ENCRYPT
    return if (this in contentScopedSignerTypes) {
        (if (isEncrypt) "ENCRYPT_" else "DECRYPT_") + (content?.type ?: EncryptedContentType.CLEAR_TEXT).name
    } else {
        toString()
    }
}

@Serializable
data class AppRecord(
    val key: String,
    val name: String = "",
    val relays: List<String> = emptyList(),
    val url: String = "",
    val icon: String = "",
    val description: String = "",
    val pubKey: String = "",
    val isConnected: Boolean = false,
    val secret: String = "",
    val useSecret: Boolean = false,
    val signPolicy: Int = 0,
    val deleteAfter: Long = 0L,
    val lastUsed: Long = 0L,
    val localKey: String = "",
    val transport: String = TRANSPORT_NIP46,
    val socketSecretHash: String = "",
    val notifyOnAutoSign: Boolean = true,
) {
    fun normalizedRelays(): List<NormalizedRelayUrl> = relays.mapNotNull { normalizeAsciiRelayUrlOrNull(it) }

    fun displayName(): String = name.ifBlank { key.toShortenHex() }

    fun isExpired(now: Long = TimeUtils.now()): Boolean = deleteAfter in 1..now
}

const val TRANSPORT_NIP46 = "nip46"
const val TRANSPORT_SOCKET = "socket"

val AppRecord.isLocalSocket: Boolean get() = transport == TRANSPORT_SOCKET

@Serializable
data class AppPermissionRecord(
    val type: String,
    val kind: Int?,
    val acceptable: Boolean,
    val rememberType: Int,
    val acceptUntil: Long,
    val rejectUntil: Long,
    val relay: String = "",
) {
    fun activeDecision(now: Long): Boolean? = activeDecision(acceptable, acceptUntil, rejectUntil, now)
}

@Serializable
data class AppWithPermissions(
    val app: AppRecord,
    val permissions: MutableList<AppPermissionRecord> = mutableListOf(),
) {
    fun withFullTrust(enabled: Boolean): AppWithPermissions = copy(app = app.copy(signPolicy = signPolicyForFullTrust(enabled)))

    fun withoutAllPermissions(): AppWithPermissions = copy(
        app = app.copy(signPolicy = SIGN_POLICY_MANUAL),
        permissions = mutableListOf(),
    )
}

@Serializable
data class HistoryRecord(
    val appKey: String,
    val type: String,
    val kind: Int?,
    val time: Long,
    val accepted: Boolean,
)

@Serializable
data class LogRecord(
    val url: String,
    val type: String,
    val message: String,
    val time: Long,
)

@Serializable
enum class TrayIcon(val resourcePath: String) {
    DEFAULT("/icon.png"),
    WHITE("/tray-icon-white.png"),
    BLACK("/tray-icon-black.png"),
}

@Serializable
data class DesktopSettings(
    val defaultRelays: List<String> = DEFAULT_APP_RELAY_URLS,
    val currentAccount: String = "",
    val darkTheme: Boolean? = null,
    val autoLockMinutes: Int = 60,
    val closeToTray: Boolean = true,
    val showNotifications: Boolean = true,
    val startOnBoot: Boolean = false,
    val language: String? = null,
    val windowWidth: Int? = null,
    val windowHeight: Int? = null,
    val windowMaximized: Boolean = false,
    val torMode: TorMode = TorMode.DISABLED,
    val proxyPort: Int = 9050,
    val defaultProfileRelays: List<String> = listOf(
        "wss://purplepag.es/",
        "wss://user.kindpag.es/",
        "wss://profiles.nostr1.com/",
        "wss://directory.yabu.me/",
        "wss://indexer.coracle.social/",
    ),
    val fetchProfiles: Boolean = true,
    val sortApplicationsAlphabetically: Boolean = false,
    val localBunkerServer: Boolean = true,
    val localBunkerPort: Int? = null,
    val authWhitelist: List<String> = emptyList(),
    val autoSignNotifications: AutoSignNotificationConfig = AutoSignNotificationConfig(),
    val startMinimized: Boolean = false,
    val trayIcon: TrayIcon = TrayIcon.DEFAULT,
) {
    fun normalizedDefaultRelays(): List<NormalizedRelayUrl> = defaultRelays.mapNotNull { RelayUrlNormalizer.normalizeOrNull(it) }

    fun normalizedProfileRelays(): List<NormalizedRelayUrl> = defaultProfileRelays.mapNotNull { RelayUrlNormalizer.normalizeOrNull(it) }
}

@Serializable
data class AccountRecord(
    val npub: String,
    val name: String = "",
    val encryptedPrivKey: String = "",
    val encryptedSeedWords: String = "",
    val signPolicy: Int = 1,
    val didBackup: Boolean = true,
    val picture: String = "",
    val lastMetadataUpdate: Long = 0L,
    val lastProfileCheck: Long = 0L,
    val userRelays: List<String> = emptyList(),
    val userRelaysCreatedAt: Long = 0L,
    val metadataCreatedAt: Long = 0L,
)

fun String.toShortenHex(): String = if (length <= 16) this else "${take(8)}…${takeLast(8)}"

fun isRemembered(signPolicy: Int?, permission: AppPermissionRecord?): Boolean? = rememberedDecision(signPolicy, permission?.activeDecision(TimeUtils.now()))

fun SignerType.methodString(): String = name.lowercase()

fun SignerType.describe(kind: Int?): String = when (this) {
    SignerType.CONNECT -> Permission("connect", null).localizedBlocking()
    SignerType.SIGN_EVENT -> getStringBlocking(
        Res.string.wants_you_to_sign_a,
        Permission("sign_event", kind).localizedBlocking(),
    )
    SignerType.SWITCH_RELAYS -> getStringBlocking(Res.string.switch_relays)
    SignerType.LOGOUT -> getStringBlocking(Res.string.logout)
    SignerType.INVALID -> getStringBlocking(Res.string.invalid_request)
    SignerType.PING -> getStringBlocking(Res.string.ping)
    SignerType.NIP44_V3_ENCRYPT -> getStringBlocking(Res.string.nip44_v3_wants_to_encrypt)
    SignerType.NIP44_V3_DECRYPT -> getStringBlocking(Res.string.nip44_v3_wants_to_decrypt)
    else -> "${getStringBlocking(Res.string.requests)} ${Permission(methodString(), kind).localizedBlocking()}"
}

fun SignerType.describe(kind: Int?, content: EncryptedContent?): String {
    if (this !in contentScopedSignerTypes || content == null) return describe(kind)
    val nip = name.substringBefore('_')
    val isEncrypt = this == SignerType.NIP04_ENCRYPT || this == SignerType.NIP44_ENCRYPT
    val text = when (content.type) {
        EncryptedContentType.EVENT -> {
            val what = Permission("sign_event", content.eventKind).localizedBlocking()
            getStringBlocking(if (isEncrypt) Res.string.wants_to_encrypt_with else Res.string.wants_to_read_from_encrypted_content, what, nip)
        }

        EncryptedContentType.TAG_ARRAY ->
            getStringBlocking(if (isEncrypt) Res.string.wants_to_encrypt_this_list_of_tags_with else Res.string.wants_to_read_this_list_of_tags_from_encrypted_content, nip)

        EncryptedContentType.CLEAR_TEXT ->
            getStringBlocking(if (isEncrypt) Res.string.wants_to_encrypt_this_text_with else Res.string.wants_to_read_this_text_from_encrypted_content, nip)
    }
    return text.trim()
}
