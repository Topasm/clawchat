package com.clawchat.android.core.ui

import com.clawchat.android.core.ui.icons.ClawIcons
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.clawchat.android.core.R
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * A row with its actions behind it. Swiping right past half of the green tile
 * and letting go completes the task (or reopens a [completed] one); swiping
 * left uncovers a red tile that deletes when tapped, so a slip of the thumb
 * never deletes. While it slides, the row is a rounded card of its own.
 */
@Composable
fun SwipeToDismissCard(
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleComplete: (() -> Unit)? = null,
    completed: Boolean = false,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val completeWidthPx = with(density) { COMPLETE_REVEAL.toPx() }
    val deleteWidthPx = with(density) { DELETE_REVEAL.toPx() }
    val swipeState = remember { AnchoredDraggableState(SwipeCardAnchor.Settled) }

    LaunchedEffect(completeWidthPx, deleteWidthPx, onToggleComplete != null) {
        swipeState.updateAnchors(
            DraggableAnchors {
                SwipeCardAnchor.Settled at 0f
                SwipeCardAnchor.DeleteRevealed at -deleteWidthPx
                if (onToggleComplete != null) {
                    SwipeCardAnchor.Complete at completeWidthPx
                }
            },
        )
    }

    LaunchedEffect(swipeState.settledValue) {
        if (swipeState.settledValue == SwipeCardAnchor.Complete) {
            view.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.CONFIRM
                } else {
                    HapticFeedbackConstants.LONG_PRESS
                },
            )
            onToggleComplete?.invoke()
            swipeState.animateTo(SwipeCardAnchor.Settled)
        }
    }

    val offset = { swipeState.offset.takeUnless(Float::isNaN) ?: 0f }
    // Only the side matters here; the offset itself is read while laying out,
    // so a drag does not recompose the row on every frame.
    val side by remember { derivedStateOf { offset().compareTo(0f) } }
    val container = clawRowContainer()
    val inSection = container.shape == RectangleShape
    // A flat row of a section card reaches the card's edges; its tile does not.
    val inset = if (inSection) SECTION_INSET else 0.dp

    Box(modifier = modifier.fillMaxWidth()) {
        if (side > 0) {
            SwipeTile(
                modifier = Modifier.matchParentSize().swipeTile(offset, inset, atStart = true),
                icon = if (completed) ClawIcons.Refresh else ClawIcons.Check,
                label = stringResource(
                    if (completed) R.string.common_swipe_reopen else R.string.common_swipe_complete,
                ),
                color = MaterialTheme.colorScheme.secondary,
                armed = swipeState.targetValue == SwipeCardAnchor.Complete,
            )
        }
        if (side < 0) {
            SwipeTile(
                modifier = Modifier.matchParentSize().swipeTile(offset, inset, atStart = false),
                icon = ClawIcons.Delete,
                label = stringResource(R.string.common_swipe_delete),
                color = MaterialTheme.colorScheme.error,
                armed = swipeState.targetValue == SwipeCardAnchor.DeleteRevealed,
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onDelete()
                    scope.launch { swipeState.animateTo(SwipeCardAnchor.Settled) }
                },
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offset().roundToInt(), 0) }
                .anchoredDraggable(
                    state = swipeState,
                    orientation = Orientation.Horizontal,
                ),
        ) {
            CompositionLocalProvider(
                LocalClawRowSliding provides (side != 0 && inSection),
                LocalClawRowContainer provides if (side != 0 && inSection) {
                    ClawRowContainer(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.large)
                } else {
                    container
                },
                content = content,
            )
        }
    }
}

/** Fills the space the row has left, less a gap to the row and the [inset] at the edge. */
private fun Modifier.swipeTile(
    offset: () -> Float,
    inset: Dp,
    atStart: Boolean,
): Modifier = layout { measurable, constraints ->
    val shown = if (atStart) offset() else -offset()
    val width = (shown - TILE_GAP.toPx() - inset.toPx()).roundToInt().coerceAtLeast(0)
    val placeable = measurable.measure(Constraints.fixed(width, constraints.maxHeight))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val edge = inset.roundToPx()
        placeable.place(if (atStart) edge else constraints.maxWidth - edge - width, 0)
    }
}

@Composable
private fun SwipeTile(
    icon: ImageVector,
    label: String,
    color: Color,
    armed: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    // The tile deepens once letting go would act.
    val background by animateColorAsState(color.copy(alpha = if (armed) 0.20f else 0.12f), label = "swipe_tile")
    // Beside large text only the icon fits a one-line row.
    val showLabel = LocalDensity.current.fontScale < 1.5f
    Box(
        modifier = modifier
            .clip(MaterialTheme.shapes.large)
            .background(background)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                icon,
                contentDescription = if (showLabel) null else label,
                modifier = Modifier.size(22.dp),
                tint = color,
            )
            if (showLabel) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = color,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

private enum class SwipeCardAnchor { Settled, DeleteRevealed, Complete }

private val COMPLETE_REVEAL = 120.dp
private val DELETE_REVEAL = 88.dp
private val TILE_GAP = 8.dp
private val SECTION_INSET = PlainRowInset
