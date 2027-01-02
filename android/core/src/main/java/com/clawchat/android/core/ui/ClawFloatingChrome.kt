package com.clawchat.android.core.ui

import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.clawchat.android.core.R

/** Height the floating tab bar covers above the system navigation; zero while it is hidden. */
val LocalFloatingBarSpace = compositionLocalOf { 0.dp }

/** A control that floats over the content: a round button, a pill of actions, the composer. */
@Composable
fun ClawFloatingSurface(
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        content = content,
    )
}

/**
 * A top bar without a bar: a round button, the title and a pill of actions
 * float over the content, which fades out behind them. Pass the scaffold's
 * padding to the list as content padding ([plusContent]), not to its modifier,
 * or nothing scrolls underneath.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClawTopBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val background = MaterialTheme.colorScheme.background
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to background,
                    0.86f to background.copy(alpha = 0.95f),
                    1f to background.copy(alpha = 0f),
                ),
            )
            .windowInsetsPadding(windowInsets)
            .heightIn(min = ClawMobileLayout.TopBarHeight)
            .padding(horizontal = ClawMobileLayout.ContentInset, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ClawFloatingSurface(content = navigationIcon)
        Box(Modifier.weight(1f).padding(horizontal = 4.dp)) { title() }
        if (actions != null) {
            ClawFloatingSurface {
                Row(verticalAlignment = Alignment.CenterVertically, content = actions)
            }
        }
    }
}

@Immutable
data class ClawTab(val label: String, val icon: ImageVector, val hasNews: Boolean = false)

/**
 * The places used most in one floating pill, and the screen's + beside it in a
 * circle of its own. The labels are read by TalkBack; the top bar names the
 * screen in words.
 */
@Composable
fun ClawTabBar(
    tabs: List<ClawTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    action: PrimaryAction? = null,
) {
    val background = MaterialTheme.colorScheme.background
    // The chosen tab is the lighter patch of the pill in both themes.
    val selectedColor = if (background.luminance() > 0.5f) background else MaterialTheme.colorScheme.surfaceContainerHighest
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to background.copy(alpha = 0f), 0.6f to background.copy(alpha = 0.9f)))
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.widthIn(max = 480.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClawFloatingSurface(Modifier.weight(1f).height(TAB_BAR_HEIGHT)) {
                Row(Modifier.padding(5.dp).selectableGroup()) {
                    tabs.forEachIndexed { index, tab ->
                        val selected = index == selectedIndex
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(index) }),
                            shape = CircleShape,
                            color = if (selected) selectedColor else Color.Transparent,
                            border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)) else null,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    tab.icon,
                                    contentDescription = if (tab.hasNews) {
                                        stringResource(R.string.navigation_tab_news, tab.label)
                                    } else {
                                        tab.label
                                    },
                                    modifier = Modifier.size(24.dp),
                                    tint = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                if (tab.hasNews) ClawNewsDot(Modifier.offset(x = 13.dp, y = (-11).dp))
                            }
                        }
                    }
                }
            }
            if (action != null) {
                ClawFab(
                    onClick = action.onClick,
                    contentDescription = action.contentDescription,
                    modifier = Modifier.size(TAB_BAR_HEIGHT),
                )
            }
        }
    }
}

private val TAB_BAR_HEIGHT = 60.dp

/** A snackbar that stays above the floating tab bar. */
@Composable
fun ClawSnackbarHost(hostState: SnackbarHostState) {
    SnackbarHost(hostState, Modifier.padding(bottom = LocalFloatingBarSpace.current))
}

/** Pull to refresh whose spinner comes out from under the floating top bar, not behind it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClawPullToRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    topInset: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset),
            )
        },
        content = content,
    )
}

/** The scaffold's padding plus the list's own margins, as one content padding. */
@Composable
fun PaddingValues.plusContent(
    horizontal: Dp = ClawMobileLayout.ContentInset,
    top: Dp = 4.dp,
    bottom: Dp = 24.dp,
): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = calculateStartPadding(direction) + horizontal,
        end = calculateEndPadding(direction) + horizontal,
        top = calculateTopPadding() + top,
        bottom = calculateBottomPadding() + bottom,
    )
}
