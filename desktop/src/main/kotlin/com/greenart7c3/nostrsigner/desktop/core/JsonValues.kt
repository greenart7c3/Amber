package com.greenart7c3.nostrsigner.desktop.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

internal fun JsonElement?.numberText(): String? = (this as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.content

internal fun JsonElement?.intValueOrNull(): Int? {
    val number = numberText() ?: return null
    return number.toIntOrNull() ?: number.toDoubleOrNull()?.takeIf { it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }?.toInt()
}

internal fun JsonElement?.longValueOrNull(): Long? {
    val number = numberText() ?: return null
    return number.toLongOrNull() ?: number.toDoubleOrNull()?.toLong()
}

internal fun JsonElement?.toTagLists(): List<List<String>> = (this as? JsonArray)?.map { tag ->
    (tag as? JsonArray)?.map { value ->
        when (value) {
            is JsonNull -> "null"
            is JsonPrimitive -> value.content
            else -> ""
        }
    }.orEmpty()
}.orEmpty()
