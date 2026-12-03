package com.greenart7c3.nostrsigner.common.nip55

import com.greenart7c3.nostrsigner.common.AmberJson
import com.vitorpamplona.quartz.nip01Core.core.HexKey
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class ParsedNip55Event(
    val id: HexKey,
    val pubKey: HexKey,
    val createdAt: Long,
    val kind: Int,
    val tags: Array<Array<String>>,
    val content: String,
    val sig: HexKey,
)

fun parseNip55EventJson(json: String): ParsedNip55Event = parseNip55EventObject(AmberJson.parse(json).jsonObject)

private fun parseNip55EventObject(jsonObject: JsonObject): ParsedNip55Event = ParsedNip55Event(
    id = jsonObject["id"]?.lenientText() ?: "",
    pubKey = jsonObject["pubkey"]?.lenientText() ?: "",
    createdAt = jsonObject["created_at"]?.lenientLong() ?: TimeUtils.now(),
    kind = jsonObject.getValue("kind").lenientLong().toInt(),
    tags = (jsonObject["tags"] as? JsonArray)?.map { tag ->
        (tag as? JsonArray)?.map { value -> if (value is JsonNull) "" else value.lenientText() }?.toTypedArray() ?: emptyArray()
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
