package com.clawchat.android.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.clawchat.android.core.R

/** The drawer as a screen's top bar sees it: how to open it, and whether something in it waits. */
@Immutable
data class ClawMenu(val hasNews: Boolean, val open: () -> Unit)

/**
 * Null where there is no drawer (onboarding, or a screen composed on its own
 * in a test), so the top bar shows nothing instead of a button that leads nowhere.
 */
val LocalClawMenu = compositionLocalOf<ClawMenu?> { null }

/** Opens the drawer; a dot says an agent is waiting for an answer or a review. */
@Composable
fun ClawMenuButton() {
    val menu = LocalClawMenu.current ?: return
    val description = stringResource(
        if (menu.hasNews) R.string.navigation_open_menu_news else R.string.navigation_open_menu,
    )
    val line = MaterialTheme.colorScheme.onSurface
    Box {
        IconButton(
            onClick = menu.open,
            modifier = Modifier.semantics { contentDescription = description },
        ) {
            Canvas(Modifier.size(20.dp)) {
                listOf(0.2f to 1f, 0.5f to 1f, 0.8f to 0.55f).forEach { (y, end) ->
                    drawLine(
                        color = line,
                        start = Offset(1.dp.toPx(), size.height * y),
                        end = Offset(size.width * end - 1.dp.toPx(), size.height * y),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        if (menu.hasNews) {
            ClawNewsDot(Modifier.align(Alignment.TopEnd).padding(8.dp))
        }
    }
}

/** Something behind this control waits for the user. */
@Composable
internal fun ClawNewsDot(modifier: Modifier = Modifier) {
    Box(modifier.size(9.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape))
}
