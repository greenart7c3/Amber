package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import java.awt.Rectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowGeometryTest {
    @Test
    fun defaultSizeFitsLargeScreenUnchanged() {
        assertEquals(DEFAULT_WINDOW_SIZE, fitWindowSize(DEFAULT_WINDOW_SIZE, 1920, 1040))
    }

    @Test
    fun shrinksToUsableAreaAboveTaskbar() {
        val usableHeightOf800pxDisplayWith48pxTaskbar = 752
        assertEquals(DpSize(1100.dp, 720.dp), fitWindowSize(DEFAULT_WINDOW_SIZE, 1280, usableHeightOf800pxDisplayWith48pxTaskbar))
    }

    @Test
    fun neverGoesBelowMinimumUsableSizeOnDesktopAndFitsCompactDisplays() {
        assertEquals(DpSize(320.dp, 400.dp), fitWindowSize(DEFAULT_WINDOW_SIZE, 320, 400))
        assertEquals(DpSize(360.dp, 720.dp), fitWindowSize(DEFAULT_WINDOW_SIZE, 360, 720))
        assertEquals(DpSize(720.dp, 360.dp), fitWindowSize(DEFAULT_WINDOW_SIZE, 720, 360))
        assertEquals(DpSize(280.dp, 240.dp), fitWindowSize(DEFAULT_WINDOW_SIZE, 280, 240))
        assertEquals(MIN_WINDOW_SIZE, fitWindowSize(DpSize(100.dp, 100.dp), 1920, 1040))
    }

    @Test
    fun shouldPersistWindowBoundsSkipsCompactAndOskSizes() {
        assertFalse(shouldPersistWindowBounds(visible = false, minimized = false, size = DEFAULT_WINDOW_SIZE))
        assertFalse(shouldPersistWindowBounds(visible = true, minimized = true, size = DEFAULT_WINDOW_SIZE))
        assertFalse(shouldPersistWindowBounds(visible = true, minimized = false, size = DpSize(360.dp, 720.dp)))
        assertFalse(shouldPersistWindowBounds(visible = true, minimized = false, size = DpSize(720.dp, 360.dp)))
        assertFalse(shouldPersistWindowBounds(visible = true, minimized = false, size = DpSize(599.dp, 600.dp)))
        assertFalse(shouldPersistWindowBounds(visible = true, minimized = false, size = DpSize(800.dp, 419.dp)))
        assertTrue(shouldPersistWindowBounds(visible = true, minimized = false, size = MIN_PERSISTED_WINDOW_SIZE))
        assertTrue(shouldPersistWindowBounds(visible = true, minimized = false, size = DEFAULT_WINDOW_SIZE))
    }

    @Test
    fun x11ToolkitCheckMatchesOnlyXToolkit() {
        assertTrue(isX11Toolkit("sun.awt.X11.XToolkit"))
        assertFalse(isX11Toolkit("sun.awt.wl.WLToolkit"))
        assertFalse(isX11Toolkit("sun.lwawt.macosx.LWCToolkit"))
    }

    @Test
    fun popupCardWidthAndPositionStayInsideNarrowMobileScreens() {
        assertEquals(364, popupCardWidth(1920, 364))
        assertEquals(352, popupCardWidth(360, 364))
        assertEquals(312, popupCardWidth(320, 364))
        assertEquals(364, popupCardWidth(null, 364))

        val mobilePos = popupPositionForBounds(
            bounds = Rectangle(0, 0, 360, 720),
            windowSize = DpSize(352.dp, 192.dp),
            linux = true,
            windows = false,
        )
        assertEquals(4.dp, mobilePos.x)
        assertEquals(36.dp, mobilePos.y)

        val desktopPos = popupPositionForBounds(
            bounds = Rectangle(0, 0, 1920, 1040),
            windowSize = DpSize(364.dp, 192.dp),
            linux = true,
            windows = false,
        )
        assertEquals(1552.dp, desktopPos.x)
        assertEquals(36.dp, desktopPos.y)
    }

    @Test
    fun responsiveDialogBodyMaxHeightClampsForOskAndDesktop() {
        assertEquals(96.dp, responsiveDialogBodyMaxHeight(260.dp))
        assertEquals(180.dp, responsiveDialogBodyMaxHeight(360.dp))
        assertEquals(460.dp, responsiveDialogBodyMaxHeight(900.dp))
        assertTrue(isCompactHeight(360.dp))
        assertFalse(isCompactHeight(640.dp))
    }

    @Test
    fun nextRouteForSwipeMovesBetweenSidebarRoutesWithoutWrapping() {
        assertNull(nextRouteForSwipe(Route.IncomingRequest, -1))
        assertEquals(Route.Applications, nextRouteForSwipe(Route.IncomingRequest, 1))
        assertEquals(Route.Relays, nextRouteForSwipe(Route.Applications, 1))
        assertEquals(Route.Applications, nextRouteForSwipe(Route.Relays, -1))
        assertNull(nextRouteForSwipe(Route.Settings, 1))
    }

    @Test
    fun smallScreenGetsSmallWindow() {
        assertEquals(DpSize(608.dp, 568.dp), fitWindowSize(DEFAULT_WINDOW_SIZE, 640, 600))
    }

    @Test
    fun layoutWidthBreakpoints() {
        assertEquals(LayoutWidth.COMPACT, LayoutWidth.of(MIN_WINDOW_SIZE.width))
        assertEquals(LayoutWidth.COMPACT, LayoutWidth.of(599.dp))
        assertEquals(LayoutWidth.MEDIUM, LayoutWidth.of(600.dp))
        assertEquals(LayoutWidth.MEDIUM, LayoutWidth.of(959.dp))
        assertEquals(LayoutWidth.EXPANDED, LayoutWidth.of(960.dp))
        assertEquals(LayoutWidth.EXPANDED, LayoutWidth.of(DEFAULT_WINDOW_SIZE.width))
    }

    @Test
    fun unknownScreenKeepsDesiredSize() {
        assertEquals(DpSize(900.dp, 600.dp), fitWindowSize(DpSize(900.dp, 600.dp), null, null))
    }

    @Test
    fun measuredLayoutTransitionsToCompactWhenPopupHostDisposes() {
        var observedWidth: LayoutWidth? = null
        var observedSize: DpSize? = null
        val scene = ImageComposeScene(width = 1100, height = 780, density = Density(1f)) {
            MeasuredLayout(Modifier.fillMaxSize()) { layoutWidth ->
                observedWidth = layoutWidth
                observedSize = LocalWindowContentSize.current
                if (layoutWidth == LayoutWidth.EXPANDED) {
                    Popup { Box(Modifier.size(40.dp)) }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            assertEquals(LayoutWidth.EXPANDED, observedWidth)
            assertEquals(DpSize(1100.dp, 780.dp), observedSize)

            scene.constraints = Constraints.fixed(500, 780)
            scene.render(32_000_000L)
            scene.render(48_000_000L)
            scene.render(64_000_000L)
            assertEquals(LayoutWidth.COMPACT, observedWidth)
            assertEquals(DpSize(500.dp, 780.dp), observedSize)

            scene.constraints = Constraints.fixed(0, 0)
            scene.render(80_000_000L)
            assertEquals(LayoutWidth.COMPACT, observedWidth)
            assertEquals(DpSize(500.dp, 780.dp), observedSize)
        } finally {
            scene.close()
        }
    }

    @Test
    fun boxWithConstraintsPopupRemovalDuringMeasureDoesNotCrash() {
        var popupMounted = false
        val scene = ImageComposeScene(width = 1100, height = 780, density = Density(1f)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                popupMounted = maxWidth >= 600.dp
                if (popupMounted) {
                    Popup { Box(Modifier.size(40.dp)) }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            assertEquals(true, popupMounted)

            scene.constraints = Constraints.fixed(500, 780)
            scene.render(32_000_000L)
            scene.render(48_000_000L)
            assertEquals(false, popupMounted)
        } finally {
            scene.close()
        }
    }
}
