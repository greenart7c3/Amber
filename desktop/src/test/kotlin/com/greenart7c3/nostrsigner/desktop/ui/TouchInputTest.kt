package com.greenart7c3.nostrsigner.desktop.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchInputTest {
    @Test
    fun verticalScrollDragsWithMousePointerAndCancelsChildClick() {
        lateinit var scrollState: ScrollState
        var clicks = 0
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            scrollState = rememberScrollState()
            MeasuredLayout(Modifier.fillMaxSize()) {
                ScrollbarBox(scrollState, Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                        repeat(30) { index ->
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(60.dp)
                                    .clickable { clicks++ },
                            ) {
                                Text("Row $index")
                            }
                        }
                    }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            sendPrimaryDrag(scene, Offset(180f, 400f), Offset(180f, 200f), steps = 5)
            assertTrue("expected scrollState.value > 0, got ${scrollState.value}", scrollState.value > 0)
            assertEquals("dragging past touchSlop must cancel child click", 0, clicks)
        } finally {
            scene.close()
        }
    }

    @Test
    fun tapWithinTouchSlopStillInvokesChildClick() {
        lateinit var scrollState: ScrollState
        var clicks = 0
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            scrollState = rememberScrollState()
            MeasuredLayout(Modifier.fillMaxSize()) {
                ScrollbarBox(scrollState, Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                        repeat(20) { index ->
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(60.dp)
                                    .clickable { clicks++ },
                            ) {
                                Text("Row $index")
                            }
                        }
                    }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            val primary = PointerButtons(isPrimaryPressed = true)
            scene.sendPointerEvent(PointerEventType.Press, Offset(180f, 90f), buttons = primary, type = PointerType.Mouse, timeMillis = 100L)
            scene.render(32_000_000L)
            scene.sendPointerEvent(PointerEventType.Move, Offset(180f, 92f), buttons = primary, type = PointerType.Mouse, timeMillis = 116L)
            scene.render(48_000_000L)
            scene.sendPointerEvent(PointerEventType.Release, Offset(180f, 92f), buttons = PointerButtons(), type = PointerType.Mouse, timeMillis = 132L)
            scene.render(64_000_000L)
            assertEquals(1, clicks)
            assertEquals(0, scrollState.value)
        } finally {
            scene.close()
        }
    }

    @Test
    fun lazyColumnDragsAndFlingsWithMousePointer() {
        val listState = LazyListState()
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            MeasuredLayout(Modifier.fillMaxSize()) {
                ScrollbarBox(listState, Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxSize(), state = listState) {
                        items(60) { index ->
                            Box(Modifier.fillMaxWidth().height(60.dp)) {
                                Text("Item $index")
                            }
                        }
                    }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            sendPrimaryDrag(scene, Offset(180f, 520f), Offset(180f, 120f), steps = 5, stepTimeMillis = 12L)
            val afterReleaseOffset = listState.firstVisibleItemIndex * 60 + listState.firstVisibleItemScrollOffset
            assertTrue("expected list to scroll during drag, offset=$afterReleaseOffset", afterReleaseOffset > 100)
            var frameNs = 200_000_000L
            repeat(15) {
                scene.render(frameNs)
                frameNs += 16_000_000L
            }
            val afterFlingOffset = listState.firstVisibleItemIndex * 60 + listState.firstVisibleItemScrollOffset
            assertTrue("expected fling momentum after release ($afterFlingOffset > $afterReleaseOffset)", afterFlingOffset > afterReleaseOffset)
        } finally {
            scene.close()
        }
    }

    @Test
    fun secondaryButtonDragDoesNotScroll() {
        lateinit var scrollState: ScrollState
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            scrollState = rememberScrollState()
            ScrollbarBox(scrollState, Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                    repeat(30) { index ->
                        Box(Modifier.fillMaxWidth().height(60.dp)) { Text("Row $index") }
                    }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            val secondary = PointerButtons(isSecondaryPressed = true)
            scene.sendPointerEvent(PointerEventType.Press, Offset(180f, 400f), buttons = secondary, type = PointerType.Mouse, timeMillis = 100L)
            scene.sendPointerEvent(PointerEventType.Move, Offset(180f, 200f), buttons = secondary, type = PointerType.Mouse, timeMillis = 120L)
            scene.sendPointerEvent(PointerEventType.Release, Offset(180f, 200f), buttons = PointerButtons(), type = PointerType.Mouse, timeMillis = 140L)
            scene.render(48_000_000L)
            assertEquals(0, scrollState.value)
        } finally {
            scene.close()
        }
    }

    @Test
    fun consumedChildDragDoesNotScrollParent() {
        lateinit var scrollState: ScrollState
        var childConsumedMoves = 0
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            scrollState = rememberScrollState()
            ScrollbarBox(scrollState, Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(400.dp)
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) break
                                        change.consume()
                                        childConsumedMoves++
                                    }
                                }
                            },
                    )
                    repeat(20) { index ->
                        Box(Modifier.fillMaxWidth().height(60.dp)) { Text("Row $index") }
                    }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            sendPrimaryDrag(scene, Offset(180f, 300f), Offset(180f, 120f), steps = 4)
            assertTrue("expected child to consume moves", childConsumedMoves > 0)
            assertEquals("parent must not scroll when child consumed pointer", 0, scrollState.value)
        } finally {
            scene.close()
        }
    }

    @Test
    fun horizontalSwipeNavigatesWithoutTriggeringChildClick() {
        var leftSwipes = 0
        var rightSwipes = 0
        var clicks = 0
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .touchHorizontalSwipe(
                        enabled = true,
                        onSwipeLeft = { leftSwipes++ },
                        onSwipeRight = { rightSwipes++ },
                    ),
            ) {
                Box(Modifier.fillMaxSize().clickable { clicks++ })
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            sendPrimaryDrag(scene, Offset(300f, 300f), Offset(120f, 305f), steps = 5)
            assertEquals(1, leftSwipes)
            assertEquals(0, rightSwipes)
            assertEquals(0, clicks)

            sendPrimaryDrag(scene, Offset(80f, 300f), Offset(260f, 295f), steps = 5)
            assertEquals(1, leftSwipes)
            assertEquals(1, rightSwipes)
            assertEquals(0, clicks)

            sendPrimaryDrag(scene, Offset(180f, 450f), Offset(185f, 200f), steps = 5)
            assertEquals(1, leftSwipes)
            assertEquals(1, rightSwipes)
        } finally {
            scene.close()
        }
    }

    @Test
    fun movableContentPreservesStateAcrossCompactAndExpandedConvergence() {
        var createdInstances = 0
        var observedLayout: LayoutWidth? = null
        val scene = ImageComposeScene(width = 360, height = 720, density = Density(1f)) {
            MeasuredLayout(Modifier.fillMaxSize()) { layoutWidth ->
                observedLayout = layoutWidth
                val sharedContent = remember {
                    movableContentOf {
                        remember { createdInstances++ }
                        Box(Modifier.fillMaxSize())
                    }
                }
                if (layoutWidth == LayoutWidth.COMPACT) {
                    Column(Modifier.fillMaxSize()) { sharedContent() }
                } else {
                    Row(Modifier.fillMaxSize()) { sharedContent() }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            assertEquals(LayoutWidth.COMPACT, observedLayout)
            assertEquals(1, createdInstances)

            scene.constraints = Constraints.fixed(720, 360)
            scene.render(32_000_000L)
            scene.render(48_000_000L)
            assertEquals(LayoutWidth.MEDIUM, observedLayout)
            assertEquals(1, createdInstances)

            scene.constraints = Constraints.fixed(1100, 780)
            scene.render(64_000_000L)
            scene.render(80_000_000L)
            assertEquals(LayoutWidth.EXPANDED, observedLayout)
            assertEquals(1, createdInstances)

            scene.constraints = Constraints.fixed(360, 300)
            scene.render(96_000_000L)
            scene.render(112_000_000L)
            assertEquals(LayoutWidth.COMPACT, observedLayout)
            assertEquals(1, createdInstances)
        } finally {
            scene.close()
        }
    }

    @Test
    fun nestedTouchDragScrollHandsOffToOuterWhenInnerCannotScroll() {
        lateinit var outerScroll: ScrollState
        lateinit var innerScroll: ScrollState
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            outerScroll = rememberScrollState()
            innerScroll = rememberScrollState()
            MeasuredLayout(Modifier.fillMaxSize()) {
                ScrollbarBox(outerScroll, Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().verticalScroll(outerScroll)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                                .touchDragScroll(innerScroll)
                                .verticalScroll(innerScroll),
                        ) {
                            Text("Short preview")
                        }
                        repeat(25) { index ->
                            Box(Modifier.fillMaxWidth().height(60.dp)) { Text("Outer row $index") }
                        }
                    }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            sendPrimaryDrag(scene, Offset(180f, 200f), Offset(180f, 60f), steps = 5)
            assertEquals(0, innerScroll.value)
            assertTrue("expected outer scroll to take over, got ${outerScroll.value}", outerScroll.value > 0)
        } finally {
            scene.close()
        }
    }

    @Test
    fun dragAndHoldDoesNotFlingOnRelease() {
        val listState = LazyListState()
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            MeasuredLayout(Modifier.fillMaxSize()) {
                ScrollbarBox(listState, Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxSize(), state = listState) {
                        items(60) { index ->
                            Box(Modifier.fillMaxWidth().height(60.dp)) { Text("Item $index") }
                        }
                    }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            val primary = PointerButtons(isPrimaryPressed = true)
            var timeMillis = 100L
            var frameNs = 32_000_000L
            scene.sendPointerEvent(PointerEventType.Press, Offset(180f, 520f), buttons = primary, type = PointerType.Mouse, timeMillis = timeMillis)
            scene.render(frameNs)
            for (step in 1..5) {
                timeMillis += 12L
                frameNs += 12_000_000L
                val y = 520f - step * 80f
                scene.sendPointerEvent(PointerEventType.Move, Offset(180f, y), buttons = primary, type = PointerType.Mouse, timeMillis = timeMillis)
                scene.render(frameNs)
            }
            val holdTimeMillis = timeMillis + 300L
            frameNs += 300_000_000L
            scene.sendPointerEvent(PointerEventType.Release, Offset(180f, 120f), buttons = PointerButtons(), type = PointerType.Mouse, timeMillis = holdTimeMillis)
            scene.render(frameNs)
            val afterReleaseOffset = listState.firstVisibleItemIndex * 60 + listState.firstVisibleItemScrollOffset
            assertTrue("expected drag to scroll before hold", afterReleaseOffset > 100)
            repeat(15) {
                frameNs += 16_000_000L
                scene.render(frameNs)
            }
            val afterWaitOffset = listState.firstVisibleItemIndex * 60 + listState.firstVisibleItemScrollOffset
            assertEquals("holding still before release must not fling", afterReleaseOffset, afterWaitOffset)
        } finally {
            scene.close()
        }
    }

    @Test
    fun cancelledSwipeReversingDirectionDoesNotTriggerSwipe() {
        var leftSwipes = 0
        var rightSwipes = 0
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .touchHorizontalSwipe(
                        enabled = true,
                        onSwipeLeft = { leftSwipes++ },
                        onSwipeRight = { rightSwipes++ },
                    ),
            )
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            val primary = PointerButtons(isPrimaryPressed = true)
            scene.sendPointerEvent(PointerEventType.Press, Offset(180f, 300f), buttons = primary, type = PointerType.Mouse, timeMillis = 100L)
            scene.render(32_000_000L)
            scene.sendPointerEvent(PointerEventType.Move, Offset(230f, 300f), buttons = primary, type = PointerType.Mouse, timeMillis = 160L)
            scene.render(92_000_000L)
            scene.sendPointerEvent(PointerEventType.Move, Offset(200f, 300f), buttons = primary, type = PointerType.Mouse, timeMillis = 172L)
            scene.render(104_000_000L)
            scene.sendPointerEvent(PointerEventType.Release, Offset(200f, 300f), buttons = PointerButtons(), type = PointerType.Mouse, timeMillis = 180L)
            scene.render(112_000_000L)
            assertEquals(0, leftSwipes)
            assertEquals(0, rightSwipes)
        } finally {
            scene.close()
        }
    }

    @Test
    fun compactDesktopSelectionContainerDoesNotBlockTouchDragScroll() {
        lateinit var scrollState: ScrollState
        val scene = ImageComposeScene(width = 360, height = 640, density = Density(1f)) {
            scrollState = rememberScrollState()
            MeasuredLayout(Modifier.fillMaxSize()) {
                ScrollbarBox(scrollState, Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().verticalScroll(scrollState)) {
                        repeat(20) { index ->
                            DesktopSelectionContainer {
                                Box(Modifier.fillMaxWidth().height(60.dp)) {
                                    Text("Selectable detail line $index")
                                }
                            }
                        }
                    }
                }
            }
        }
        try {
            scene.render(0L)
            scene.render(16_000_000L)
            sendPrimaryDrag(scene, Offset(180f, 400f), Offset(180f, 180f), steps = 5)
            assertTrue("expected scrollState.value > 0 in compact layout, got ${scrollState.value}", scrollState.value > 0)
        } finally {
            scene.close()
        }
    }

    private fun sendPrimaryDrag(
        scene: ImageComposeScene,
        start: Offset,
        end: Offset,
        steps: Int,
        stepTimeMillis: Long = 16L,
    ) {
        val primary = PointerButtons(isPrimaryPressed = true)
        var timeMillis = 100L
        var frameNs = 32_000_000L
        scene.sendPointerEvent(PointerEventType.Press, start, buttons = primary, type = PointerType.Mouse, timeMillis = timeMillis)
        scene.render(frameNs)
        for (step in 1..steps) {
            val fraction = step.toFloat() / steps.toFloat()
            val pos = Offset(
                x = start.x + (end.x - start.x) * fraction,
                y = start.y + (end.y - start.y) * fraction,
            )
            timeMillis += stepTimeMillis
            frameNs += stepTimeMillis * 1_000_000L
            scene.sendPointerEvent(PointerEventType.Move, pos, buttons = primary, type = PointerType.Mouse, timeMillis = timeMillis)
            scene.render(frameNs)
        }
        timeMillis += stepTimeMillis
        frameNs += stepTimeMillis * 1_000_000L
        scene.sendPointerEvent(PointerEventType.Release, end, buttons = PointerButtons(), type = PointerType.Mouse, timeMillis = timeMillis)
        scene.render(frameNs)
    }
}
