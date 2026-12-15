package com.greenart7c3.nostrsigner.common

import com.greenart7c3.nostrsigner.common.nip55.parseNip55EventJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

const val EVENT_PREVIEW_MAX = 140
const val COMPACT_HISTORY_EVENT_MAX = 1_000

private const val HISTORY_TAG_VALUE_MAX = 160
private const val HISTORY_MIN_PRIORITY_VALUE_CHARS = 16

private val EVENT_PREVIEW_FALLBACK_TAGS = listOf("title", "subject", "name", "d")
private val HISTORY_PRIORITY_TAG_NAMES = listOf(
    "alt",
    "d",
    "title",
    "subject",
    "name",
    "description",
    "summary",
    "relay",
    "r",
    "t",
)

fun eventPreview(
    kind: Int,
    content: String,
    tags: List<List<String>>,
    max: Int = EVENT_PREVIEW_MAX,
    excludeAlt: Boolean = false,
): String? {
    val candidates = buildList {
        if (kind == RELAY_AUTH_KIND) {
            firstTagValue(tags, "relay")?.let(::add)
        }
        if (!excludeAlt) {
            firstTagValue(tags, "alt")?.let(::add)
        }
        if (content.isNotBlank()) {
            add(content)
        }
        EVENT_PREVIEW_FALLBACK_TAGS.forEach { name ->
            firstTagValue(tags, name)?.let(::add)
        }
    }
    return candidates
        .asSequence()
        .map { sanitizeSingleLine(it, max) }
        .firstOrNull { it.isNotBlank() }
}

fun eventPreview(
    kind: Int,
    content: String,
    tags: Array<Array<String>>,
    max: Int = EVENT_PREVIEW_MAX,
    excludeAlt: Boolean = false,
): String? = eventPreview(kind, content, tags.map { it.toList() }, max, excludeAlt)

fun eventPreviewFromJson(
    json: String,
    max: Int = EVENT_PREVIEW_MAX,
    excludeAlt: Boolean = false,
): String? {
    if (!json.trimStart().startsWith("{")) return null
    val parsed = runCatching { parseNip55EventJson(json) }.getOrNull() ?: return null
    return eventPreview(parsed.kind, parsed.content, parsed.tags, max, excludeAlt)
}

fun compactEventJsonForHistory(
    rawJson: String,
    maxChars: Int = COMPACT_HISTORY_EVENT_MAX,
): String? {
    if (!rawJson.trimStart().startsWith("{")) return null
    val parsed = runCatching { parseNip55EventJson(rawJson) }.getOrNull() ?: return null
    val rawTags = parsed.tags.map { it.toList() }
    val stripped = encodeCompactEvent(parsed.kind, parsed.content, rawTags)
    if (stripped.length <= maxChars) return stripped

    val contentOverhead = encodeJsonString(parsed.content).length - 2
    val reservedForContent = minOf(contentOverhead, (maxChars * 2) / 5)
    val tagCeiling = maxChars - reservedForContent
    val keptTags = selectHistoryTags(parsed.kind, rawTags, tagCeiling)
    return fitContentToBudget(parsed.kind, parsed.content, keptTags, maxChars)
}

private fun firstTagValue(tags: List<List<String>>, name: String): String? = tags.firstOrNull { it.size > 1 && it[0] == name && it[1].isNotBlank() }?.get(1)

private fun selectHistoryTags(
    kind: Int,
    rawTags: List<List<String>>,
    tagCeiling: Int,
): List<List<String>> {
    val prioritized = rawTags.sortedBy { tagPriority(it) }
    val kept = mutableListOf<List<String>>()
    for (tag in prioritized) {
        val capped = tag.map { truncateByCodePoints(it, HISTORY_TAG_VALUE_MAX) }
        if (encodeCompactEvent(kind, "", kept + listOf(capped)).length <= tagCeiling) {
            kept.add(capped)
        } else if (tagPriority(tag) < Int.MAX_VALUE) {
            shrinkPriorityTagToFit(kind, kept, capped, tagCeiling)?.let(kept::add)
        }
    }
    return kept
}

private fun shrinkPriorityTagToFit(
    kind: Int,
    kept: List<List<String>>,
    tag: List<String>,
    tagCeiling: Int,
): List<String>? {
    if (tag.size < 2) return null
    val name = tag[0]
    val value = tag[1]
    val maxCodePoints = value.codePointCount(0, value.length)
    var low = HISTORY_MIN_PRIORITY_VALUE_CHARS
    var high = maxCodePoints
    var best: List<String>? = null
    while (low <= high) {
        val mid = (low + high) ushr 1
        val candidate = listOf(name, truncateByCodePoints(value, mid))
        if (encodeCompactEvent(kind, "", kept + listOf(candidate)).length <= tagCeiling) {
            best = candidate
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return best
}

private fun fitContentToBudget(
    kind: Int,
    content: String,
    tags: List<List<String>>,
    maxChars: Int,
): String {
    val withFullContent = encodeCompactEvent(kind, content, tags)
    if (withFullContent.length <= maxChars) return withFullContent

    val totalCodePoints = content.codePointCount(0, content.length)
    var low = 0
    var high = totalCodePoints
    var best = encodeCompactEvent(kind, "", tags)
    while (low <= high) {
        val mid = (low + high) ushr 1
        val candidate = if (mid == 0) "" else truncateByCodePoints(content, mid)
        val encoded = encodeCompactEvent(kind, candidate, tags)
        if (encoded.length <= maxChars) {
            best = encoded
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return best
}

private fun tagPriority(tag: List<String>): Int {
    val name = tag.firstOrNull() ?: return Int.MAX_VALUE
    val idx = HISTORY_PRIORITY_TAG_NAMES.indexOf(name)
    return if (idx >= 0) idx else Int.MAX_VALUE
}

private fun truncateByCodePoints(text: String, maxCodePoints: Int): String {
    if (maxCodePoints <= 0) return ""
    if (text.codePointCount(0, text.length) <= maxCodePoints) return text
    if (maxCodePoints == 1) return "…"
    val endIndex = text.offsetByCodePoints(0, maxCodePoints - 1)
    return text.substring(0, endIndex).trimEnd() + "…"
}

private fun encodeCompactEvent(
    kind: Int,
    content: String,
    tags: List<List<String>>,
): String {
    val jsonObject: JsonObject = buildJsonObject {
        put("kind", JsonPrimitive(kind))
        if (tags.isNotEmpty()) {
            put("tags", JsonArray(tags.map { tag -> JsonArray(tag.map(::JsonPrimitive)) }))
        }
        put("content", JsonPrimitive(content))
    }
    return AmberJson.encode(jsonObject)
}

private fun encodeJsonString(value: String): String = AmberJson.encode(JsonPrimitive(value))
