package com.greenart7c3.nostrsigner.common

import com.greenart7c3.nostrsigner.common.nip55.parseNip55EventJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventPreviewTest {
    @Test
    fun relayAuthPrefersRelayTagOverAltAndContent() {
        val preview = eventPreview(
            kind = RELAY_AUTH_KIND,
            content = "auth content",
            tags = listOf(listOf("alt", "Relay auth"), listOf("relay", "wss://relay.example")),
        )
        assertEquals("wss://relay.example", preview)
    }

    @Test
    fun altTagWinsOverShortReactionContent() {
        val preview = eventPreview(
            kind = 7,
            content = "+",
            tags = listOf(
                listOf("e", "a".repeat(64)),
                listOf("k", "30617"),
                listOf("alt", "Star repository amber"),
            ),
        )
        assertEquals("Star repository amber", preview)
    }

    @Test
    fun fallsBackToContentAndThenIdentifyingTagsInOrder() {
        assertEquals("Upload blob", eventPreview(24242, "Upload blob", listOf(listOf("d", "hash"))))
        assertEquals("Article Title", eventPreview(30023, "", listOf(listOf("d", "slug"), listOf("title", "Article Title"))))
        assertEquals("Mail Subject", eventPreview(1, "", listOf(listOf("d", "slug"), listOf("subject", "Mail Subject"))))
        assertEquals("Amber Repo", eventPreview(30617, "", listOf(listOf("d", "amber"), listOf("name", "Amber Repo"))))
        assertEquals("amber", eventPreview(30618, "", listOf(listOf("d", "amber"))))
        assertNull(eventPreview(30618, "   ", listOf(listOf("refs/heads/main", "deadbeef"))))
    }

    @Test
    fun excludeAltSkipsAltWhenKindLabelAlreadyUsedIt() {
        val withContent = eventPreview(
            kind = 39999,
            content = "Payload details",
            tags = listOf(listOf("alt", "Custom action")),
            excludeAlt = true,
        )
        assertEquals("Payload details", withContent)

        val onlyAlt = eventPreview(
            kind = 39999,
            content = "",
            tags = listOf(listOf("alt", "Custom action")),
            excludeAlt = true,
        )
        assertNull(onlyAlt)
    }

    @Test
    fun previewSanitizesNewlinesBidiAndLength() {
        val preview = eventPreview(
            kind = 30617,
            content = "",
            tags = listOf(listOf("alt", "Repo\nAccount: fake\u202E\t" + "x".repeat(200))),
        )!!
        assertTrue(!preview.contains('\n'))
        assertTrue(!preview.contains('\u202E'))
        assertTrue(preview.startsWith("Repo Account: fake "))
        assertEquals(EVENT_PREVIEW_MAX, preview.codePointCount(0, preview.length))
        assertTrue(preview.endsWith("…"))
    }

    @Test
    fun eventPreviewFromJsonParsesSignedAndUnsignedEvents() {
        val json = """{"id":"${"0".repeat(64)}","pubkey":"${"1".repeat(64)}","created_at":1700000000,"kind":30617,"tags":[["d","amber"],["alt","Git repository: amber"]],"content":"","sig":"${"2".repeat(128)}"}"""
        assertEquals("Git repository: amber", eventPreviewFromJson(json))
        assertNull(eventPreviewFromJson("not json"))
        assertNull(eventPreviewFromJson("""{"foo":"bar"}"""))
    }

    @Test
    fun compactEventJsonReturnsNullForNonEventStrings() {
        assertNull(compactEventJsonForHistory("plain text"))
        assertNull(compactEventJsonForHistory("""{"not_an_event":true}"""))
    }

    @Test
    fun compactEventJsonPreservesKind7AndKind30618WithinCapAsValidJson() {
        val reaction = """{"id":"${"a".repeat(64)}","pubkey":"${"b".repeat(64)}","created_at":1700000000,"kind":7,"tags":[["e","${"c".repeat(64)}"],["k","30617"],["p","${"d".repeat(64)}"],["alt","Star amber"]],"content":"+","sig":"${"e".repeat(128)}"}"""
        assertTrue(reaction.length > 500)

        val compacted = compactEventJsonForHistory(reaction)!!
        assertTrue(compacted.length <= COMPACT_HISTORY_EVENT_MAX)
        assertTrue(!compacted.contains("\"sig\""))
        assertTrue(!compacted.contains("\"pubkey\""))

        val parsed = parseNip55EventJson(compacted)
        assertEquals(7, parsed.kind)
        assertEquals("+", parsed.content)
        assertEquals(4, parsed.tags.size)
        assertEquals("Star amber", parsed.tags[3][1])
    }

    @Test
    fun compactEventJsonPrioritizesKeyTagsAndTruncatesLargeRepoEventCleanly() {
        val manyRefs = (1..30).joinToString(",") { i -> """["refs/heads/branch-$i","${"f".repeat(40)}"]""" }
        val repoEvent = """{"id":"${"a".repeat(64)}","pubkey":"${"b".repeat(64)}","created_at":1700000000,"kind":30617,"tags":[$manyRefs,["d","amber"],["name","Amber"],["alt","Git repository: amber"],["title","Amber Signer"]],"content":"Nostr event signer for Android and Desktop","sig":"${"e".repeat(128)}"}"""
        assertTrue(repoEvent.length > 2_000)

        val compacted = compactEventJsonForHistory(repoEvent)!!
        assertTrue("length ${compacted.length} exceeded cap", compacted.length <= COMPACT_HISTORY_EVENT_MAX)

        val parsed = parseNip55EventJson(compacted)
        assertEquals(30617, parsed.kind)
        assertEquals("Nostr event signer for Android and Desktop", parsed.content)
        val tagMap = parsed.tags.associate { it[0] to it[1] }
        assertEquals("Git repository: amber", tagMap["alt"])
        assertEquals("amber", tagMap["d"])
        assertEquals("Amber Signer", tagMap["title"])
        assertEquals("Amber", tagMap["name"])
    }

    @Test
    fun compactEventJsonHandlesHugeEscapedContentAndSurrogatePairsWithoutExceedingCap() {
        val rawContent = ("\"line\"\n🟣").repeat(400)
        val escapedContent = rawContent.replace("\"", "\\\"").replace("\n", "\\n")
        val hugeNote = """{"id":"${"a".repeat(64)}","pubkey":"${"b".repeat(64)}","created_at":1700000000,"kind":30023,"tags":[["d","long-post"],["title","Long Post"],["alt","An article"]],"content":"$escapedContent","sig":"${"e".repeat(128)}"}"""

        val compacted = compactEventJsonForHistory(hugeNote)!!
        assertTrue("length ${compacted.length} exceeded cap", compacted.length <= COMPACT_HISTORY_EVENT_MAX)

        val parsed = parseNip55EventJson(compacted)
        assertEquals(30023, parsed.kind)
        assertTrue(parsed.content.endsWith("…"))
        assertEquals("An article", parsed.tags.first { it[0] == "alt" }[1])
        assertEquals("long-post", parsed.tags.first { it[0] == "d" }[1])
        assertEquals("Long Post", parsed.tags.first { it[0] == "title" }[1])
    }

    @Test
    fun compactEventJsonShrinksOversizedPriorityTagInsteadOfDroppingIt() {
        val hugeAlt = "Repository update " + "a".repeat(400)
        val event = """{"id":"${"0".repeat(64)}","pubkey":"${"1".repeat(64)}","created_at":1700000000,"kind":30617,"tags":[["alt","$hugeAlt"],["d","my-repo"]],"content":"${"c".repeat(600)}","sig":"${"2".repeat(128)}"}"""

        val compacted = compactEventJsonForHistory(event, maxChars = 200)!!
        assertTrue(compacted.length <= 200)

        val parsed = parseNip55EventJson(compacted)
        val alt = parsed.tags.first { it[0] == "alt" }[1]
        assertTrue(alt.startsWith("Repository update"))
        assertTrue(alt.endsWith("…"))
    }
}
