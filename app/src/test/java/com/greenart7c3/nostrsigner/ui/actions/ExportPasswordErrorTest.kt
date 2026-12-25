package com.greenart7c3.nostrsigner.ui.actions

import android.content.Context
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.cloud_backup_password_required
import com.greenart7c3.nostrsigner.commonsui.password_is_required
import com.greenart7c3.nostrsigner.commonsui.password_too_short
import com.greenart7c3.nostrsigner.commonsui.passwords_do_not_match
import com.greenart7c3.nostrsigner.service.AccountExportService
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportPasswordErrorTest {
    @Test
    fun aBlankPasswordIsRequired() {
        assertEquals(Res.string.password_is_required, exportPasswordError("", ""))
        assertEquals(Res.string.password_is_required, exportPasswordError("   ", "   "))
    }

    @Test
    fun aPasswordNeedsEightCharacters() {
        assertEquals(Res.string.password_too_short, exportPasswordError("1234567", "1234567"))
    }

    @Test
    fun theConfirmationMustMatch() {
        assertEquals(Res.string.passwords_do_not_match, exportPasswordError("12345678", "12345679"))
    }

    @Test
    fun aLongConfirmedPasswordIsAccepted() {
        assertNull(exportPasswordError("12345678", "12345678"))
    }

    @Test
    fun lengthIsCheckedBeforeTheConfirmation() {
        assertEquals(Res.string.password_too_short, exportPasswordError("short", "other"))
    }

    @Test
    fun singleAccountBackupAllowsBlankForPlaintextAndEnforcesLengthAndConfirmationOtherwise() {
        assertNull(singleAccountBackupPasswordError("", ""))
        assertNull(singleAccountBackupPasswordError("   ", ""))
        assertEquals(Res.string.password_too_short, singleAccountBackupPasswordError("a", "a"))
        assertEquals(Res.string.password_too_short, singleAccountBackupPasswordError("1234567", "1234567"))
        assertEquals(Res.string.password_too_short, singleAccountBackupPasswordError("short", "other"))
        assertEquals(Res.string.passwords_do_not_match, singleAccountBackupPasswordError("12345678", ""))
        assertEquals(Res.string.passwords_do_not_match, singleAccountBackupPasswordError("12345678", "87654321"))
        assertNull(singleAccountBackupPasswordError("12345678", "12345678"))
    }

    @Test
    fun cloudBackupEnforcesRequiredAndMinimumLength() {
        assertEquals(Res.string.cloud_backup_password_required, cloudBackupPasswordError(""))
        assertEquals(Res.string.cloud_backup_password_required, cloudBackupPasswordError("        "))
        assertEquals(Res.string.password_too_short, cloudBackupPasswordError("1"))
        assertEquals(Res.string.password_too_short, cloudBackupPasswordError("1234567"))
        assertNull(cloudBackupPasswordError("12345678"))
    }

    @Test
    fun exportPerAccountNcryptsecRejectsBlankAndShortPasswords() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        assertTrue(AccountExportService.exportPerAccountNcryptsec(context, "").isFailure)
        assertTrue(AccountExportService.exportPerAccountNcryptsec(context, "        ").isFailure)
        assertTrue(AccountExportService.exportPerAccountNcryptsec(context, "1").isFailure)
        assertTrue(AccountExportService.exportPerAccountNcryptsec(context, "1234567").isFailure)
    }
}
