package com.greenart7c3.nostrsigner.service.model

import androidx.compose.runtime.Immutable
import com.greenart7c3.nostrsigner.common.AmberJson
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.core.HexKey
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.nip02FollowList.tags.ContactTag
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

@Suppress("LongParameterList", "NoComments")
// The seven fields are the NIP-01 event, in its order; grouping them would hide the wire format.
@Immutable
open class AmberEvent(
    var id: HexKey,
    var pubKey: HexKey,
    val createdAt: Long,
    val kind: Int,
    val tags: Array<Array<String>>,
    val content: String,
    val sig: HexKey,
) {
    fun relay(): String = tags.filter { it.size > 1 && it[0] == "relay" }.map { it[1] }.first()

    fun verifiedFollowKeySet(): Set<HexKey> = tags.mapNotNullTo(HashSet(), ContactTag::parseValidKey)

    fun toEvent(): Event = Event(
        id,
        pubKey,
        createdAt,
        kind,
        tags,
        content,
        sig,
    )

    companion object {
        /**
         * Reads an event an app asked to sign with the same leniency earlier versions had: a missing `id`,
         * `pubkey`, `sig` or `tags` is empty, a missing `created_at` is now, and a value of the
         * wrong type reads as its text (or 0 for a number), so the event signed is the same one
         * earlier versions signed for the same request.
         */
        fun fromJson(json: String): AmberEvent = fromJsonObject(AmberJson.parse(json).jsonObject)

        private fun fromJsonObject(jsonObject: JsonObject): AmberEvent = AmberEvent(
            id = jsonObject["id"]?.lenientText() ?: "",
            pubKey = jsonObject["pubkey"]?.lenientText()?.intern() ?: "",
            createdAt = jsonObject["created_at"]?.lenientLong() ?: TimeUtils.now(),
            kind = jsonObject.getValue("kind").lenientLong().toInt(),
            tags = (jsonObject["tags"] as? JsonArray)?.map { tag ->
                (tag as? JsonArray)?.map { value -> if (value is JsonNull) "" else value.lenientText().intern() }?.toTypedArray() ?: emptyArray()
            }?.toTypedArray() ?: emptyArray(),
            content = jsonObject.getValue("content").lenientText(),
            sig = jsonObject["sig"]?.lenientText() ?: "",
        )

        private fun JsonElement.lenientText(): String = when (this) {
            is JsonNull -> "null"
            is JsonPrimitive -> content
            else -> ""
        }

        private fun JsonElement.lenientLong(): Long = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.let { text ->
            text.toLongOrNull() ?: text.toDoubleOrNull()?.toLong()
        } ?: 0L

        fun relay(event: Event): String? = event.tags.filter { it.size > 1 && it[0] == "relay" }.map { it[1] }.firstOrNull()

        fun relay(event: EventTemplate<Event>): String? = event.tags.filter { it.size > 1 && it[0] == "relay" }.map { it[1] }.firstOrNull()
    }
}
