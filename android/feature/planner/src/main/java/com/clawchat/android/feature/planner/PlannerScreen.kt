package com.clawchat.android.feature.planner

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import com.clawchat.android.core.ui.ClawMobileLayout
import com.clawchat.android.core.ui.ClawFloatingSurface
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.clawchat.android.feature.calendar.CalendarScreen
import com.clawchat.android.feature.today.TodayScreen
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

enum class PlannerPage {
    TODAY,
    WEEK,
    MONTH,
}

internal val PLANNER_PAGE_ORDER = listOf(
    PlannerPage.TODAY,
    PlannerPage.WEEK,
    PlannerPage.MONTH,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlannerScreen(
    initialPage: PlannerPage = PlannerPage.TODAY,
    showAgentFeatures: Boolean = true,
    onNavigateToReview: () -> Unit = {},
    onNavigateToRuns: () -> Unit = {},
    onNavigateToProgress: () -> Unit = {},
    onNavigateToSearch: () -> Unit = {},
    onOpenTask: (String) -> Unit = {},
    onPageChanged: (PlannerPage) -> Unit = {},
) {
    val initialIndex = PLANNER_PAGE_ORDER.indexOf(initialPage).coerceAtLeast(0)
    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { PLANNER_PAGE_ORDER.size },
    )
    val scope = rememberCoroutineScope()

    LaunchedEffect(pagerState, initialPage) {
        val requestedPage = PLANNER_PAGE_ORDER.indexOf(initialPage).coerceAtLeast(0)
        if (pagerState.settledPage != requestedPage) {
            pagerState.scrollToPage(requestedPage)
        }
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page -> onPageChanged(PLANNER_PAGE_ORDER[page]) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            key = { PLANNER_PAGE_ORDER[it].name },
        ) { page ->
            when (PLANNER_PAGE_ORDER[page]) {
                PlannerPage.TODAY -> TodayScreen(
                    showTitle = false,
                    showAgentFeatures = showAgentFeatures,
                    onNavigateToReview = onNavigateToReview,
                    onNavigateToRuns = onNavigateToRuns,
                    onNavigateToProgress = onNavigateToProgress,
                    onNavigateToSearch = onNavigateToSearch,
                    onOpenTask = onOpenTask,
                )
                PlannerPage.WEEK -> WeekScreen(onOpenTask = onOpenTask, showTitle = false)
                PlannerPage.MONTH -> CalendarScreen(onOpenTask = onOpenTask)
            }
        }

        PlannerPageSwitcher(
            selectedPage = PLANNER_PAGE_ORDER[pagerState.currentPage],
            onSelect = { target ->
                val targetIndex = PLANNER_PAGE_ORDER.indexOf(target)
                if (targetIndex != pagerState.currentPage) {
                    scope.launch { pagerState.animateScrollToPage(targetIndex) }
                }
            },
            modifier = Modifier
                // In the title's place, between the pages' menu and search
                // buttons, so it stays put while the pages move under it.
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 68.dp)
                .height(ClawMobileLayout.TopBarHeight)
                .wrapContentHeight(),
        )
    }
}

@Composable
private fun PlannerPageSwitcher(
    selectedPage: PlannerPage,
    onSelect: (PlannerPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    ClawFloatingSurface(modifier = modifier) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            PLANNER_PAGE_ORDER.forEach { page ->
                val selected = page == selectedPage
                Surface(
                    modifier = Modifier.clip(CircleShape).selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSelect(page) },
                    ),
                    shape = CircleShape,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Transparent
                    },
                    contentColor = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ) {
                    Text(
                        text = stringResource(page.labelResource),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private val PlannerPage.labelResource: Int
    get() = when (this) {
        PlannerPage.TODAY -> R.string.planner_today
        PlannerPage.WEEK -> R.string.planner_week
        PlannerPage.MONTH -> R.string.planner_month
    }
