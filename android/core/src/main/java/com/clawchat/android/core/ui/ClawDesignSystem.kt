package com.clawchat.android.core.ui

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class ClawTone {
    Default,
    Primary,
    Success,
    Warning,
    Error,
}

@Immutable
data class ClawToneColors(
    val container: Color,
    val onContainer: Color,
    val outline: Color,
)

@Composable
fun rememberClawToneColors(
    tone: ClawTone,
    baseSurface: Color = MaterialTheme.colorScheme.surface,
): ClawToneColors {
    val scheme = MaterialTheme.colorScheme

    fun overlay(color: Color, alpha: Float): Color = color.copy(alpha = alpha).compositeOver(baseSurface)

    return when (tone) {
        ClawTone.Default -> ClawToneColors(
            container = baseSurface,
            onContainer = scheme.onSurface,
            outline = scheme.outlineVariant,
        )

        ClawTone.Primary -> ClawToneColors(
            container = overlay(scheme.primary, 0.06f),
            onContainer = scheme.onSurface,
            outline = scheme.primary.copy(alpha = 0.18f),
        )

        ClawTone.Success -> ClawToneColors(
            container = overlay(scheme.secondary, 0.06f),
            onContainer = scheme.onSurface,
            outline = scheme.secondary.copy(alpha = 0.18f),
        )

        ClawTone.Warning -> ClawToneColors(
            container = overlay(scheme.tertiary, 0.06f),
            onContainer = scheme.onSurface,
            outline = scheme.tertiary.copy(alpha = 0.18f),
        )

        ClawTone.Error -> ClawToneColors(
            container = overlay(scheme.error, 0.05f),
            onContainer = scheme.onSurface,
            outline = scheme.error.copy(alpha = 0.16f),
        )
    }
}

/**
 * What a row stands on. On its own it is a rounded card; in [ClawPlainRows]
 * it lies flat on the page until it is swiped, and in a [ClawSectionCard]
 * a smaller card one step brighter. The colour stays opaque because a swipe
 * reveals the action behind the row.
 */
@Immutable
internal data class ClawRowContainer(val color: Color, val shape: Shape)

/** A flat row mid-swipe looks like a card but keeps its own padding, so its text does not jump. */
internal val LocalClawRowSliding = compositionLocalOf { false }

internal val LocalClawRowContainer = compositionLocalOf<ClawRowContainer?> { null }

@Composable
internal fun clawRowContainer(): ClawRowContainer = LocalClawRowContainer.current
    ?: ClawRowContainer(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.large)

@Composable
fun ClawSectionCard(
    modifier: Modifier = Modifier,
    tone: ClawTone = ClawTone.Default,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = rememberClawToneColors(tone, MaterialTheme.colorScheme.surfaceContainer)
    val shape = MaterialTheme.shapes.large
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = shape,
        color = colors.container,
        contentColor = colors.onContainer,
    ) {
        CompositionLocalProvider(
            LocalClawRowContainer provides ClawRowContainer(
                MaterialTheme.colorScheme.surfaceContainerHighest,
                MaterialTheme.shapes.medium,
            ),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

/** Room a flat row keeps on each side, so it has somewhere to grow into a card. */
internal val PlainRowInset = 12.dp

/** Rows lying flat on the page. They reach [PlainRowInset] past the text they line up with. */
@Composable
fun ClawPlainRows(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalClawRowContainer provides ClawRowContainer(MaterialTheme.colorScheme.background, RectangleShape),
        content = content,
    )
}

/** A quiet heading over a group of rows, "Overdue · 1". */
@Composable
fun ClawGroupTitle(title: String, modifier: Modifier = Modifier, count: Int? = null) {
    Text(
        text = if (count == null) title else "$title · $count",
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A heading and the flat rows that belong to it. */
@Composable
fun ClawListSection(
    modifier: Modifier = Modifier,
    header: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(top = 16.dp)) {
        Column(
            modifier = Modifier.padding(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = header,
        )
        ClawPlainRows {
            Column(
                Modifier.layout { measurable, constraints ->
                    val inset = PlainRowInset.roundToPx()
                    val placeable = measurable.measure(constraints.offset(horizontal = inset * 2))
                    layout(placeable.width - inset * 2, placeable.height) { placeable.place(-inset, 0) }
                },
                content = content,
            )
        }
    }
}

@Composable
fun ClawListItemSurface(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val container = clawRowContainer()
    val plain = container.shape == RectangleShape
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(container.shape)
            .then(
                when {
                    onLongClick != null -> Modifier.combinedClickable(onClick = onClick ?: {}, onLongClick = onLongClick)
                    onClick != null -> Modifier.clickable(onClick = onClick)
                    else -> Modifier
                },
            ),
        shape = container.shape,
        color = container.color,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.heightIn(min = 52.dp).padding(
                horizontal = if (plain || LocalClawRowSliding.current) PlainRowInset else 16.dp,
                vertical = if (plain || LocalClawRowSliding.current) 0.dp else 13.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            content = content,
        )
    }
}

@Composable
fun ClawSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    count: Int? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (count != null) {
            ClawStatusChip(
                text = count.toString(),
                tone = ClawTone.Default,
            )
        }
        if (actionLabel != null && onActionClick != null) {
            TextButton(onClick = onActionClick) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
fun ClawStatusChip(
    text: String,
    modifier: Modifier = Modifier,
    tone: ClawTone = ClawTone.Default,
    leadingIcon: ImageVector? = null,
) {
    val colors = rememberClawToneColors(tone)
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = colors.container,
        contentColor = colors.onContainer,
        border = BorderStroke(
            1.dp,
            colors.outline.copy(alpha = colors.outline.alpha * 0.8f),
        ),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = colors.onContainer,
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
fun ClawMetricPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun ClawEmptyState(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    icon: @Composable (() -> Unit)? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    ClawSectionCard(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .background(
                            MaterialTheme.colorScheme.primaryContainer,
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    icon()
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (actionLabel != null && onActionClick != null) {
                Spacer(modifier = Modifier.size(4.dp))
                TextButton(onClick = onActionClick) {
                    Text(actionLabel)
                }
            }
        }
    }
}

/** The one primary action of a screen, the same size and shape everywhere. */
@Composable
fun ClawFab(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Default.Add,
) {
    SmallFloatingActionButton(
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        onClick = onClick,
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        elevation = FloatingActionButtonDefaults.elevation(
            defaultElevation = 2.dp,
            pressedElevation = 4.dp,
        ),
    ) {
        Icon(icon, contentDescription = contentDescription)
    }
}

/** A tinted square that leads a row with an icon. */
@Composable
fun ClawIconTile(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
) {
    Surface(
        modifier = modifier.size(size),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** A tinted square that leads a row with an initial, for things without an icon. */
@Composable
fun ClawLetterTile(
    text: String,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
) {
    Surface(
        modifier = modifier.size(size),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** The first load of a screen: a quiet spinner, optionally saying what is loading. */
@Composable
fun ClawLoadingState(
    modifier: Modifier = Modifier,
    message: String? = null,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 3.dp,
            )
            if (!message.isNullOrBlank()) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Two or three modes of one screen, shown as a segmented control rather than a text button. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClawSegmentedToggle(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        options.forEachIndexed { index, label ->
            SegmentedButton(
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                // The default active colour is the secondary (green) container,
                // which clashes with the accent everywhere else.
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    activeBorderColor = MaterialTheme.colorScheme.outline,
                ),
                icon = {},
            ) {
                Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The words of a task row: the title with its deadline at the far end, and one
 * grey line that leads with the task's state only when it has something to say.
 */
@Composable
fun ClawTaskText(
    title: String,
    modifier: Modifier = Modifier,
    completed: Boolean = false,
    dueDate: String? = null,
    dateWhenOverdue: Boolean = false,
    status: String? = null,
    statusColor: Color = MaterialTheme.colorScheme.primary,
    details: List<String> = emptyList(),
) {
    val scheme = MaterialTheme.colorScheme
    // The title's middle sits on the 48dp check beside it.
    Column(modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = title,
                modifier = Modifier.weight(1f).alignByBaseline(),
                style = MaterialTheme.typography.titleMedium,
                textDecoration = if (completed) TextDecoration.LineThrough else null,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            dueDate?.let { raw ->
                val state = parseDueMoment(raw)?.state(LocalDueToday.current())
                Text(
                    text = dueLabel(raw, dateWhenOverdue = dateWhenOverdue || completed),
                    modifier = Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        completed -> scheme.onSurfaceVariant
                        state == DueState.Overdue -> scheme.error
                        state == DueState.Today -> scheme.primary
                        state == DueState.Tomorrow -> scheme.tertiary
                        else -> scheme.onSurfaceVariant
                    },
                )
            }
        }
        if (status != null || details.isNotEmpty()) {
            Text(
                text = buildAnnotatedString {
                    status?.let { withStyle(SpanStyle(color = statusColor)) { append(it) } }
                    details.forEach {
                        if (length > 0) append(" · ")
                        append(it)
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
