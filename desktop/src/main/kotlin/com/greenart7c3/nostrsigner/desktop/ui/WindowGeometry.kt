package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import java.awt.GraphicsEnvironment

val DEFAULT_WINDOW_SIZE = DpSize(1100.dp, 780.dp)

val MIN_WINDOW_SIZE = DpSize(300.dp, 260.dp)

val MIN_PERSISTED_WINDOW_SIZE = DpSize(600.dp, 420.dp)

private const val SCREEN_MARGIN_DP = 32
private const val COMPACT_SCREEN_WIDTH_DP = 600
private const val COMPACT_SCREEN_HEIGHT_DP = 500

fun fitWindowSize(desired: DpSize, usableWidth: Int?, usableHeight: Int?): DpSize {
    if (usableWidth == null || usableHeight == null) return desired
    val safeWidth = usableWidth.coerceAtLeast(1)
    val safeHeight = usableHeight.coerceAtLeast(1)
    val margin = if (safeWidth < COMPACT_SCREEN_WIDTH_DP || safeHeight < COMPACT_SCREEN_HEIGHT_DP) 0 else SCREEN_MARGIN_DP
    val minWidth = MIN_WINDOW_SIZE.width.value.toInt().coerceAtMost(safeWidth)
    val minHeight = MIN_WINDOW_SIZE.height.value.toInt().coerceAtMost(safeHeight)
    val maxWidth = (safeWidth - margin).coerceAtLeast(minWidth)
    val maxHeight = (safeHeight - margin).coerceAtLeast(minHeight)
    return DpSize(
        desired.width.value.toInt().coerceIn(minWidth, maxWidth).dp,
        desired.height.value.toInt().coerceIn(minHeight, maxHeight).dp,
    )
}

internal fun shouldPersistWindowBounds(visible: Boolean, minimized: Boolean, size: DpSize): Boolean {
    if (!visible || minimized) return false
    return size.width >= MIN_PERSISTED_WINDOW_SIZE.width && size.height >= MIN_PERSISTED_WINDOW_SIZE.height
}

internal fun isX11Toolkit(toolkitClassName: String): Boolean = toolkitClassName == "sun.awt.X11.XToolkit"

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

private fun initialContentSize(containerDpSize: DpSize): DpSize = if (containerDpSize.isSpecified && containerDpSize.width > 0.dp && containerDpSize.height > 0.dp) {
    containerDpSize
} else {
    DEFAULT_WINDOW_SIZE
}

@Composable
fun MeasuredLayout(modifier: Modifier = Modifier, content: @Composable (LayoutWidth) -> Unit) {
    val density = LocalDensity.current
    var measuredPx by remember { mutableStateOf<IntSize?>(null) }
    val contentSize = measuredPx?.let { size ->
        with(density) { DpSize(size.width.toDp(), size.height.toDp()) }
    } ?: initialContentSize(LocalWindowInfo.current.containerDpSize)
    val layoutWidth = LayoutWidth.of(contentSize.width)
    Box(
        modifier.onSizeChanged { size ->
            if (size.width > 0 && size.height > 0 && size != measuredPx) {
                measuredPx = size
            }
        },
    ) {
        CompositionLocalProvider(
            LocalLayoutWidth provides layoutWidth,
            LocalWindowContentSize provides contentSize,
        ) {
            content(layoutWidth)
        }
    }
}
