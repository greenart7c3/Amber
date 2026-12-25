package com.greenart7c3.nostrsigner.desktop.ui

import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.d_password_required
import com.greenart7c3.nostrsigner.commonsui.password_too_short
import com.greenart7c3.nostrsigner.commonsui.passwords_do_not_match
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupKeysPasswordValidationTest {
    @Test
    fun blankAndWhitespaceOnlyPasswordsAreRequired() {
        assertEquals(Res.string.d_password_required, singleAccountDesktopPasswordError("", ""))
        assertEquals(Res.string.d_password_required, singleAccountDesktopPasswordError("   ", "   "))
        assertEquals(Res.string.d_password_required, singleAccountDesktopPasswordError("        ", "        "))
    }

    @Test
    fun passwordsShorterThanEightCharactersAreRejectedBeforeConfirmation() {
        assertEquals(Res.string.password_too_short, singleAccountDesktopPasswordError("a", "a"))
        assertEquals(Res.string.password_too_short, singleAccountDesktopPasswordError("1234567", "1234567"))
        assertEquals(Res.string.password_too_short, singleAccountDesktopPasswordError("short", "other"))
    }

    @Test
    fun mismatchedConfirmationIsRejectedAndMatchingEightCharPasswordIsAccepted() {
        assertEquals(Res.string.passwords_do_not_match, singleAccountDesktopPasswordError("12345678", ""))
        assertEquals(Res.string.passwords_do_not_match, singleAccountDesktopPasswordError("12345678", "87654321"))
        assertNull(singleAccountDesktopPasswordError("12345678", "12345678"))
    }
}
