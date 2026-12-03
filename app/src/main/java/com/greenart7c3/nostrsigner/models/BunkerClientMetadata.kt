package com.greenart7c3.nostrsigner.models

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.common.textOf
import kotlinx.serialization.json.JsonObject

data class BunkerClientMetadata(
    val name: String = "",
    val url: String = "",
    val image: String = "",
) {
    fun isEmpty(): Boolean = name.isBlank() && url.isBlank() && image.isBlank()

    companion object {
        fun parseOrNull(json: String?): BunkerClientMetadata? {
            if (json.isNullOrBlank()) return null
            return try {
                AmberJson.parse(json).asJsonObjectOrNull()?.let(::fromJson)?.takeUnless { it.isEmpty() }
            } catch (_: Exception) {
                null
            }
        }

        fun fromConnectRequest(requestJson: String?): BunkerClientMetadata? {
            if (requestJson.isNullOrBlank()) return null
            return try {
                val params = AmberJson.parse(requestJson).asJsonObjectOrNull()?.get("params").asJsonArrayOrNull() ?: return null
                parseOrNull(params.getOrNull(3).textOf())
            } catch (_: Exception) {
                null
            }
        }

        private fun fromJson(node: JsonObject): BunkerClientMetadata = BunkerClientMetadata(
            name = sanitizeAppName(node["name"].textOf().orEmpty()),
            url = node["url"].textOf()?.trim().orEmpty(),
            image = node["image"].textOf()?.trim().orEmpty(),
        )
    }
}
