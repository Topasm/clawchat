package com.clawchat.android.core.ui

import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A full-screen page that closes by being pulled down: it follows the finger
 * as a shrinking, round-cornered card over the screen it came from, and either
 * leaves through the bottom or springs back when let go.
 *
 * A list inside keeps its own scroll and hands over only what is left once it
 * is at its top. The screen behind is the caller's to show: [onPullStart] asks
 * for it, [onPullCancel] says the page stayed, and [onClose] runs when the
 * page has left the screen.
 */
@Composable
fun ClawPullDownPage(
    onPullStart: () -> Unit,
    onPullCancel: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val flingVelocity = with(LocalDensity.current) { CLOSE_VELOCITY.toPx() }
    val start by rememberUpdatedState(onPullStart)
    val cancel by rememberUpdatedState(onPullCancel)
    val close by rememberUpdatedState(onClose)
    val pull = remember(scope, flingVelocity) {
        PullDownState(scope, flingVelocity, { start() }, { cancel() }, { close() })
    }
    DisposableEffect(pull) { onDispose(pull::abandon) }

    val edge = MaterialTheme.colorScheme.outlineVariant
    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { pull.height = it.height.toFloat() }
            .drawBehind {
                if (pull.offset > 0f) drawRect(Color.Black, alpha = SCRIM_ALPHA * (1f - pull.fraction))
            }
            // For the parts that do not scroll, such as the title.
            .draggable(
                state = rememberDraggableState { pull.drag(it) },
                orientation = Orientation.Vertical,
                onDragStopped = { velocity -> pull.release(velocity) },
            )
            .nestedScroll(pull.nestedScroll)
            .graphicsLayer {
                if (pull.offset > 0f) {
                    translationY = pull.offset
                    val scale = (1f - SHRINK_RATE * pull.fraction).coerceAtLeast(MIN_SCALE)
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    shape = RoundedCornerShape(CARD_RADIUS)
                    clip = true
                }
            }
            // On a near-black page only a thin line shows where the card ends.
            .drawWithContent {
                drawContent()
                if (pull.offset > 0f) {
                    drawRoundRect(
                        color = edge,
                        cornerRadius = CornerRadius(CARD_RADIUS.toPx()),
                        style = Stroke(2.dp.toPx()),
                    )
                }
            },
    ) {
        content()
    }
}

@Stable
private class PullDownState(
    private val scope: CoroutineScope,
    private val flingVelocity: Float,
    private val onPullStart: () -> Unit,
    private val onPullCancel: () -> Unit,
    private val onClose: () -> Unit,
) {
    var height by mutableFloatStateOf(0f)
    var offset by mutableFloatStateOf(0f)
        private set
    val fraction: Float get() = if (height > 0f) (offset / height).coerceIn(0f, 1f) else 0f

    private var pulling = false
    private var closing = false
    private var settling: Job? = null

    /** Moves the page with the finger and returns how much of [delta] it used. */
    fun drag(delta: Float): Float {
        if (closing || height <= 0f) return 0f
        val next = (offset + delta).coerceIn(0f, height)
        val used = next - offset
        if (used == 0f) return 0f
        settling?.cancel()
        if (!pulling) {
            pulling = true
            onPullStart()
        }
        offset = next
        return used
    }

    fun release(velocity: Float) {
        if (!pulling || closing) return
        val far = fraction > CLOSE_FRACTION && velocity > -flingVelocity
        closing = offset > 0f && (far || velocity > flingVelocity)
        settling?.cancel()
        settling = scope.launch {
            if (closing) {
                animate(offset, height, animationSpec = tween(ClawMotion.ExitMillis, easing = FastOutLinearInEasing)) { value, _ ->
                    offset = value
                }
                pulling = false
                onClose()
            } else {
                animate(offset, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { value, _ ->
                    offset = value.coerceAtLeast(0f)
                }
                pulling = false
                onPullCancel()
            }
        }
    }

    /** The page went away by other means while it was being pulled. */
    fun abandon() {
        if (pulling) onPullCancel()
        pulling = false
    }

    val nestedScroll = object : NestedScrollConnection {
        // Once the page has moved, the list stays still until the page is back in place.
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (offset > 0f && source == NestedScrollSource.UserInput) Offset(0f, drag(available.y)) else Offset.Zero

        // A fling that runs into the top of a list must not take the page with it.
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (available.y > 0f && source == NestedScrollSource.UserInput) Offset(0f, drag(available.y)) else Offset.Zero

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (!pulling) return Velocity.Zero
            release(available.y)
            return available
        }
    }
}

private val CARD_RADIUS = 32.dp
private val CLOSE_VELOCITY = 800.dp

/** Letting go past this share of the height closes the page. */
private const val CLOSE_FRACTION = 0.2f

/** Less than 1, so the card's lower edge never comes up into view. */
private const val SHRINK_RATE = 0.7f
private const val MIN_SCALE = 0.82f
private const val SCRIM_ALPHA = 0.5f
