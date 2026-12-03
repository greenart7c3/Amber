package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import java.awt.GraphicsEnvironment

val DEFAULT_WINDOW_SIZE = DpSize(1100.dp, 780.dp)

val MIN_WINDOW_SIZE = DpSize(360.dp, 420.dp)

private const val SCREEN_MARGIN_DP = 32

fun fitWindowSize(desired: DpSize, usableWidth: Int?, usableHeight: Int?): DpSize {
    if (usableWidth == null || usableHeight == null) return desired
    val maxWidth = (usableWidth - SCREEN_MARGIN_DP).coerceAtLeast(MIN_WINDOW_SIZE.width.value.toInt())
    val maxHeight = (usableHeight - SCREEN_MARGIN_DP).coerceAtLeast(MIN_WINDOW_SIZE.height.value.toInt())
    return DpSize(
        desired.width.value.toInt().coerceIn(MIN_WINDOW_SIZE.width.value.toInt(), maxWidth).dp,
        desired.height.value.toInt().coerceIn(MIN_WINDOW_SIZE.height.value.toInt(), maxHeight).dp,
    )
}

fun initialWindowSize(savedWidth: Int?, savedHeight: Int?): DpSize {
    val desired = if (savedWidth != null && savedHeight != null) DpSize(savedWidth.dp, savedHeight.dp) else DEFAULT_WINDOW_SIZE
    val usable = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull()
    return fitWindowSize(desired, usable?.width, usable?.height)
}

enum class LayoutWidth {
    COMPACT,
    MEDIUM,
    EXPANDED,
    ;

    companion object {
        fun of(width: Dp): LayoutWidth = when {
            width < 600.dp -> COMPACT
            width < 960.dp -> MEDIUM
            else -> EXPANDED
        }
    }
}

val LocalWindowContentSize = staticCompositionLocalOf { DEFAULT_WINDOW_SIZE }

val LocalLayoutWidth = staticCompositionLocalOf { LayoutWidth.EXPANDED }

@Composable
fun MeasuredLayout(modifier: Modifier = Modifier, content: @Composable (LayoutWidth) -> Unit) {
    BoxWithConstraints(modifier) {
        val layoutWidth = LayoutWidth.of(maxWidth)
        CompositionLocalProvider(
            LocalLayoutWidth provides layoutWidth,
            LocalWindowContentSize provides DpSize(maxWidth, maxHeight),
        ) {
            content(layoutWidth)
        }
    }
}
