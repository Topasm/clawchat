package com.clawchat.android.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clawchat.android.core.ui.TaskCreateSheet
import com.clawchat.android.core.ui.localizedErrorMessage
import com.clawchat.android.core.ui.icons.ClawIcons
import com.clawchat.android.core.ui.theme.clawSemanticColors
import com.clawchat.android.core.R as CoreR

/** The rows of the home list that can be the place on screen. */
enum class HomePlace { INBOX, TODAY, SCHEDULE, TASKS, PROGRESS, PROJECTS, CHAT }

/**
 * The home list, shown in the drawer: one row per place in the app, each one
 * tap away. Rows that need a server are shown only with [showServerFeatures];
 * [isLocalOnly] labels Settings with the device instead of a connection, and
 * [selected] marks the place behind the drawer.
 */
@Composable
fun HomeScreen(
    showServerFeatures: Boolean,
    isLocalOnly: Boolean,
    selected: HomePlace? = null,
    onOpenInbox: () -> Unit = {},
    onOpenToday: () -> Unit = {},
    onOpenSchedule: () -> Unit = {},
    onOpenTasks: () -> Unit = {},
    onOpenProgress: () -> Unit = {},
    onOpenSessions: () -> Unit = {},
    onOpenProject: (String) -> Unit = {},
    onOpenAllProjects: () -> Unit = {},
    onOpenChat: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateSheet by remember { mutableStateOf(false) }

    // Counts and rings go stale while the drawer is closed; reread each time it opens.
    LaunchedEffect(Unit) { viewModel.refresh() }

    val errorMessage = state.error?.let { localizedErrorMessage(it) }
    LaunchedEffect(errorMessage) {
        val message = errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearError()
    }

    HomeContent(
        state = state,
        showServerFeatures = showServerFeatures,
        isLocalOnly = isLocalOnly,
        selected = selected,
        snackbarHostState = snackbarHostState,
        onOpenInbox = onOpenInbox,
        onOpenToday = onOpenToday,
        onOpenSchedule = onOpenSchedule,
        onOpenTasks = onOpenTasks,
        onOpenProgress = onOpenProgress,
        onOpenSessions = onOpenSessions,
        onOpenProject = onOpenProject,
        onOpenAllProjects = onOpenAllProjects,
        onOpenChat = onOpenChat,
        onOpenSettings = onOpenSettings,
        onOpenSearch = onOpenSearch,
        onNewTask = { showCreateSheet = true },
    )

    if (showCreateSheet) {
        TaskCreateSheet(
            onDismiss = { showCreateSheet = false },
            onCreate = { data ->
                viewModel.createTask(data)
                showCreateSheet = false
            },
        )
    }
}

/** The list for one state, without its view model; [HomeScreen] wires it up. */
@Composable
internal fun HomeContent(
    state: HomeUiState,
    showServerFeatures: Boolean,
    isLocalOnly: Boolean,
    snackbarHostState: SnackbarHostState,
    onOpenInbox: () -> Unit,
    onOpenToday: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenProgress: () -> Unit,
    onOpenSessions: () -> Unit,
    onOpenProject: (String) -> Unit,
    onOpenAllProjects: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onNewTask: () -> Unit,
    selected: HomePlace? = null,
) {
    val semantic = clawSemanticColors()
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    val amber = MaterialTheme.colorScheme.tertiary
    val shownProjects = state.projects.take(HomeViewModel.PROJECT_ROWS)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 24.dp),
        ) {
            item { Brand() }
            item { SearchField(onClick = onOpenSearch) }
            if (showServerFeatures) {
                item {
                    HomeRow(
                        icon = HomeIcons.Inbox,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        label = stringResource(R.string.home_inbox),
                        onClick = onOpenInbox,
                        selected = selected == HomePlace.INBOX,
                        trailing = countOrNull(state.inboxCount),
                    )
                }
            }
            item {
                HomeRow(
                    icon = HomeIcons.Star,
                    tint = semantic.today,
                    label = stringResource(R.string.home_today),
                    onClick = onOpenToday,
                    selected = selected == HomePlace.TODAY,
                    trailing = countOrNull(state.todayCount),
                )
            }
            item {
                HomeRow(
                    icon = HomeIcons.Calendar,
                    tint = semantic.deadline,
                    label = stringResource(R.string.home_schedule),
                    onClick = onOpenSchedule,
                    selected = selected == HomePlace.SCHEDULE,
                )
            }
            item {
                HomeRow(
                    icon = HomeIcons.List,
                    tint = semantic.tasks,
                    label = stringResource(R.string.home_tasks),
                    onClick = onOpenTasks,
                    selected = selected == HomePlace.TASKS,
                    trailing = countOrNull(state.taskCount),
                )
            }
            if (showServerFeatures) {
                item {
                    // Quiet unless something waits: no "0" when nothing does.
                    val busy = state.checkCount > 0 || state.runningCount > 0
                    HomeRow(
                        icon = HomeIcons.Clock,
                        tint = amber,
                        label = stringResource(R.string.home_progress),
                        onClick = onOpenProgress,
                        selected = selected == HomePlace.PROGRESS,
                        trailing = if (busy) {
                            {
                                Text(
                                    text = stringResource(
                                        R.string.home_progress_counts,
                                        state.checkCount,
                                        state.runningCount,
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = amber,
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
                item {
                    HomeRow(
                        icon = ClawIcons.Terminal,
                        tint = grey,
                        label = stringResource(R.string.home_sessions),
                        onClick = onOpenSessions,
                    )
                }
                item {
                    HomeRow(
                        icon = HomeIcons.Chat,
                        tint = grey,
                        label = stringResource(R.string.home_chat),
                        onClick = onOpenChat,
                        selected = selected == HomePlace.CHAT,
                    )
                }
                item {
                    HomeRow(
                        icon = ClawIcons.Folder,
                        tint = grey,
                        label = stringResource(R.string.home_projects),
                        onClick = onOpenAllProjects,
                        selected = selected == HomePlace.PROJECTS,
                    )
                }
                items(shownProjects, key = HomeProject::id) { project ->
                    ProjectRow(project = project, onClick = { onOpenProject(project.id) })
                }
                if (state.projects.size > shownProjects.size) {
                    item { AllProjectsRow(onClick = onOpenAllProjects) }
                }
            }
            item {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
            item {
                HomeRow(
                    icon = Icons.Default.Add,
                    tint = MaterialTheme.colorScheme.onSurface,
                    label = stringResource(R.string.home_cd_new_task),
                    onClick = onNewTask,
                )
            }
            item {
                HomeRow(
                    icon = HomeIcons.Settings,
                    tint = grey,
                    label = stringResource(R.string.home_settings),
                    onClick = onOpenSettings,
                ) {
                    when {
                        isLocalOnly || !showServerFeatures -> Text(
                            text = stringResource(R.string.home_this_device),
                            style = MaterialTheme.typography.bodySmall,
                            color = grey,
                        )
                        else -> ConnectionState(
                            connected = state.isConnected,
                            connectedColor = semantic.connected,
                            grey = grey,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Brand() {
    Row(
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(CoreR.drawable.ic_agent_todo_brand),
            contentDescription = null,
            modifier = Modifier.size(32.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text("ClawChat", style = MaterialTheme.typography.headlineSmall)
    }
}

/** A grey number beside a row, or nothing when there is nothing to count. */
private fun countOrNull(count: Int): (@Composable () -> Unit)? =
    if (count <= 0) {
        null
    } else {
        {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

/** Looks like a search box; the real field lives on the search screen. */
@Composable
private fun SearchField(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(RowIconSlot), contentAlignment = Alignment.Center) {
                Icon(
                    HomeIcons.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(RowIconGap))
            Text(
                text = stringResource(R.string.home_search),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val RowIconSlot = 22.dp
private val RowIconGap = 14.dp
private val RowShape = RoundedCornerShape(24.dp)

@Composable
private fun HomeRow(
    icon: ImageVector,
    tint: Color,
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RowShape)
            .selectable(selected = selected, onClick = onClick),
        shape = RowShape,
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 52.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Every icon sits in the same slot, so the labels line up.
            Icon(icon, contentDescription = null, modifier = Modifier.size(RowIconSlot), tint = tint)
            Spacer(Modifier.width(RowIconGap))
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailing != null) {
                Spacer(Modifier.width(12.dp))
                trailing()
            }
        }
    }
}

/** A project under the Projects row, tied to it by a short curved line. */
@Composable
private fun ProjectRow(project: HomeProject, onClick: () -> Unit) {
    val progressDescription = stringResource(R.string.home_cd_project_progress, project.done, project.total)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RowShape)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BranchLine()
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            ProgressPie(
                fraction = project.fraction,
                modifier = Modifier
                    .size(18.dp)
                    .semantics { contentDescription = progressDescription },
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = project.title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AllProjectsRow(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RowShape)
            .clickable(onClick = onClick)
            .padding(start = 92.dp, end = 16.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            stringResource(R.string.home_projects_all),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun BranchLine() {
    val color = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.size(width = 28.dp, height = 52.dp)) {
        val x = (RowIconSlot / 2).toPx()
        val middle = size.height / 2
        val radius = 10.dp.toPx()
        drawPath(
            Path().apply {
                moveTo(x, 2.dp.toPx())
                lineTo(x, middle - radius)
                quadraticTo(x, middle, x + radius, middle)
                lineTo(size.width - 5.dp.toPx(), middle)
            },
            color = color,
            style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

/** An accent circle filled like a pie for the share of tasks that are done, as on the desktop sidebar. */
@Composable
private fun ProgressPie(fraction: Float, modifier: Modifier = Modifier) {
    val fill = MaterialTheme.colorScheme.primary
    Canvas(modifier = modifier) {
        val stroke = Stroke(width = 2.dp.toPx())
        val inset = stroke.width / 2
        drawArc(
            color = fill,
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - stroke.width, size.height - stroke.width),
            style = stroke,
        )
        if (fraction > 0f) {
            drawArc(
                color = fill,
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = true,
            )
        }
    }
}

@Composable
private fun ConnectionState(connected: Boolean, connectedColor: Color, grey: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(if (connected) connectedColor else grey, CircleShape),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(if (connected) R.string.home_connected else R.string.home_disconnected),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
            color = grey,
        )
    }
}
