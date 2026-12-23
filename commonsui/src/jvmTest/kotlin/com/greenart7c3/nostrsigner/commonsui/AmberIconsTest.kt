package com.greenart7c3.nostrsigner.commonsui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AmberIconsTest {
    @Test
    fun `all filled icons build with 24dp dimensions and non-empty paths`() {
        val icons = listOf(
            AmberIcons.Filled.Apps,
            AmberIcons.Filled.Block,
            AmberIcons.Filled.CellTower,
            AmberIcons.Filled.CloudUpload,
            AmberIcons.Filled.ContentCopy,
            AmberIcons.Filled.ContentPaste,
            AmberIcons.Filled.Draw,
            AmberIcons.Filled.ExpandMore,
            AmberIcons.Filled.Feedback,
            AmberIcons.Filled.Key,
            AmberIcons.Filled.Language,
            AmberIcons.Filled.Palette,
            AmberIcons.Filled.PowerSettingsNew,
            AmberIcons.Filled.RadioButtonChecked,
            AmberIcons.Filled.Restore,
            AmberIcons.Filled.SaveAlt,
            AmberIcons.Filled.Security,
            AmberIcons.Filled.SortByAlpha,
            AmberIcons.Filled.StarBorder,
            AmberIcons.Filled.SystemUpdate,
            AmberIcons.Filled.UnfoldMore,
            AmberIcons.Filled.VerifiedUser,
            AmberIcons.Filled.Visibility,
            AmberIcons.Filled.VisibilityOff,
        )

        assertEquals(24, icons.size)
        icons.forEach { icon ->
            assertEquals(24.dp, icon.defaultWidth)
            assertEquals(24.dp, icon.defaultHeight)
            assertEquals(24f, icon.viewportWidth, 0f)
            assertEquals(24f, icon.viewportHeight, 0f)
            assertFalse(icon.name, icon.autoMirror)
            assertTrue(icon.name, icon.root.size > 0)
        }
    }

    @Test
    fun `all outlined icons build with 24dp dimensions and non-empty paths`() {
        val icons = listOf(
            AmberIcons.Outlined.ContentCopy,
            AmberIcons.Outlined.ContentPaste,
            AmberIcons.Outlined.ExpandLess,
            AmberIcons.Outlined.ExpandMore,
            AmberIcons.Outlined.QrCode2,
            AmberIcons.Outlined.Shield,
            AmberIcons.Outlined.Visibility,
            AmberIcons.Outlined.VisibilityOff,
        )

        assertEquals(8, icons.size)
        icons.forEach { icon ->
            assertEquals(24.dp, icon.defaultWidth)
            assertEquals(24.dp, icon.defaultHeight)
            assertEquals(24f, icon.viewportWidth, 0f)
            assertEquals(24f, icon.viewportHeight, 0f)
            assertFalse(icon.name, icon.autoMirror)
            assertTrue(icon.name, icon.root.size > 0)
        }
    }

    @Test
    fun `all autoMirrored icons build with autoMirror enabled`() {
        val icons = listOf(
            AmberIcons.AutoMirrored.Article,
            AmberIcons.AutoMirrored.Backspace,
            AmberIcons.AutoMirrored.CompareArrows,
            AmberIcons.AutoMirrored.Logout,
        )

        assertEquals(4, icons.size)
        icons.forEach { icon ->
            assertEquals(24.dp, icon.defaultWidth)
            assertEquals(24.dp, icon.defaultHeight)
            assertEquals(24f, icon.viewportWidth, 0f)
            assertEquals(24f, icon.viewportHeight, 0f)
            assertTrue(icon.name, icon.autoMirror)
            assertTrue(icon.name, icon.root.size > 0)
        }
        assertNotNull(AmberIcons)
    }
}
