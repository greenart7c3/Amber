package com.greenart7c3.nostrsigner.cli

import com.greenart7c3.nostrsigner.common.AmberJson
import com.greenart7c3.nostrsigner.common.stringValueOrNull
import com.vitorpamplona.quartz.nip01Core.core.Event
import com.vitorpamplona.quartz.nip01Core.signers.EventTemplate
import com.vitorpamplona.quartz.utils.TimeUtils
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal fun parseEventTemplate(text: String): EventTemplate<Event> {
    val node = runCatching { AmberJson.parse(text) }.getOrNull() as? JsonObject
        ?: throw CliError("the event must be a JSON object", Exit.USAGE)
    val kind = node["kind"].wholeNumberOrNull()?.takeIf { it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }
        ?: throw CliError("the event needs a numeric \"kind\"", Exit.USAGE)
    val content = when (val contentNode = node["content"]) {
        null, is JsonNull -> ""
        else -> contentNode.stringValueOrNull() ?: throw CliError("the event's \"content\" must be a string", Exit.USAGE)
    }
    val createdAt = node["created_at"].wholeNumberOrNull()?.takeIf { it > 0 } ?: TimeUtils.now()
    return EventTemplate(createdAt, kind.toInt(), readTags(node["tags"]), content)
}

private fun JsonElement?.wholeNumberOrNull(): Long? {
    val number = (this as? JsonPrimitive)?.takeUnless { it.isString || it is JsonNull }?.content ?: return null
    return number.toLongOrNull() ?: number.toDoubleOrNull()?.takeIf { it >= Long.MIN_VALUE && it <= Long.MAX_VALUE }?.toLong()
}

private fun readTags(node: JsonElement?): Array<Array<String>> {
    if (node == null || node is JsonNull) return emptyArray()
    if (node !is JsonArray) throw CliError("the event's \"tags\" must be an array of string arrays", Exit.USAGE)
    return node.map(::readTag).toTypedArray()
}

private fun readTag(tag: JsonElement): Array<String> {
    if (tag !is JsonArray) throw CliError("every tag must be an array of strings", Exit.USAGE)
    return tag.map { value ->
        value.stringValueOrNull() ?: throw CliError("every tag element must be a string", Exit.USAGE)
    }.toTypedArray()
}
