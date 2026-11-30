package com.greenart7c3.nostrsigner.cli

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)

internal operator fun JsonElement?.get(index: Int): JsonElement? = (this as? JsonArray)?.getOrNull(index)

internal fun JsonElement?.asText(): String = when (this) {
    null -> ""
    is JsonNull -> "null"
    is JsonPrimitive -> content
    else -> ""
}

internal fun JsonElement?.asBoolean(): Boolean = asText() == "true"

internal fun JsonElement?.asInt(): Int = asText().toInt()

internal fun JsonElement?.size(): Int = (this as? JsonArray)?.size ?: 0

internal fun <R> JsonElement?.map(transform: (JsonElement) -> R): List<R> = (this as? JsonArray)?.mapTo(ArrayList(), transform).orEmpty()
