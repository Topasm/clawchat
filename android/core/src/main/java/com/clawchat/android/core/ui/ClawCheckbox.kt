package com.clawchat.android.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * The round check that the web's lists use. With no [onCheckedChange] it only
 * shows a state the row around it owns, and takes no touch area of its own.
 *
 * The circle starts where the row's content starts: the touch area is wider
 * than the circle, and its leading margin hangs into the row's own padding.
 */
@Composable
fun ClawCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val fill by animateColorAsState(
        if (checked) scheme.primary else scheme.primary.copy(alpha = 0f),
        tween(ClawMotion.ExitMillis),
        label = "check_fill",
    )
    val outline by animateColorAsState(
        if (checked) scheme.primary else scheme.onSurfaceVariant,
        tween(ClawMotion.ExitMillis),
        label = "check_outline",
    )
    val mark by animateFloatAsState(if (checked) 1f else 0f, tween(ClawMotion.ExitMillis), label = "check_mark")
    Box(
        modifier = if (onCheckedChange != null) {
            modifier
                .hangTouchMargin()
                .minimumInteractiveComponentSize()
                .clip(CircleShape)
                .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
                .size(40.dp)
        } else {
            modifier.size(24.dp)
        }.alpha(if (enabled) 1f else 0.5f),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.size(CheckSize),
            shape = CircleShape,
            color = fill,
            contentColor = scheme.onPrimary,
            border = BorderStroke(1.5.dp, outline),
        ) {
            if (checked || mark > 0f) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp).graphicsLayer {
                            alpha = mark
                            scaleX = 0.6f + 0.4f * mark
                            scaleY = 0.6f + 0.4f * mark
                        },
                    )
                }
            }
        }
    }
}

private val CheckSize = 20.dp

/** Lays the touch area out from the circle's edge, letting its leading margin overhang. */
private fun Modifier.hangTouchMargin(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val margin = ((placeable.width - CheckSize.roundToPx()) / 2).coerceAtLeast(0)
    layout(placeable.width - margin, placeable.height) { placeable.placeRelative(-margin, 0) }
}
