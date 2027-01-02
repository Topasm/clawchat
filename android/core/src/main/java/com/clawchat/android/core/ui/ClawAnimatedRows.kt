package com.clawchat.android.core.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * The rows of one card. A row that leaves (completed, deleted, moved to
 * another day) folds away and a new one unfolds, as `animateItem` does for
 * rows that are items of a lazy list themselves. The first rows just appear.
 */
@Composable
fun <T> ClawAnimatedRows(
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    row: @Composable (T) -> Unit,
) {
    val tracker = remember { RowTracker<T>() }
    val rows = remember(items) { tracker.update(items, key) }
    Column(modifier) {
        rows.forEach { entry ->
            key(entry.key) {
                AnimatedVisibility(
                    visibleState = entry.visibility,
                    enter = fadeIn(tween(ClawMotion.EnterMillis)) +
                        expandVertically(tween(ClawMotion.EnterMillis, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(ClawMotion.QuickMillis)) +
                        shrinkVertically(tween(ClawMotion.ExitMillis, easing = FastOutSlowInEasing)),
                ) {
                    row(entry.item)
                }
            }
        }
    }
}

internal class TrackedRow<T>(
    val key: Any,
    val item: T,
    val visibility: MutableTransitionState<Boolean>,
)

/** Keeps a row that left in its old place, hidden, until it has folded away. */
internal class RowTracker<T> {
    private var rows: List<TrackedRow<T>>? = null

    fun update(items: List<T>, key: (T) -> Any): List<TrackedRow<T>> {
        val before = rows
        val known = before.orEmpty().associateBy { it.key }
        val next = items.mapTo(mutableListOf()) { item ->
            val id = key(item)
            val visibility = known[id]?.visibility ?: MutableTransitionState(before == null)
            visibility.targetState = true
            TrackedRow(id, item, visibility)
        }
        val present = next.mapTo(mutableSetOf()) { it.key }
        before.orEmpty().forEachIndexed { index, row ->
            val folded = row.visibility.isIdle && !row.visibility.currentState
            if (row.key in present || folded) return@forEachIndexed
            row.visibility.targetState = false
            // After the row that stood before it, or first.
            val previous = before.orEmpty().getOrNull(index - 1)?.key
            next.add(next.indexOfFirst { it.key == previous } + 1, row)
        }
        rows = next
        return next
    }
}
