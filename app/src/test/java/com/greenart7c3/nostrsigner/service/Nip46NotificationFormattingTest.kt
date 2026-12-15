package com.greenart7c3.nostrsigner.service

import org.junit.Assert.assertEquals
import org.junit.Test

class Nip46NotificationFormattingTest {
    @Test
    fun `formatBunkerNotification includes event preview in unlocked body and omits it from public version`() {
        val formatted = formatBunkerNotification(
            headline = "gittr.space wants you to sign a Git repository",
            eventPreview = "Git repository: amber",
            accountLine = null,
        )

        assertEquals(
            "gittr.space wants you to sign a Git repository\nGit repository: amber",
            formatted.message,
        )
        assertEquals(
            "gittr.space wants you to sign a Git repository",
            formatted.publicMessage,
        )
    }

    @Test
    fun `formatBunkerNotification keeps account line on both versions while redacting preview from public version`() {
        val formatted = formatBunkerNotification(
            headline = "gittr.space wants you to sign a Reaction",
            eventPreview = "Star repository amber",
            accountLine = "Account: main · npub1abc…xyz",
        )

        assertEquals(
            "gittr.space wants you to sign a Reaction\nStar repository amber\nAccount: main · npub1abc…xyz",
            formatted.message,
        )
        assertEquals(
            "gittr.space wants you to sign a Reaction\nAccount: main · npub1abc…xyz",
            formatted.publicMessage,
        )
    }

    @Test
    fun `formatBunkerNotification skips blank event preview`() {
        val formatted = formatBunkerNotification(
            headline = "Amethyst wants you to sign a Note",
            eventPreview = "   ",
            accountLine = null,
        )

        assertEquals("Amethyst wants you to sign a Note", formatted.message)
        assertEquals("Amethyst wants you to sign a Note", formatted.publicMessage)
    }
}
