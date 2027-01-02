package com.clawchat.android.feature.planner

import com.clawchat.android.core.ui.ClawAnimatedRows
import com.clawchat.android.core.ui.ClawCheckbox
import com.clawchat.android.core.ui.ClawSnackbarHost
import com.clawchat.android.core.ui.ClawMobileLayout
import com.clawchat.android.core.ui.plusContent
import com.clawchat.android.core.ui.ClawPullToRefresh
import com.clawchat.android.core.ui.ClawTopBar
import android.os.Build
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clawchat.android.core.data.model.TaskStatus
import com.clawchat.android.core.data.model.Todo
import com.clawchat.android.core.data.model.TodoCreate
import com.clawchat.android.core.ui.RegisterPrimaryAction
import com.clawchat.android.core.ui.ClawEmptyState
import com.clawchat.android.core.ui.ClawListItemSurface
import com.clawchat.android.core.ui.ClawListSection
import com.clawchat.android.core.ui.ClawSectionCard
import com.clawchat.android.core.ui.ClawSectionHeader
import com.clawchat.android.core.ui.ClawStatusChip
import com.clawchat.android.core.ui.ClawTone
import com.clawchat.android.core.ui.SwipeToDismissCard
import com.clawchat.android.core.ui.TaskCreateSheet
import com.clawchat.android.core.ui.localizedErrorMessage
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.text.style.TextOverflow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeekScreen(
    viewModel: WeekViewModel = hiltViewModel(),
    onOpenTask: (String) -> Unit = {},
    /** Off inside the planner, whose page switcher sits in the title's place. */
    showTitle: Boolean = true,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val locale = LocalLocale.current.platformLocale
    val currentWeek = remember(locale) {
        weekRange(LocalDate.now(), WeekFields.of(locale).firstDayOfWeek)
    }
    var showCreateSheet by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(currentWeek) {
        viewModel.show(currentWeek)
    }

    val deletedMessage = stringResource(R.string.week_deleted)
    val undoLabel = stringResource(R.string.week_undo)
    LaunchedEffect(state.pendingDeletion?.token) {
        val pending = state.pendingDeletion ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = deletedMessage,
            actionLabel = undoLabel,
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) viewModel.undoDelete(pending.token)
    }

    // A completed task leaves this list, so the way back is offered here.
    val completedMessage = stringResource(R.string.week_completed)
    LaunchedEffect(state.completion?.token) {
        val completion = state.completion ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = completedMessage,
            actionLabel = undoLabel,
            withDismissAction = true,
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoComplete(completion.token)
        } else {
            viewModel.forgetCompletion(completion.token)
        }
    }

    RegisterPrimaryAction("week", stringResource(R.string.week_cd_capture_task)) { showCreateSheet = true }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { ClawSnackbarHost(snackbarHostState) },
        topBar = {
            ClawTopBar(
                navigationIcon = { com.clawchat.android.core.ui.ClawMenuButton() },
                title = {
                    if (showTitle) Text(
                        text = stringResource(R.string.week_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
            )
        },
    ) { padding ->
        ClawPullToRefresh(
            isRefreshing = state.isLoading &&
                (state.overdue.isNotEmpty() || state.tasksByDate.isNotEmpty()),
            onRefresh = viewModel::refresh,
            topInset = padding.calculateTopPadding(),
        ) {
            WeekContent(
                state = state,
                locale = locale,
                onToggle = viewModel::toggleComplete,
                onDelete = viewModel::deleteTask,
                onOpenTask = onOpenTask,
                onCreate = { showCreateSheet = true },
                padding = padding,
            )
        }
    }

    if (showCreateSheet) {
        TaskCreateSheet(
            onDismiss = { showCreateSheet = false },
            initialDueDate = LocalDate.now().toString(),
            onCreate = { input: TodoCreate ->
                viewModel.createTask(input)
                showCreateSheet = false
            },
        )
    }
}

@Composable
internal fun WeekContent(
    state: WeekUiState,
    locale: java.util.Locale,
    onToggle: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpenTask: (String) -> Unit,
    onCreate: () -> Unit,
    padding: PaddingValues = PaddingValues(),
) {
    val range = state.range
    val taskCount = state.overdue.size + state.tasksByDate.values.sumOf(List<Todo>::size)
    val rangeFormatter = remember(locale) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale)
    }
    val dayFormatter = remember(locale) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMdEEE"), locale)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = padding.plusContent(bottom = ClawMobileLayout.TabBarClearance),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.isOffline) {
            item {
                ClawStatusChip(
                    text = stringResource(R.string.week_offline_cached),
                    tone = ClawTone.Error,
                )
            }
        }

        state.error?.let { message ->
            item {
                ClawStatusChip(text = localizedErrorMessage(message), tone = ClawTone.Error)
            }
        }

        range?.let {
            item(key = "range") {
                ClawSectionCard(Modifier.animateItem()) {
                    Text(
                        text = "${it.start.format(rangeFormatter)} – ${it.endInclusive.format(rangeFormatter)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = pluralStringResource(R.plurals.week_active_tasks, taskCount, taskCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.spans.isNotEmpty()) {
                        WeekTimeline(
                            range = it,
                            spans = state.spans,
                            today = LocalDate.now(),
                            locale = locale,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                }
            }
        }

        if (state.overdue.isNotEmpty()) {
            item(key = "overdue") {
                WeekTaskSection(
                    modifier = Modifier.animateItem(),
                    title = stringResource(R.string.week_overdue_title),
                    subtitle = stringResource(R.string.week_overdue_subtitle),
                    tasks = state.overdue,
                    tone = ClawTone.Error,
                    onToggle = onToggle,
                    onDelete = onDelete,
                    onOpen = onOpenTask,
                )
            }
        }

        state.tasksByDate.toSortedMap().forEach { (date, tasks) ->
            item(key = date.toString()) {
                WeekTaskSection(
                    modifier = Modifier.animateItem(),
                    title = date.format(dayFormatter),
                    tasks = tasks,
                    onToggle = onToggle,
                    onDelete = onDelete,
                    onOpen = onOpenTask,
                )
            }
        }

        if (state.isLoading && taskCount == 0) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.week_loading),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (!state.isLoading && state.error == null && taskCount == 0) {
            item {
                ClawEmptyState(
                    title = stringResource(R.string.week_empty_title),
                    description = stringResource(R.string.week_empty_description),
                    actionLabel = stringResource(R.string.week_empty_action),
                    onActionClick = onCreate,
                )
            }
        }
    }
}

@Composable
private fun WeekTaskSection(
    title: String,
    tasks: List<Todo>,
    subtitle: String? = null,
    tone: ClawTone = ClawTone.Default,
    onToggle: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    ClawListSection(
        modifier = modifier,
        tone = tone,
        header = { ClawSectionHeader(title = title, subtitle = subtitle, count = tasks.size) },
    ) {
        ClawAnimatedRows(tasks, key = { it.id }) { task ->
            SwipeToDismissCard(
                onDelete = { onDelete(task.id) },
                onToggleComplete = { onToggle(task.id) },
            ) {
                WeekTaskRow(task = task, onToggle = { onToggle(task.id) }, onOpen = { onOpen(task.id) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeekTaskRow(task: Todo, onToggle: () -> Unit, onOpen: () -> Unit) {
    val view = LocalView.current
    val checkboxDescription = stringResource(R.string.week_mark_complete, task.title)

    ClawListItemSurface(onClick = onOpen) {
        // Centred like the task list rows (#133): top-aligned, the title sat
        // above the checkbox with an empty strip under it.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ClawCheckbox(
                checked = false,
                modifier = Modifier.semantics { contentDescription = checkboxDescription },
                onCheckedChange = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    } else {
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                    onToggle()
                },
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (task.status == TaskStatus.IN_PROGRESS || task.isRecurring) FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (task.status == TaskStatus.IN_PROGRESS) {
                        ClawStatusChip(
                            text = stringResource(R.string.week_status_in_progress),
                            tone = ClawTone.Primary,
                        )
                    }
                    if (task.isRecurring) {
                        ClawStatusChip(
                            text = stringResource(R.string.week_recurring),
                            tone = ClawTone.Success,
                        )
                    }
                }
            }
        }
    }
}
