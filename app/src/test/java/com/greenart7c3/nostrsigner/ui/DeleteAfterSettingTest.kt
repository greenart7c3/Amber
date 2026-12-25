package com.greenart7c3.nostrsigner.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeleteAfterSettingTest {
    @Test
    fun `without an existing expiry the indices match DeleteAfterType screen codes`() {
        assertEquals(0, deleteAfterSettingIndex(null, existingDeleteAfter = 0L))
        DeleteAfterType.entries.forEach { type ->
            assertEquals(type.screenCode, deleteAfterSettingIndex(type, existingDeleteAfter = 0L))
            assertEquals(type, deleteAfterFromSettingIndex(type.screenCode, existingDeleteAfter = 0L))
        }
    }

    @Test
    fun `with an existing expiry index 0 represents keeping it and standard options shift by 1`() {
        val existing = 1_800_000_000L
        assertEquals(0, deleteAfterSettingIndex(null, existing))
        assertNull(deleteAfterFromSettingIndex(0, existing))

        DeleteAfterType.entries.forEach { type ->
            val shifted = type.screenCode + 1
            assertEquals(shifted, deleteAfterSettingIndex(type, existing))
            assertEquals(type, deleteAfterFromSettingIndex(shifted, existing))
        }
    }
}
