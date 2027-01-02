package com.clawchat.android.feature.today

import com.clawchat.android.core.ui.ClawDueChip
import com.clawchat.android.core.ui.ClawAnimatedRows
import com.clawchat.android.core.ui.ClawCheckbox
import com.clawchat.android.core.ui.animateCompletionAlpha
import com.clawchat.android.core.ui.ClawSnackbarHost
import com.clawchat.android.core.ui.ClawMobileLayout
import com.clawchat.android.core.ui.plusContent
import com.clawchat.android.core.ui.ClawPullToRefresh
import com.clawchat.android.core.ui.ClawTopBar
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import com.clawchat.android.core.ui.ClawSectionCard
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.stateDescription
import com.clawchat.android.core.ui.ClawExpand
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clawchat.android.core.data.model.BriefingResponse
import com.clawchat.android.core.data.model.Event
import com.clawchat.android.core.data.model.TaskStatus
import com.clawchat.android.core.data.model.Todo
import com.clawchat.android.core.data.model.TodaySuggestion
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import com.clawchat.android.core.ui.RegisterPrimaryAction
import com.clawchat.android.core.ui.ClawIconTile
import com.clawchat.android.core.ui.ClawEmptyState
import com.clawchat.android.core.ui.ClawListSection
import com.clawchat.android.core.ui.ClawListItemSurface
import com.clawchat.android.core.ui.ClawSectionHeader
import com.clawchat.android.core.ui.ClawStatusChip
import com.clawchat.android.core.ui.ClawTone
import com.clawchat.android.core.ui.SwipeToDismissCard
import com.clawchat.android.core.ui.TaskCreateSheet
import com.clawchat.android.core.ui.icons.ClawIcons
import com.clawchat.android.core.ui.localizedErrorMessage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(
    viewModel: TodayViewModel = hiltViewModel(),
    showAgentFeatures: Boolean = true,
    onNavigateToReview: () -> Unit = {},
    onNavigateToRuns: () -> Unit = {},
    onNavigateToProgress: () -> Unit = {},
    onNavigateToSearch: () -> Unit = {},
    onOpenTask: (String) -> Unit = {},
    /** Off inside the planner, whose page switcher sits in the title's place. */
    showTitle: Boolean = true,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showQuickAdd by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val deletedMessage = stringResource(R.string.today_deleted)
    val undoLabel = stringResource(R.string.today_undo)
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

    TodayContent(
        showTitle = showTitle,
        onNavigateToProgress = onNavigateToProgress,
        state = state,
        showAgentFeatures = showAgentFeatures,
        snackbarHostState = snackbarHostState,
        onNavigateToReview = onNavigateToReview,
        onNavigateToRuns = onNavigateToRuns,
        onNavigateToSearch = onNavigateToSearch,
        onOpenTask = onOpenTask,
        onRefresh = viewModel::refresh,
        onToggle = viewModel::toggleComplete,
        onDelete = viewModel::deleteTask,
        onSetDueToday = viewModel::setDueToday,
        onQuickAdd = { showQuickAdd = true },
        onAnswerSuggestion = viewModel::answerSuggestion,
    )

    if (showQuickAdd) {
        TaskCreateSheet(
            onDismiss = { showQuickAdd = false },
            initialDueDate = java.time.LocalDate.now().toString(),
            onCreate = { data ->
                viewModel.createTask(data)
                showQuickAdd = false
            },
        )
    }
}

/**
 * Today's screen for a given state; [TodayScreen] wires it to the ViewModel.
 * Three blocks (overdue, today, events) under one folded line for agent work.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TodayContent(
    state: TodayUiState,
    showAgentFeatures: Boolean,
    snackbarHostState: SnackbarHostState,
    onNavigateToReview: () -> Unit,
    onNavigateToRuns: () -> Unit,
    onNavigateToSearch: () -> Unit,
    onOpenTask: (String) -> Unit,
    onRefresh: () -> Unit,
    onToggle: (String) -> Unit,
    onDelete: (String) -> Unit,
    onSetDueToday: (String) -> Unit,
    onQuickAdd: () -> Unit,
    agentLineOpen: Boolean = false,
    onNavigateToProgress: () -> Unit = {},
    showTitle: Boolean = true,
    onAnswerSuggestion: (id: String, answer: String) -> Unit = { _, _ -> },
) {
    val hasContent = state.overdueTodos.isNotEmpty() ||
        state.todayTodos.isNotEmpty() ||
        state.todayEvents.isNotEmpty()

    RegisterPrimaryAction("today", stringResource(R.string.today_cd_capture_task), onQuickAdd)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { ClawSnackbarHost(snackbarHostState) },
        topBar = {
            ClawTopBar(
                navigationIcon = { com.clawchat.android.core.ui.ClawMenuButton() },
                title = {
                    if (showTitle) Text(
                        text = stringResource(R.string.today_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                actions = {
                    IconButton(onClick = onNavigateToSearch) {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = stringResource(R.string.today_cd_search),
                        )
                    }
                },
            )
        },
    ) { padding ->
        ClawPullToRefresh(
            isRefreshing = state.isRefreshing,
            onRefresh = onRefresh,
            topInset = padding.calculateTopPadding(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = padding.plusContent(bottom = ClawMobileLayout.TabBarClearance),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.isOffline) {
                    item {
                        ClawStatusChip(
                            text = stringResource(R.string.today_offline_cached),
                            tone = ClawTone.Error,
                        )
                    }
                }
                state.error?.let { error ->
                    item {
                        ClawStatusChip(text = localizedErrorMessage(error), tone = ClawTone.Error)
                    }
                }

                val needsYou = state.waitingCount + state.reviewCount + state.retryCount
                if (showAgentFeatures && needsYou > 0) {
                    item(key = "needs-you") {
                        NeedsYouCard(
                            state.waitingCount,
                            state.reviewCount,
                            state.retryCount,
                            onNavigateToProgress,
                            Modifier.animateItem(),
                        )
                    }
                }

                if (showAgentFeatures) {
                    item(key = "agent-line") {
                        AgentLine(
                            modifier = Modifier.animateItem(),
                            runCount = state.runCount,
                            briefing = state.briefing,
                            suggestions = state.suggestions,
                            onAnswerSuggestion = onAnswerSuggestion,
                            initiallyOpen = agentLineOpen,
                            onNavigateToReview = onNavigateToReview,
                            onNavigateToRuns = onNavigateToRuns,
                        )
                    }
                }

                if (state.overdueTodos.isNotEmpty()) {
                    item(key = "overdue") {
                        TodoSectionCard(
                            modifier = Modifier.animateItem(),
                            title = stringResource(R.string.today_overdue_title),
                            todos = state.overdueTodos,
                            tone = ClawTone.Error,
                            onToggle = onToggle,
                            onDelete = onDelete,
                            onSetDueToday = onSetDueToday,
                            onOpen = onOpenTask,
                        )
                    }
                }

                if (state.todayTodos.isNotEmpty()) {
                    item(key = "today") {
                        TodoSectionCard(
                            modifier = Modifier.animateItem(),
                            title = stringResource(R.string.today_focus_title),
                            todos = state.todayTodos,
                            tone = ClawTone.Primary,
                            onToggle = onToggle,
                            onDelete = onDelete,
                            onSetDueToday = onSetDueToday,
                            onOpen = onOpenTask,
                        )
                    }
                }

                if (state.todayEvents.isNotEmpty()) {
                    item(key = "events") {
                        EventSectionCard(events = state.todayEvents, modifier = Modifier.animateItem())
                    }
                }

                if (!hasContent && !state.isRefreshing) {
                    item {
                        ClawEmptyState(
                            title = stringResource(R.string.today_empty_title),
                            description = stringResource(
                                if (showAgentFeatures) {
                                    R.string.today_empty_description
                                } else {
                                    R.string.today_empty_description_local
                                },
                            ),
                            icon = {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            actionLabel = stringResource(R.string.today_empty_action),
                            onActionClick = { onQuickAdd() },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Suggestions, agent work and the briefing as one line, "제안 3 · 실행 1".
 * Tapping it opens the suggestions (one button each, swipe to dismiss), the
 * briefing, and the ways into the review queue and the runs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentLine(
    modifier: Modifier = Modifier,
    runCount: Int,
    briefing: BriefingResponse?,
    suggestions: List<TodaySuggestion>,
    onAnswerSuggestion: (id: String, answer: String) -> Unit,
    initiallyOpen: Boolean,
    onNavigateToReview: () -> Unit,
    onNavigateToRuns: () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(initiallyOpen) }
    val openState = stringResource(if (open) R.string.today_agent_line_open else R.string.today_agent_line_closed)
    ClawSectionCard(
        modifier = modifier.semantics { stateDescription = openState },
        // Open, only its heading folds it: a near miss on "Add" must not.
        onClick = if (open) null else { { open = true } },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (open) Modifier.clickable { open = false } else Modifier),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val suggestionCount = suggestions.size + (briefing?.suggestions?.size ?: 0)
            val agents = stringResource(R.string.today_agent_line, runCount)
            Text(
                if (suggestionCount > 0) {
                    stringResource(R.string.today_suggestion_count, suggestionCount) + " · " + agents
                } else {
                    agents
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(
                if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ClawExpand(visible = open) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                suggestions.forEach { suggestion ->
                    SuggestionRow(suggestion) { answer -> onAnswerSuggestion(suggestion.id, answer) }
                }
                briefing?.let { BriefingLines(it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onNavigateToReview) { Text(stringResource(R.string.today_review_queue)) }
                    TextButton(onClick = onNavigateToRuns) { Text(stringResource(R.string.today_agent_runs)) }
                }
            }
        }
    }
}

/** What only the user can move on: agents' questions and results, one tap from the list that answers them. */
@Composable
private fun NeedsYouCard(
    waitingCount: Int,
    reviewCount: Int,
    retryCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val parts = listOfNotNull(
        waitingCount.takeIf { it > 0 }?.let { stringResource(R.string.today_needs_answer, it) },
        reviewCount.takeIf { it > 0 }?.let { stringResource(R.string.today_needs_review, it) },
        retryCount.takeIf { it > 0 }?.let { stringResource(R.string.today_needs_decision, it) },
    )
    ClawSectionCard(modifier = modifier, tone = ClawTone.Warning, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.today_needs_you, waitingCount + reviewCount + retryCount),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    parts.joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One suggestion: "추가" until added, then "되돌리기". Swiping it away dismisses it. */
@Composable
private fun SuggestionRow(suggestion: TodaySuggestion, onAnswer: (String) -> Unit) {
    if (suggestion.isAdded) {
        SuggestionContent(suggestion) {
            TextButton(onClick = { onAnswer(SUGGESTION_UNDO) }) {
                Text(stringResource(R.string.today_suggestion_undo))
            }
        }
        return
    }
    val dismissLabel = stringResource(R.string.today_suggestion_dismiss)
    Box(
        Modifier.semantics {
            customActions = listOf(CustomAccessibilityAction(dismissLabel) { onAnswer(SUGGESTION_DISMISS); true })
        },
    ) {
        SwipeToDismissCard(onDelete = { onAnswer(SUGGESTION_DISMISS) }) {
            SuggestionContent(suggestion) {
                TextButton(onClick = { onAnswer(SUGGESTION_ACCEPT) }) {
                    Text(stringResource(R.string.today_suggestion_add))
                }
            }
        }
    }
}

@Composable
private fun SuggestionContent(suggestion: TodaySuggestion, action: @Composable () -> Unit) {
    ClawListItemSurface {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    suggestionTitle(suggestion),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    suggestionReason(suggestion),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            action()
        }    }
}

@Composable
private fun suggestionTitle(suggestion: TodaySuggestion): String {
    val start = suggestion.blockStart?.let(::parseInstant)
    val end = suggestion.blockEnd?.let(::parseInstant)
    if (suggestion.kind == "time_block" && start != null && end != null) {
        val locale = LocalLocale.current.platformLocale
        val zone = ZoneId.systemDefault()
        val day = DateTimeFormatter.ofPattern("EEE", locale).format(start.atZone(zone))
        val clock = DateTimeFormatter.ofPattern("HH:mm", locale)
        val window = "$day ${clock.format(start.atZone(zone))}–${clock.format(end.atZone(zone))}"
        return stringResource(R.string.today_suggestion_time_block, window, suggestion.title)
    }
    return suggestion.title
}

@Composable
private fun suggestionReason(suggestion: TodaySuggestion): String {
    val event = shortDay(suggestion.eventStart)
    val due = shortDay(suggestion.dueAt)
    val reason = when (suggestion.kind) {
        "prepare_exam" -> stringResource(R.string.today_suggestion_reason_exam, event)
        "submit" -> stringResource(R.string.today_suggestion_reason_due, due)
        "prepare_talk" -> stringResource(R.string.today_suggestion_reason_talk, event)
        "prepare_meeting" -> stringResource(R.string.today_suggestion_reason_meeting, event)
        "meeting_notes" -> stringResource(R.string.today_suggestion_reason_notes, suggestion.eventTitle.orEmpty())
        "link_project" -> stringResource(R.string.today_suggestion_reason_repeating)
        "time_block" -> stringResource(R.string.today_suggestion_reason_free, due)
        else -> ""
    }
    return if (suggestion.isAdded && suggestion.autoAdded) {
        reason + " · " + stringResource(R.string.today_suggestion_auto_added)
    } else {
        reason
    }
}

@Composable
private fun shortDay(raw: String?): String {
    val instant = raw?.let(::parseInstant) ?: return ""
    val locale = LocalLocale.current.platformLocale
    return DateTimeFormatter.ofPattern("M/d", locale).format(instant.atZone(ZoneId.systemDefault()))
}

private fun parseInstant(raw: String): java.time.Instant? =
    runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()

/** The day's briefing, in plain lines under the agent line. */
@Composable
private fun BriefingLines(briefing: BriefingResponse) {
    val summary = briefing.summary.ifBlank { briefing.loadMessage }
    if (summary.isNotBlank()) {
        Text(summary, style = MaterialTheme.typography.bodyMedium)
    }
    if (briefing.loadAssessment.isNotBlank()) {
        ClawStatusChip(
            text = loadAssessmentLabel(briefing.loadAssessment),
            tone = loadTone(briefing.loadAssessment),
        )
    }
    briefing.highlights.take(3).forEach { highlight ->
        Text(
            "· $highlight",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    briefing.suggestions.forEach { suggestion ->
        Text(
            stringResource(R.string.today_suggestion_line, suggestionActionLabel(suggestion.action), suggestion.title),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TodoSectionCard(
    title: String,
    todos: List<Todo>,
    tone: ClawTone,
    onToggle: (String) -> Unit,
    onDelete: (String) -> Unit,
    onSetDueToday: (String) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    ClawListSection(
        modifier = modifier,
        tone = tone,
        header = {
            ClawSectionHeader(
                title = title,
                count = todos.size,
            )
        },
    ) {
        ClawAnimatedRows(todos, key = { it.id }) { todo ->
            SwipeableTodoCard(
                todo = todo,
                onToggle = { onToggle(todo.id) },
                onDelete = { onDelete(todo.id) },
                onSetDueToday = { onSetDueToday(todo.id) },
                onOpen = { onOpen(todo.id) },
            )
        }
    }
}

@Composable
private fun SwipeableTodoCard(
    todo: Todo,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onSetDueToday: () -> Unit,
    onOpen: () -> Unit,
) {
    SwipeToDismissCard(onDelete = onDelete, onSetDueToday = onSetDueToday) {
        TodoRow(todo = todo, onToggle = onToggle, onOpen = onOpen)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TodoRow(
    todo: Todo,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    val isCompleted = todo.status == TaskStatus.COMPLETED
    val rowAlpha by animateCompletionAlpha(isCompleted)
    val view = LocalView.current
    val checkboxDescription = stringResource(
        if (isCompleted) R.string.today_task_mark_incomplete else R.string.today_task_mark_complete,
        todo.title,
    )

    ClawListItemSurface(onClick = onOpen) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = rowAlpha },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ClawCheckbox(
                checked = isCompleted,
                modifier = Modifier.semantics {
                    contentDescription = checkboxDescription
                },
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
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = todo.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    textDecoration = if (isCompleted) TextDecoration.LineThrough else null,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (todo.status == TaskStatus.CANCELLED) {
                        ClawStatusChip(
                            text = stringResource(R.string.today_status_cancelled),
                            tone = ClawTone.Default,
                        )
                    }
                    todo.dueDate?.let {
                        // The card around a late task already says it is late.
                        ClawDueChip(it, completed = isCompleted, dateWhenOverdue = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun EventSectionCard(events: List<Event>, modifier: Modifier = Modifier) {
    ClawListSection(
        modifier = modifier,
        header = {
            ClawSectionHeader(
                title = stringResource(R.string.today_calendar_title),
                count = events.size,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            events.forEach { event ->
                EventRow(event = event)
            }
        }
    }
}

@Composable
private fun EventRow(event: Event) {
    ClawListItemSurface {
        Row(
            modifier = Modifier
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClawIconTile(icon = ClawIcons.Today)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = event.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = localizedEventTimeLabel(event),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            event.reminderMinutes?.let { minutes ->
                ClawStatusChip(
                    text = reminderLabel(minutes),
                    tone = ClawTone.Primary,
                )
            }
        }
    }
}

@Composable
private fun reminderLabel(minutes: Int): String = when {
    minutes >= 1440 && minutes % 1440 == 0 -> {
        val days = minutes / 1440
        pluralStringResource(R.plurals.today_reminder_days_before, days, days)
    }
    minutes >= 60 && minutes % 60 == 0 -> {
        val hours = minutes / 60
        pluralStringResource(R.plurals.today_reminder_hours_before, hours, hours)
    }
    else -> pluralStringResource(R.plurals.today_reminder_minutes_before, minutes, minutes)
}

@Composable
private fun loadAssessmentLabel(loadAssessment: String): String = when (loadAssessment.lowercase()) {
    "light" -> stringResource(R.string.today_load_light)
    "moderate" -> stringResource(R.string.today_load_moderate)
    "heavy" -> stringResource(R.string.today_load_heavy)
    else -> loadAssessment
}

@Composable
private fun suggestionActionLabel(action: String): String = when (action.lowercase()) {
    "start_with" -> stringResource(R.string.today_suggestion_start_with)
    "move_to_tomorrow" -> stringResource(R.string.today_suggestion_move_to_tomorrow)
    "reschedule" -> stringResource(R.string.today_suggestion_reschedule)
    "archive" -> stringResource(R.string.today_suggestion_archive)
    "break_down" -> stringResource(R.string.today_suggestion_break_down)
    "prioritize" -> stringResource(R.string.today_suggestion_prioritize)
    else -> action.replace('_', ' ')
}

@Composable
private fun localizedEventTimeLabel(event: Event): String {
    if (event.isAllDay) return stringResource(R.string.today_event_all_day)
    val locale = LocalLocale.current.platformLocale
    return remember(event.startTime, locale) {
        val time = runCatching {
            OffsetDateTime.parse(event.startTime)
                .atZoneSameInstant(ZoneId.systemDefault())
                .toLocalTime()
        }.recoverCatching {
            LocalDateTime.parse(event.startTime).toLocalTime()
        }.getOrNull()
        time?.format(
            DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale),
        ) ?: event.startTime
    }
}

private fun loadTone(loadAssessment: String): ClawTone = when (loadAssessment) {
    "heavy" -> ClawTone.Error
    "light" -> ClawTone.Success
    else -> ClawTone.Warning
}
