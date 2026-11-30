package com.greenart7c3.nostrsigner.models

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.asJsonArrayOrNull
import com.greenart7c3.nostrsigner.common.asJsonObjectOrNull
import com.greenart7c3.nostrsigner.common.sanitizeAppName
import com.greenart7c3.nostrsigner.common.textOf
import kotlinx.serialization.json.JsonObject

/**
 * Optional client identification metadata a client MAY include as the 4th
 * parameter (`optional_client_metadata`) of a NIP-46 `connect` request — see
 * nostr-protocol/nips#2381.
 *
 * It is a JSON-stringified object carrying the same display-only `name`, `url`
 * and `image` fields already advertised by `nostrconnect://` URIs, letting the
 * signer show who is connecting over the `bunker://` flow. It is for display
 * only and MUST NOT be used for authorization.
 */
data class BunkerClientMetadata(
    val name: String = "",
    val url: String = "",
    val image: String = "",
) {
    fun isEmpty(): Boolean = name.isBlank() && url.isBlank() && image.isBlank()

    companion object {
        /**
         * Parses the `optional_client_metadata` JSON string. Returns null when the
         * input is absent, blank or malformed — the field is optional and purely
         * informational, so a bad value must never break the connect flow.
         */
        fun parseOrNull(json: String?): BunkerClientMetadata? {
            if (json.isNullOrBlank()) return null
            return try {
                AmberJson.parse(json).asJsonObjectOrNull()?.let(::fromJson)?.takeUnless { it.isEmpty() }
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Extracts the client metadata from a raw decrypted NIP-46 `connect`
         * request JSON, reading the 4th element of its `params` array.
         *
         * This deliberately works off the raw request rather than a parsed
         * `BunkerRequestConnect`: Quartz only keeps `params[0..2]` (remote key,
         * secret, permissions) and rebuilds the `params` array from those, so the
         * `optional_client_metadata` element would otherwise be lost.
         */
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
