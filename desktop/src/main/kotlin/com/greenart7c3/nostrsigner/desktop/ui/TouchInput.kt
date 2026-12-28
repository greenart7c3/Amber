package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val MIN_FLING_VELOCITY_PX_PER_SEC = 50f
private const val MAX_FLING_IDLE_MS = 40L
private const val HORIZONTAL_SWIPE_DOMINANCE = 1.5f
private val HORIZONTAL_SWIPE_DISTANCE = 64.dp
private val HORIZONTAL_SWIPE_VELOCITY = 600.dp

private enum class DragStartDecision {
    PENDING,
    START,
    CANCEL,
}

private data class DragScrollResult(
    val dragged: Boolean,
    val lastMoveTimeMillis: Long,
    val releaseTimeMillis: Long,
)

private class TouchFlingHolder {
    var job: Job? = null

    fun cancel() {
        job?.cancel()
        job = null
    }
}

// Compose Desktop translates Linux touchscreen drags to PointerType.Mouse, which Foundation's
// scrollable node ignores; handle unconsumed primary-button drags cooperatively on Main.
@Suppress("NoComments")
@Composable
internal fun Modifier.touchDragScroll(
    state: ScrollableState,
    orientation: Orientation = Orientation.Vertical,
    enabled: Boolean = true,
): Modifier {
    val scope = rememberCoroutineScope()
    val flingHolder = remember { TouchFlingHolder() }
    val flingBehavior = ScrollableDefaults.flingBehavior()
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val currentState by rememberUpdatedState(state)
    val currentOrientation by rememberUpdatedState(orientation)
    val currentFlingBehavior by rememberUpdatedState(flingBehavior)

    return pointerInput(enabled, touchSlop) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            trackTouchDragScroll(
                orientation = currentOrientation,
                touchSlop = touchSlop,
                flingHolder = flingHolder,
                canScroll = { delta -> if (delta > 0f) currentState.canScrollForward else currentState.canScrollBackward },
                onScrollDelta = { currentState.dispatchRawDelta(it) },
                onFling = { velocity ->
                    launchTouchFling(scope, flingHolder, currentState, currentFlingBehavior, velocity)
                },
            )
        }
    }
}

private fun launchTouchFling(
    scope: CoroutineScope,
    flingHolder: TouchFlingHolder,
    state: ScrollableState,
    flingBehavior: FlingBehavior,
    initialVelocity: Float,
) {
    flingHolder.cancel()
    flingHolder.job = scope.launch {
        try {
            state.scroll {
                with(flingBehavior) { performFling(initialVelocity) }
            }
        } catch (_: CancellationException) {
        }
    }
}

private suspend fun AwaitPointerEventScope.trackTouchDragScroll(
    orientation: Orientation,
    touchSlop: Float,
    flingHolder: TouchFlingHolder,
    canScroll: (Float) -> Boolean,
    onScrollDelta: (Float) -> Unit,
    onFling: (Float) -> Unit,
) {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
    if (down.type != PointerType.Mouse || hasNonPrimaryButtonPressed(currentEvent.buttons)) return
    flingHolder.cancel()
    val velocityTracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
    val result = awaitDragAndScroll(
        pointerId = down.id,
        downTimeMillis = down.uptimeMillis,
        orientation = orientation,
        touchSlop = touchSlop,
        velocityTracker = velocityTracker,
        canScroll = canScroll,
        onScrollDelta = onScrollDelta,
    )
    val recentlyMoved = result.releaseTimeMillis - result.lastMoveTimeMillis <= MAX_FLING_IDLE_MS
    if (result.dragged && recentlyMoved) {
        val velocity = velocityTracker.calculateVelocity()
        val axisVelocity = if (orientation == Orientation.Vertical) velocity.y else velocity.x
        if (abs(axisVelocity) > MIN_FLING_VELOCITY_PX_PER_SEC) {
            onFling(-axisVelocity)
        }
    }
}

private suspend fun AwaitPointerEventScope.awaitDragAndScroll(
    pointerId: PointerId,
    downTimeMillis: Long,
    orientation: Orientation,
    touchSlop: Float,
    velocityTracker: VelocityTracker,
    canScroll: (Float) -> Boolean,
    onScrollDelta: (Float) -> Unit,
): DragScrollResult {
    var totalDelta = Offset.Zero
    var dragging = false
    var lastMoveTimeMillis = downTimeMillis
    var releaseTimeMillis = downTimeMillis
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
        releaseTimeMillis = change.uptimeMillis
        if (!change.pressed) {
            if (dragging) change.consume()
            break
        }
        if (change.isConsumed) break
        val delta = change.positionChange()
        velocityTracker.addPosition(change.uptimeMillis, change.position)
        if (!dragging) {
            totalDelta += delta
            when (decideDragStart(totalDelta, orientation, touchSlop, canScroll)) {
                DragStartDecision.CANCEL -> break
                DragStartDecision.PENDING -> Unit
                DragStartDecision.START -> {
                    dragging = true
                    lastMoveTimeMillis = change.uptimeMillis
                    change.consume()
                    onScrollDelta(-axisValue(totalDelta, orientation))
                }
            }
        } else if (delta != Offset.Zero) {
            lastMoveTimeMillis = change.uptimeMillis
            change.consume()
            onScrollDelta(-axisValue(delta, orientation))
        }
    }
    return DragScrollResult(dragging, lastMoveTimeMillis, releaseTimeMillis)
}

private fun decideDragStart(
    totalDelta: Offset,
    orientation: Orientation,
    touchSlop: Float,
    canScroll: (Float) -> Boolean,
): DragStartDecision {
    val decision = classifyDragStart(totalDelta, orientation, touchSlop)
    if (decision == DragStartDecision.START && !canScroll(-axisValue(totalDelta, orientation))) {
        return DragStartDecision.CANCEL
    }
    return decision
}

private fun classifyDragStart(
    totalDelta: Offset,
    orientation: Orientation,
    touchSlop: Float,
): DragStartDecision {
    val primary = abs(axisValue(totalDelta, orientation))
    val cross = abs(crossAxisValue(totalDelta, orientation))
    return when {
        primary > touchSlop && primary > cross -> DragStartDecision.START
        cross > touchSlop && cross >= primary -> DragStartDecision.CANCEL
        else -> DragStartDecision.PENDING
    }
}

private fun axisValue(offset: Offset, orientation: Orientation): Float = if (orientation == Orientation.Vertical) offset.y else offset.x

private fun crossAxisValue(offset: Offset, orientation: Orientation): Float = if (orientation == Orientation.Vertical) offset.x else offset.y

private fun hasNonPrimaryButtonPressed(buttons: PointerButtons): Boolean {
    if (buttons.isSecondaryPressed || buttons.isTertiaryPressed) return true
    return buttons.isBackPressed || buttons.isForwardPressed
}

@Composable
internal fun Modifier.touchHorizontalSwipe(
    enabled: Boolean,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
): Modifier {
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val density = LocalDensity.current
    val minDistancePx = with(density) { HORIZONTAL_SWIPE_DISTANCE.toPx() }
    val minVelocityPx = with(density) { HORIZONTAL_SWIPE_VELOCITY.toPx() }
    val currentOnSwipeLeft by rememberUpdatedState(onSwipeLeft)
    val currentOnSwipeRight by rememberUpdatedState(onSwipeRight)

    return pointerInput(enabled, touchSlop, minDistancePx, minVelocityPx) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            trackHorizontalSwipe(
                touchSlop = touchSlop,
                minDistancePx = minDistancePx,
                minVelocityPx = minVelocityPx,
                onSwipeLeft = currentOnSwipeLeft,
                onSwipeRight = currentOnSwipeRight,
            )
        }
    }
}

private suspend fun AwaitPointerEventScope.trackHorizontalSwipe(
    touchSlop: Float,
    minDistancePx: Float,
    minVelocityPx: Float,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
) {
    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
    if (hasNonPrimaryButtonPressed(currentEvent.buttons)) return
    val velocityTracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
    val totalDelta = awaitHorizontalSwipeDelta(down.id, touchSlop, velocityTracker) ?: return
    val velocityX = velocityTracker.calculateVelocity().x
    val sameDirectionVelocity = velocityX * totalDelta.x > 0f && abs(velocityX) >= minVelocityPx
    val passedThreshold = abs(totalDelta.x) >= minDistancePx || sameDirectionVelocity
    if (!passedThreshold || !isDominantlyHorizontal(totalDelta)) return
    if (totalDelta.x < 0f) onSwipeLeft() else onSwipeRight()
}

private suspend fun AwaitPointerEventScope.awaitHorizontalSwipeDelta(
    pointerId: PointerId,
    touchSlop: Float,
    velocityTracker: VelocityTracker,
): Offset? {
    var totalDelta = Offset.Zero
    var locked = false
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == pointerId } ?: return null
        if (!change.pressed) {
            if (locked) change.consume()
            return if (locked) totalDelta else null
        }
        if (change.isConsumed) return null
        totalDelta += change.positionChange()
        velocityTracker.addPosition(change.uptimeMillis, change.position)
        if (!locked) {
            if (abs(totalDelta.y) > touchSlop && !isDominantlyHorizontal(totalDelta)) return null
            if (abs(totalDelta.x) > touchSlop && isDominantlyHorizontal(totalDelta)) {
                locked = true
                change.consume()
            }
        } else {
            change.consume()
        }
    }
}

private fun isDominantlyHorizontal(delta: Offset): Boolean = abs(delta.x) > abs(delta.y) * HORIZONTAL_SWIPE_DOMINANCE

@Composable
internal fun Modifier.bringIntoViewOnFocusAndResize(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val windowHeight = LocalWindowContentSize.current.height

    LaunchedEffect(focused, windowHeight) {
        if (focused) {
            requester.bringIntoView()
        }
    }

    return bringIntoViewRequester(requester).onFocusChanged { focused = it.isFocused }
}

@Composable
internal fun responsiveDialogModifier(maxWidth: Dp = 560.dp): Modifier {
    val compact = LocalLayoutWidth.current == LayoutWidth.COMPACT
    return Modifier
        .widthIn(max = maxWidth)
        .fillMaxWidth()
        .padding(if (compact) 12.dp else 24.dp)
}

internal fun responsiveDialogBodyMaxHeight(
    windowHeight: Dp,
    maxCap: Dp = 460.dp,
    chromeReserve: Dp = 180.dp,
    minHeight: Dp = 96.dp,
): Dp {
    val available = (windowHeight - chromeReserve).coerceAtLeast(minHeight)
    return available.coerceAtMost(maxCap)
}
