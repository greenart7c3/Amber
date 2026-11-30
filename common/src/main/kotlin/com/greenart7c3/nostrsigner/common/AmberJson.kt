package com.greenart7c3.nostrsigner.common

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The JSON codec for Amber's own formats (relay frames, NIP-5F socket messages, stored files,
 * backups, CLI output), the kotlinx.serialization one Quartz uses too.
 *
 * [encode] writes every field, defaults and nulls included, so what older versions read keeps
 * every key they expect. [decode] ignores unknown keys and reads a missing nullable field as
 * null, so it accepts everything the Jackson-based versions wrote or accepted.
 */
object AmberJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    val tolerantReader: Json = Json(json) { explicitNulls = false }

    fun parse(text: String): JsonElement = json.parseToJsonElement(text)

    inline fun <reified T> encode(value: T): String = json.encodeToString(value)

    inline fun <reified T> encodePretty(value: T): String = prettyJson.encodeToString(value)

    inline fun <reified T> decode(text: String): T = tolerantReader.decodeFromString(text)

    val prettyJson: Json = Json(json) { prettyPrint = true }
}

/** The text of a JSON string, or null for anything else. */
fun JsonElement?.stringValueOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** The text of a JSON string or number, or null for `null`, booleans, objects and arrays. */
fun JsonElement?.textOf(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull && (it.isString || it.content.toBigDecimalOrNull() != null) }?.content

fun JsonElement?.asJsonObjectOrNull(): JsonObject? = this as? JsonObject

fun JsonElement?.asJsonArrayOrNull(): JsonArray? = this as? JsonArray
