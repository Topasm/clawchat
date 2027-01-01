package com.clawchat.android.core.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DismissibleNavigationDrawer
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.clawchat.android.core.R
import kotlinx.coroutines.launch

/**
 * A drawer that lies under the app: opening it slides the current screen to
 * the side as a dimmed, round-cornered sheet. Only the menu button opens it,
 * because a swipe on the lists and the planner already means something else;
 * once it is open, a swipe, Back or a tap on the screen closes it.
 */
@Composable
fun ClawPushDrawer(
    drawerState: DrawerState,
    drawerContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val widthPx = with(LocalDensity.current) { DRAWER_WIDTH.toPx() }
    val progress by remember(drawerState, widthPx) {
        derivedStateOf {
            val offset = drawerState.currentOffset
            when {
                offset.isNaN() -> if (drawerState.currentValue == DrawerValue.Open) 1f else 0f
                else -> (1f + offset / widthPx).coerceIn(0f, 1f)
            }
        }
    }
    val revealed by remember(drawerState) {
        derivedStateOf { progress > 0f || drawerState.targetValue == DrawerValue.Open }
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        DismissibleNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = drawerState.isOpen,
            drawerContent = {
                // Composed only while it shows, so TalkBack never walks a closed menu.
                Box(Modifier.width(DRAWER_WIDTH).fillMaxHeight()) { if (revealed) drawerContent() }
            },
        ) {
            val edge = MaterialTheme.colorScheme.outline
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        shape = RoundedCornerShape(SHEET_RADIUS * progress)
                        clip = progress > 0f
                    }
                    .drawWithContent {
                        drawContent()
                        if (progress > 0f) drawRect(Color.Black, alpha = 0.4f * progress)
                    },
            ) {
                content()
                if (revealed) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .border(1.dp, edge, RoundedCornerShape(SHEET_RADIUS))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClickLabel = stringResource(R.string.navigation_close_menu),
                            ) { scope.launch { drawerState.close() } },
                    )
                    // Registered when the drawer opens, so it comes before the screen's own Back.
                    BackHandler { scope.launch { drawerState.close() } }
                }
            }
        }
    }
}

private val DRAWER_WIDTH = 304.dp
private val SHEET_RADIUS = 32.dp
