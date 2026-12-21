package com.greenart7c3.nostrsigner.common.backup

import androidx.compose.runtime.Immutable
import com.greenart7c3.nostrsigner.common.AmberJson
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val BACKUP_FORMAT_VERSION = "1.0"
const val BACKUP_PAYLOAD_VERSION = 1
const val BACKUP_KIND = 30078
const val BACKUP_D_TAG = "amber-app-backup"
const val MAX_BACKUP_FILE_BYTES = 10L * 1024L * 1024L
const val MIN_BACKUP_PASSWORD_LENGTH = 8
const val SIGN_POLICY_MANUAL = 1
const val SIGN_POLICY_FULL_TRUST = 2

fun normalizeSignPolicy(signPolicy: Int): Int = if (signPolicy in 0..SIGN_POLICY_FULL_TRUST) signPolicy else SIGN_POLICY_MANUAL

@Serializable
data class BackupPermission(
    val type: String,
    val kind: Int?,
    val acceptable: Boolean,
    val rememberType: Int,
    val acceptUntil: Long,
    val rejectUntil: Long,
    val relay: String = "",
)

@Serializable
data class BackupApplication(
    val key: String,
    val name: String,
    val relays: List<String>,
    val url: String,
    val icon: String,
    val description: String,
    val pubKey: String,
    val isConnected: Boolean,
    val secret: String,
    val useSecret: Boolean,
    val signPolicy: Int,
    val closeApplication: Boolean = false,
    val deleteAfter: Long,
    val lastUsed: Long,
    val localKey: String = "",
    val notifyOnAutoSign: Boolean = true,
    val permissions: List<BackupPermission>,
)

@Serializable
data class BackupPayload(
    @SerialName("v") val version: Int = BACKUP_PAYLOAD_VERSION,
    @SerialName("ts") val timestamp: Long = TimeUtils.now(),
    val applications: List<BackupApplication>,
) {
    companion object {
        fun toJson(payload: BackupPayload): String = AmberJson.encode(payload)

        fun fromJson(json: String): BackupPayload = AmberJson.decode(json)
    }
}

@Immutable
@Serializable
data class AccountExportData(
    val version: String = BACKUP_FORMAT_VERSION,
    val exportDate: Long = System.currentTimeMillis() / 1000,
    val npub: String,
    val name: String,
    val nsec: String,
    val seedWords: String,
    val signPolicy: Int,
    val picture: String?,
    val didBackup: Boolean,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val applications: String? = null,
) {
    companion object {
        fun toJson(export: AccountExportData): String = AmberJson.encode(export)

        fun fromJson(json: String): AccountExportData = AmberJson.decode(json)
    }
}
