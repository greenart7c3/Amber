package com.greenart7c3.nostrsigner.service

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.greenart7c3.nostrsigner.AmberLog
import com.greenart7c3.nostrsigner.BuildFlavorChecker
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KillSwitchTileServiceTest {
    private val labels = KillSwitchTileLabels(
        label = "Kill switch",
        on = "On",
        off = "Off",
    )

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `enabled kill switch presents active tile state`() {
        val presentation = killSwitchTilePresentation(
            enabled = true,
            isOfflineFlavor = false,
            labels = labels,
        )

        assertEquals(Tile.STATE_ACTIVE, presentation.state)
        assertEquals("Kill switch", presentation.label)
        assertEquals("On", presentation.subtitle)
        assertEquals("Kill switch, On", presentation.contentDescription)
    }

    @Test
    fun `disabled kill switch presents inactive tile state`() {
        val presentation = killSwitchTilePresentation(
            enabled = false,
            isOfflineFlavor = false,
            labels = labels,
        )

        assertEquals(Tile.STATE_INACTIVE, presentation.state)
        assertEquals("Kill switch", presentation.label)
        assertEquals("Off", presentation.subtitle)
        assertEquals("Kill switch, Off", presentation.contentDescription)
    }

    @Test
    fun `offline flavor presents unavailable tile state`() {
        val presentation = killSwitchTilePresentation(
            enabled = true,
            isOfflineFlavor = true,
            labels = labels,
        )

        assertEquals(Tile.STATE_UNAVAILABLE, presentation.state)
    }

    @Test
    fun `applyTilePresentation sets tile fields and calls updateTile`() {
        val tile = mockk<Tile>(relaxed = true)
        val icon = mockk<Icon>()
        val presentation = killSwitchTilePresentation(
            enabled = true,
            isOfflineFlavor = false,
            labels = labels,
        )

        applyTilePresentation(tile, presentation, icon)

        verify { tile.state = Tile.STATE_ACTIVE }
        verify { tile.label = "Kill switch" }
        verify { tile.contentDescription = "Kill switch, On" }
        verify { tile.icon = icon }
        verify(exactly = 1) { tile.updateTile() }
    }

    @Test
    fun `unlocked click toggles immediately without requesting unlock`() {
        var unlockCalled = false
        var toggled = false

        handleKillSwitchTileClick(
            isOfflineFlavor = false,
            isLocked = false,
            unlockAndRun = { unlockCalled = true },
            onToggle = { toggled = true },
        )

        assertFalse(unlockCalled)
        assertTrue(toggled)
    }

    @Test
    fun `locked click gates toggle behind unlockAndRun`() {
        var pendingAction: Runnable? = null
        var toggled = false

        handleKillSwitchTileClick(
            isOfflineFlavor = false,
            isLocked = true,
            unlockAndRun = { pendingAction = it },
            onToggle = { toggled = true },
        )

        assertFalse(toggled)
        assertTrue(pendingAction != null)

        pendingAction!!.run()
        assertTrue(toggled)
    }

    @Test
    fun `offline click does not toggle or request unlock`() {
        var unlockCalled = false
        var toggled = false

        handleKillSwitchTileClick(
            isOfflineFlavor = true,
            isLocked = false,
            unlockAndRun = { unlockCalled = true },
            onToggle = { toggled = true },
        )

        assertFalse(unlockCalled)
        assertFalse(toggled)
    }

    @Test
    fun `requestRefresh skips offline flavor`() {
        mockkObject(BuildFlavorChecker)
        every { BuildFlavorChecker.isOfflineFlavor() } returns true
        mockkStatic(TileService::class)
        val context = mockk<Context>(relaxed = true)

        KillSwitchTileService.requestRefresh(context)

        verify(exactly = 0) { TileService.requestListeningState(any(), any()) }
    }

    @Test
    fun `requestRefresh calls TileService requestListeningState on online flavor`() {
        mockkObject(BuildFlavorChecker)
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        mockkConstructor(ComponentName::class)
        mockkStatic(TileService::class)
        every { TileService.requestListeningState(any(), any()) } returns Unit
        val context = mockk<Context>(relaxed = true)

        KillSwitchTileService.requestRefresh(context)

        verify(exactly = 1) { TileService.requestListeningState(context, any()) }
    }

    @Test
    fun `requestRefresh logs and swallows system failures`() {
        mockkObject(BuildFlavorChecker)
        every { BuildFlavorChecker.isOfflineFlavor() } returns false
        mockkObject(AmberLog)
        every { AmberLog.e(any(), any(), any()) } returns Unit
        mockkConstructor(ComponentName::class)
        mockkStatic(TileService::class)
        every { TileService.requestListeningState(any(), any()) } throws IllegalStateException("unavailable")
        val context = mockk<Context>(relaxed = true)

        KillSwitchTileService.requestRefresh(context)

        verify(exactly = 1) { AmberLog.e(any(), any(), any<IllegalStateException>()) }
    }

    @Test
    fun `no-arg constructor is available for Android service creation`() {
        KillSwitchTileService::class.java.getDeclaredConstructor()
    }
}
