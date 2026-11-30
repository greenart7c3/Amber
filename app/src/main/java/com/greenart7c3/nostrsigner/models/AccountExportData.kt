package com.greenart7c3.nostrsigner.models

import androidx.compose.runtime.Immutable
import com.greenart7c3.nostrsigner.common.AmberJson
import kotlinx.serialization.Serializable

/**
 * Data model for exporting a single account's credentials and metadata
 */
@Immutable
@Serializable
data class AccountExportData(
    val version: String = "1.0",
    val exportDate: Long = System.currentTimeMillis() / 1000,
    val npub: String,
    val name: String,
    val nsec: String,
    val seedWords: String,
    val signPolicy: Int,
    val picture: String?,
    val didBackup: Boolean,
) {
    companion object {
        fun toJson(export: AccountExportData): String = AmberJson.encode(export)

        fun fromJson(json: String): AccountExportData = AmberJson.decode(json)
    }
}
