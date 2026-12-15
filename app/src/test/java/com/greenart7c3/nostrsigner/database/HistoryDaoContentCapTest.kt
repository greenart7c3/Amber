package com.greenart7c3.nostrsigner.database

import com.greenart7c3.nostrsigner.common.COMPACT_HISTORY_EVENT_MAX
import com.greenart7c3.nostrsigner.common.SignerType
import com.greenart7c3.nostrsigner.service.model.AmberEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryDaoContentCapTest {
    private fun entity(type: String, content: String) = HistoryEntity(
        id = 0,
        pkKey = "com.example.app",
        type = type,
        kind = null,
        time = 1_000L,
        accepted = true,
        content = content,
    )

    @Test
    fun `contentToStore keeps normal sized ciphertexts and drops oversized ones`() {
        val withinCap = "x".repeat(HistoryDao.MAX_STORED_CIPHERTEXT_LENGTH)
        val overCap = "y".repeat(HistoryDao.MAX_STORED_CIPHERTEXT_LENGTH + 1)

        assertEquals(withinCap, HistoryDao.contentToStore(entity(SignerType.NIP44_V3_ENCRYPT.name, withinCap)))
        assertEquals("", HistoryDao.contentToStore(entity(SignerType.NIP44_V3_ENCRYPT.name, overCap)))
        assertEquals("", HistoryDao.contentToStore(entity(SignerType.NIP44_DECRYPT.name, overCap)))
    }

    @Test
    fun `contentToStore truncates non-crypto content at 500 chars`() {
        val longEvent = "e".repeat(800)
        assertEquals(longEvent.take(500), HistoryDao.contentToStore(entity(SignerType.SIGN_EVENT.name, longEvent)))
    }

    @Test
    fun `contentToStore compacts signed event json into valid preview json`() {
        val longTags = (1..25).joinToString(",") { i -> """["refs/heads/feature-$i","${"f".repeat(40)}"]""" }
        val signedRepoEvent = """{"id":"${"a".repeat(64)}","pubkey":"${"b".repeat(64)}","created_at":1700000000,"kind":30617,"tags":[$longTags,["d","amber"],["alt","Git repository: amber"],["title","Amber"]],"content":"Signer repo","sig":"${"c".repeat(128)}"}"""

        val stored = HistoryDao.contentToStore(entity(SignerType.SIGN_EVENT.name, signedRepoEvent))
        assertTrue("stored length ${stored.length} exceeded cap", stored.length <= COMPACT_HISTORY_EVENT_MAX)

        val parsed = AmberEvent.fromJson(stored).toEvent()
        assertEquals(30617, parsed.kind)
        assertEquals("Signer repo", parsed.content)
        assertEquals("Git repository: amber", parsed.tags.first { it[0] == "alt" }[1])
        assertEquals("amber", parsed.tags.first { it[0] == "d" }[1])
    }

    @Test
    fun `contentToStore preserves reaction event json above 500 chars`() {
        val signedReaction = """{"id":"${"a".repeat(64)}","pubkey":"${"b".repeat(64)}","created_at":1700000000,"kind":7,"tags":[["e","${"c".repeat(64)}"],["k","30617"],["p","${"d".repeat(64)}"],["alt","Star amber"]],"content":"+","sig":"${"e".repeat(128)}"}"""
        assertTrue(signedReaction.length > 500)

        val stored = HistoryDao.contentToStore(entity(SignerType.SIGN_EVENT.name, signedReaction))
        val parsed = AmberEvent.fromJson(stored).toEvent()
        assertEquals(7, parsed.kind)
        assertEquals("+", parsed.content)
        assertEquals("Star amber", parsed.tags.first { it[0] == "alt" }[1])
    }
}
