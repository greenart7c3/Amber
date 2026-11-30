package com.greenart7c3.nostrsigner.cli

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun jsonObjectOf(vararg fields: Pair<String, Any?>): JsonObject = JsonObject(fields.associateTo(LinkedHashMap()) { (key, value) -> key to jsonValueOf(value) })

private fun jsonValueOf(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is String -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is List<*> -> JsonArray(value.map(::jsonValueOf))
    else -> throw IllegalArgumentException("no JSON form for ${value::class.simpleName}")
}
