package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.d_approve
import com.greenart7c3.nostrsigner.commonsui.d_close
import com.greenart7c3.nostrsigner.commonsui.reject
import com.greenart7c3.nostrsigner.desktop.core.AmberLogger
import com.greenart7c3.nostrsigner.desktop.core.BuildVariant
import com.greenart7c3.nostrsigner.desktop.core.PendingBunkerRequest
import com.greenart7c3.nostrsigner.desktop.core.allowsQuickApprove
import com.sun.jna.Native
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.geom.RoundRectangle2D
import javax.swing.JWindow
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

private const val POPUP_TIMEOUT_MS = 60_000L

private val SHADOW_PADDING = 16.dp

private val SCREEN_MARGIN = 4.dp

private val UNSEEN_WAYLAND_TOP_BAR_HEIGHT = 32.dp

private val isMac = System.getProperty("os.name").lowercase().contains("mac")
private val isWindows = System.getProperty("os.name").lowercase().contains("win")
private val isLinux = !isMac && !isWindows

private class PopupAction(val label: String, val onClick: () -> Unit)

private const val DEFAULT_MAC_POPUP_WIDTH_DP = 344
private const val DEFAULT_DESKTOP_POPUP_WIDTH_DP = 364
private const val MIN_POPUP_WIDTH_DP = 260

internal fun popupCardWidth(usableWidth: Int?, defaultWidth: Int): Int {
    if (usableWidth == null) return defaultWidth
    val margin = SCREEN_MARGIN.value.toInt()
    val available = (usableWidth - margin * 2).coerceAtLeast(1)
    return available.coerceAtMost(defaultWidth).coerceAtLeast(minOf(MIN_POPUP_WIDTH_DP, available))
}

internal fun popupPositionForBounds(
    bounds: Rectangle,
    windowSize: DpSize,
    linux: Boolean = isLinux,
    windows: Boolean = isWindows,
): WindowPosition {
    val margin = SCREEN_MARGIN.value.toInt()
    val minX = bounds.x + margin
    val x = (bounds.x + bounds.width - windowSize.width.value.toInt() - margin).coerceAtLeast(minX)
    val top = if (linux && bounds.y == 0) UNSEEN_WAYLAND_TOP_BAR_HEIGHT.value.toInt() else bounds.y
    val y = if (windows) {
        (bounds.y + bounds.height - windowSize.height.value.toInt() - margin).coerceAtLeast(bounds.y + margin)
    } else {
        top + margin
    }
    return WindowPosition(x.dp, y.dp)
}

@Composable
fun RequestNotificationPopup(
    request: PendingBunkerRequest,
    title: String,
    message: String,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    hover: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val usableBounds = remember { runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull() }
    val defaultWidth = if (isMac) DEFAULT_MAC_POPUP_WIDTH_DP else DEFAULT_DESKTOP_POPUP_WIDTH_DP
    val cardWidth = popupCardWidth(usableBounds?.width, defaultWidth).dp
    val cardSize = if (isMac) DpSize(cardWidth, 96.dp) else DpSize(cardWidth, 192.dp)
    val windowSize = DpSize(cardSize.width + SHADOW_PADDING * 2, cardSize.height + SHADOW_PADDING * 2)
    val position = remember(usableBounds, cardSize, windowSize) {
        val targetSize = if (isLinux) cardSize else windowSize
        usableBounds?.let { popupPositionForBounds(it, targetSize) } ?: WindowPosition(Alignment.TopEnd)
    }

    DismissAfterTimeout(request.request.id, hover, onDismiss)

    val actions = buildList {
        if (request.allowsQuickApprove()) add(PopupAction(stringResource(Res.string.d_approve), onApprove))
        add(PopupAction(stringResource(Res.string.reject), onReject))
    }

    val content: @Composable (Dp) -> Unit = { margin ->
        val dark = isDesktopDarkTheme()
        val appear = remember { MutableTransitionState(false).apply { targetState = true } }
        Box(modifier.fillMaxSize().padding(margin)) {
            AnimatedVisibility(
                visibleState = appear,
                enter = fadeIn() + slideInHorizontally { it / 3 },
            ) {
                if (isMac) {
                    MacNotification(title, message, actions, dark, hover, onOpen, onDismiss)
                } else {
                    WindowsToast(title, message, actions, dark, hover, onOpen, onDismiss)
                }
            }
        }
    }

    if (isLinux) {
        LinuxPopupWindow(position, cardSize, content)
    } else {
        Window(
            onCloseRequest = onDismiss,
            state = rememberWindowState(size = windowSize, position = position),
            title = BuildVariant.appName,
            icon = amberIconPainter(),
            undecorated = true,
            transparent = true,
            resizable = false,
            focusable = false,
            alwaysOnTop = true,
        ) { content(SHADOW_PADDING) }
    }
}

@Composable
private fun DismissAfterTimeout(
    requestId: String,
    hover: MutableInteractionSource,
    onDismiss: () -> Unit,
) {
    val hovered by hover.collectIsHoveredAsState()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(requestId, hovered) {
        if (!hovered) {
            delay(POPUP_TIMEOUT_MS.milliseconds)
            currentOnDismiss()
        }
    }
}

@Composable
private fun LinuxPopupWindow(
    position: WindowPosition,
    cardSize: DpSize,
    content: @Composable (Dp) -> Unit,
) {
    val currentContent by rememberUpdatedState(content)
    DisposableEffect(Unit) {
        val width = cardSize.width.value.toInt()
        val height = cardSize.height.value.toInt()
        val popup = JWindow().apply {
            type = java.awt.Window.Type.POPUP
            focusableWindowState = false
            isAutoRequestFocus = false
            isAlwaysOnTop = true
            setBounds(position.x.value.toInt(), position.y.value.toInt(), width, height)
            shape = RoundRectangle2D.Double(0.0, 0.0, width.toDouble(), height.toDouble(), 16.0, 16.0)
            contentPane.add(ComposePanel().apply { setContent { currentContent(0.dp) } })
            addNotify()
            markAsX11Popup(this)
            keepBounds(this)
            isVisible = true
        }
        onDispose { popup.dispose() }
    }
}

@Composable
private fun WindowsToast(
    title: String,
    message: String,
    actions: List<PopupAction>,
    dark: Boolean,
    hover: MutableInteractionSource,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val background = if (dark) Color(0xFF2C2C2C) else Color(0xFFF3F3F3)
    val outline = if (dark) Color(0x1FFFFFFF) else Color(0x14000000)
    val primary = if (dark) Color(0xFFFFFFFF) else Color(0xE4000000)
    val secondary = if (dark) Color(0xC8FFFFFF) else Color(0x9E000000)
    val buttonFill = if (dark) Color(0x0FFFFFFF) else Color(0xB3FFFFFF)
    val buttonOutline = if (dark) Color(0x17FFFFFF) else Color(0x0F000000)
    val shape = RoundedCornerShape(8.dp)

    Column(
        Modifier
            .fillMaxSize()
            .shadow(12.dp, shape)
            .clip(shape)
            .background(background)
            .border(BorderStroke(1.dp, outline), shape)
            .hoverable(hover),
    ) {
        Column(Modifier.fillMaxWidth().weight(1f).clickable(onClick = onOpen)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(amberIconPainter(), contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(BuildVariant.appName, color = secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                CloseGlyph(secondary, stringResource(Res.string.d_close), onDismiss, Modifier.size(40.dp))
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(title, color = primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(message, color = secondary, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            actions.forEach { action ->
                Box(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(buttonFill)
                        .border(BorderStroke(1.dp, buttonOutline), RoundedCornerShape(4.dp))
                        .clickable(onClick = action.onClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(action.label, color = primary, fontSize = 14.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun MacNotification(
    title: String,
    message: String,
    actions: List<PopupAction>,
    dark: Boolean,
    hover: MutableInteractionSource,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val background = if (dark) Color(0xF2323232) else Color(0xF5F6F6F6)
    val outline = if (dark) Color(0x24FFFFFF) else Color(0x1A000000)
    val primary = if (dark) Color(0xFFFFFFFF) else Color(0xD9000000)
    val secondary = if (dark) Color(0xB3FFFFFF) else Color(0x99000000)
    val divider = if (dark) Color(0x1FFFFFFF) else Color(0x1A000000)
    val shape = RoundedCornerShape(18.dp)
    val hovered by hover.collectIsHoveredAsState()

    Box(Modifier.fillMaxSize().hoverable(hover)) {
        Row(
            Modifier
                .fillMaxSize()
                .shadow(10.dp, shape)
                .clip(shape)
                .background(background)
                .border(BorderStroke(1.dp, outline), shape),
        ) {
            Row(
                Modifier.weight(1f).fillMaxHeight().clickable(onClick = onOpen).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(amberIconPainter(), contentDescription = null, modifier = Modifier.size(36.dp))
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(title, color = primary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(message, color = primary, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(divider))
            Column(Modifier.width(86.dp).fillMaxHeight()) {
                actions.forEachIndexed { index, action ->
                    if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(divider))
                    Box(
                        Modifier.fillMaxWidth().weight(1f).clickable(onClick = action.onClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(action.label, color = primary, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
            }
        }
        if (hovered) {
            CloseGlyph(
                secondary,
                stringResource(Res.string.d_close),
                modifier = Modifier
                    .offset((-6).dp, (-6).dp)
                    .size(20.dp)
                    .shadow(2.dp, CircleShape)
                    .clip(CircleShape)
                    .background(background)
                    .border(BorderStroke(1.dp, outline), CircleShape),
                onClick = onDismiss,
                fontSize = 11,
            )
        }
    }
}

@Composable
private fun CloseGlyph(color: Color, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, fontSize: Int = 14) {
    Box(
        modifier.clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text("✕", color = color, fontSize = fontSize.sp)
    }
}

private fun keepBounds(window: java.awt.Window) {
    val wanted = window.bounds
    window.addComponentListener(
        object : java.awt.event.ComponentAdapter() {
            override fun componentMoved(e: java.awt.event.ComponentEvent) = restore()

            override fun componentResized(e: java.awt.event.ComponentEvent) = restore()

            private fun restore() {
                if (window.bounds != wanted) window.bounds = wanted
            }
        },
    )
}

// AWT writes NORMAL for POPUP JWindows on XWayland, stealing focus on map; set XWindowPeer.windowType after addNotify().
@Suppress("NoComments")
private fun markAsX11Popup(window: java.awt.Window) {
    if (!isX11Toolkit(Toolkit.getDefaultToolkit().javaClass.name)) return
    runCatching {
        val toXWindow = Class.forName("sun.awt.X11.XToolkit").getDeclaredMethod("windowToXWindow", Long::class.javaPrimitiveType)
        toXWindow.isAccessible = true
        val peer = toXWindow.invoke(null, Native.getWindowID(window)) ?: return
        Class.forName("sun.awt.X11.XWindowPeer").getDeclaredField("windowType").apply {
            isAccessible = true
            set(peer, java.awt.Window.Type.POPUP)
        }
    }.onFailure { AmberLogger.e("RequestNotificationPopup", "could not set the X11 window type", it) }
}
