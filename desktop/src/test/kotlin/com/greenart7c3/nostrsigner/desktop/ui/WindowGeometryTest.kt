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
import org.junit.Assert.assertEquals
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
    fun neverGoesBelowMinimumUsableSize() {
        assertEquals(MIN_WINDOW_SIZE, fitWindowSize(DEFAULT_WINDOW_SIZE, 320, 400))
        assertEquals(MIN_WINDOW_SIZE, fitWindowSize(DpSize(100.dp, 100.dp), 1920, 1040))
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
