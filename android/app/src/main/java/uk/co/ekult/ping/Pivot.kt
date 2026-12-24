package uk.co.ekult.ping

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How long after a switch the new page has come to rest. */
const val PIVOT_MS = 550L
private const val HEADER_MS = 250
private const val ARRIVE_MS = 280
private const val DISTANCE_SHARE = 0.15f
private const val FLICK_DP_PER_S = 400f

/** Where a released drag goes: 1 = next page (dragged left), -1 = previous, 0 = stays. */
fun releaseTarget(dragged: Float, width: Float, velocity: Float, flick: Float): Int = when {
    abs(velocity) > flick -> -velocity.sign.toInt()
    abs(dragged) > width * DISTANCE_SHARE -> -dragged.sign.toInt()
    else -> 0
}

/** The shorter way round from one page to another. */
fun stepsTo(from: Int, to: Int, count: Int): Int {
    val forward = (to - from).mod(count)
    return if (forward * 2 <= count) forward else forward - count
}

/** An endless Windows Phone pivot. Positions keep counting past the last page. */
class PivotState(first: Int, private val count: Int, private val scope: CoroutineScope, private val onPage: (Int) -> Unit) {
    /** The page whose title is lit; its content follows a moment later as [shown]. */
    var at by mutableIntStateOf(first)
        private set
    var shown by mutableIntStateOf(first)
        private set
    /** Position of the title strip, in titles. */
    var head by mutableFloatStateOf(first.toFloat())
        private set
    var x by mutableFloatStateOf(0f)
        private set
    var alpha by mutableFloatStateOf(1f)
        private set
    var width = 1f
    private var job: Job? = null

    val page get() = at.mod(count)

    fun go(page: Int) = settle(at + stepsTo(this.page, page, count))

    fun grab() {
        job?.cancel()
        if (shown != at) {
            shown = at
            x = 0f
        }
        alpha = 1f
    }

    fun drag(delta: Float) {
        x += delta
        head = at - x / width
    }

    fun release(velocity: Float, flick: Float) = settle(at + releaseTarget(x, width, velocity, flick))

    /** Two beats: the titles move and the old page leaves, then the new page comes in. */
    fun settle(to: Int) {
        job?.cancel()
        val dir = (to - shown).sign
        at = to
        onPage(page)
        job = scope.launch {
            val fromHead = head
            val fromX = x
            val fromAlpha = alpha
            animate(0f, 1f, animationSpec = tween(HEADER_MS, easing = FastOutSlowInEasing)) { t, _ ->
                head = fromHead + (to - fromHead) * t
                x = fromX + (-dir * width - fromX) * t
                alpha = if (dir == 0) fromAlpha + (1 - fromAlpha) * t else fromAlpha * (1 - t)
            }
            if (dir == 0) return@launch
            shown = to
            animate(0f, 1f, animationSpec = tween(ARRIVE_MS, easing = LinearOutSlowInEasing)) { t, _ ->
                x = dir * width * 0.12f * (1 - t)
                alpha = t
            }
        }
    }
}

@Composable
fun rememberPivotState(count: Int): PivotState {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    return remember { PivotState(page, count, scope) { page = it } }
}

@Composable
fun Pivot(state: PivotState, titles: List<String>, modifier: Modifier = Modifier, page: @Composable (Int) -> Unit) {
    val flick = with(LocalDensity.current) { FLICK_DP_PER_S.dp.toPx() }
    Column(
        modifier
            .onSizeChanged { state.width = it.width.toFloat().coerceAtLeast(1f) }
            .draggable(
                rememberDraggableState(state::drag),
                Orientation.Horizontal,
                onDragStarted = { state.grab() },
                onDragStopped = { state.release(it, flick) },
            ),
    ) {
        TitleStrip(state, titles)
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = state.x; alpha = state.alpha }) {
                key(state.shown) { page(state.shown.mod(titles.size)) }
            }
        }
    }
}

/** One title more than fits on each side, so the strip never shows an end. */
@Composable
private fun TitleStrip(state: PivotState, titles: List<String>) {
    val first by remember(state) { derivedStateOf { floor(state.head).toInt() } }
    Layout(
        content = {
            for (k in -1..titles.size) {
                val index = first + k
                key(index) {
                    val lit = index == state.at
                    // The copies at both ends are only decoration for a screen reader.
                    val spoken = if (k in titles.indices) {
                        Modifier.semantics { selected = lit }
                    } else {
                        Modifier.clearAndSetSemantics { }
                    }
                    Text(
                        titles[index.mod(titles.size)],
                        Modifier
                            .then(spoken)
                            .clickable(null, indication = null, role = SemanticsRole.Tab) { state.settle(index) }
                            .padding(end = 24.dp),
                        color = if (lit) Color.White else Color(0xFF6E6E6E),
                        fontSize = 56.sp,
                        lineHeight = 68.sp,
                        fontWeight = FontWeight.Light,
                        maxLines = 1,
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth().clipToBounds().padding(start = GUTTER),
    ) { measurables, constraints ->
        val placed = measurables.map { it.measure(Constraints()) }
        layout(constraints.maxWidth, placed.maxOf { it.height }) {
            var left = -placed[0].width - ((state.head - first) * placed[1].width).roundToInt()
            placed.forEach {
                it.place(left, 0)
                left += it.width
            }
        }
    }
}
