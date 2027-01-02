package com.clawchat.android.feature.runs

import androidx.compose.material3.OutlinedTextFieldDefaults
import com.clawchat.android.core.ui.ClawGroupTitle
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.clawchat.android.core.data.model.AgentRun
import com.clawchat.android.core.data.model.AgentRunStatus
import com.clawchat.android.core.data.model.CliSession
import com.clawchat.android.core.data.model.agentName
import com.clawchat.android.core.data.model.stage
import com.clawchat.android.core.ui.ClawIconTile
import com.clawchat.android.core.ui.ClawListItemSurface
import com.clawchat.android.core.ui.ClawNewsDot
import com.clawchat.android.core.ui.ClawStatusChip
import com.clawchat.android.core.ui.ClawTone
import com.clawchat.android.core.ui.ClawTopBar
import com.clawchat.android.core.ui.describeRes
import com.clawchat.android.core.ui.icons.ClawIcons
import com.clawchat.android.core.ui.localizedErrorMessage
import com.clawchat.android.core.ui.plusContent
import com.clawchat.android.core.ui.theme.clawSemanticColors
import kotlinx.coroutines.delay
import java.time.Instant

/**
 * Everything agents are doing for the user in one place: what waits for them,
 * what is running, what came before, and which computers are on.
 */
@Composable
fun SessionsScreen(
    onClose: () -> Unit,
    onOpenRun: (String) -> Unit,
    onOpenReview: (String) -> Unit,
    onOpenComputer: (String) -> Unit,
    viewModel: SessionsViewModel = hiltViewModel(),
    cliViewModel: CliSessionsViewModel = hiltViewModel(),
    newViewModel: NewSessionViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val cli by cliViewModel.state.collectAsStateWithLifecycle()
    val new by newViewModel.state.collectAsStateWithLifecycle()
    val refresh = {
        viewModel.refresh()
        cliViewModel.refresh()
    }

    val pollInterval by rememberUpdatedState(
        if (state.hasExecutingRuns) CLI_SESSIONS_ACTIVE_POLL_MS else cli.pollIntervalMillis,
    )
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                refresh()
                delay(pollInterval)
            }
        }
    }

    LaunchedEffect(new.started) {
        val started = new.started ?: return@LaunchedEffect
        newViewModel.consumeStarted()
        refresh()
        when (started) {
            is StartedSession.Run -> onOpenRun(started.id)
            is StartedSession.Cli -> started.session?.let(cliViewModel::select)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            SessionsTopBar(onClose = onClose, onRefresh = refresh)
        },
    ) { padding ->
        SessionsContent(
            state = state,
            cli = cli,
            padding = padding,
            onOpenRun = { run ->
                if (run.status == AgentRunStatus.WAITING_REVIEW) onOpenReview(run.id) else onOpenRun(run.id)
            },
            onOpenSession = cliViewModel::select,
            onOpenComputer = onOpenComputer,
            onRefresh = refresh,
            onNewSession = (newViewModel::open).takeIf { new.supported },
        )
    }
    CliSessionSheet(cli, cliViewModel)
    NewSessionSheet(new, newViewModel)
}

@Composable
internal fun SessionsTopBar(onClose: () -> Unit, onRefresh: () -> Unit) {
    ClawTopBar(
        title = {
            Text(
                stringResource(R.string.sessions_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        },
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(ClawIcons.Close, contentDescription = stringResource(R.string.runs_close))
            }
        },
        actions = {
            IconButton(onClick = onRefresh) {
                Icon(ClawIcons.Refresh, contentDescription = stringResource(R.string.runs_refresh_action))
            }
        },
    )
}

@Composable
internal fun SessionsContent(
    state: SessionsUiState,
    cli: CliSessionsState,
    onOpenRun: (AgentRun) -> Unit,
    onOpenSession: (CliSession) -> Unit,
    onOpenComputer: (String) -> Unit,
    onRefresh: () -> Unit,
    padding: PaddingValues = PaddingValues(),
    now: Instant = Instant.now(),
    onNewSession: (() -> Unit)? = null,
) {
    var search by rememberSaveable { mutableStateOf("") }
    var showAllEarlier by rememberSaveable { mutableStateOf(false) }
    val rows = remember(state.runs, cli.listing, search) {
        sessionRows(state.runs, cli.listing?.sessions.orEmpty(), search).groupBy(SessionRow::group)
    }
    val computers = remember(state.hosts, state.sources) { computerRows(state.hosts, state.sources) }
    val earlier = rows[SessionGroup.EARLIER].orEmpty()
    // A search is a question about all of them.
    val shownEarlier = if (showAllEarlier || search.isNotBlank()) earlier else earlier.take(EARLIER_ROWS)
    val loading = state.isLoading || (cli.loading && cli.listing == null)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = padding.plusContent(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "search") {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.cli_sessions_search)) },
                leadingIcon = { Icon(ClawIcons.Search, contentDescription = null) },
                singleLine = true,
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
            )
        }
        if (onNewSession != null && search.isBlank()) {
            item(key = "new") { NewSessionItem(onNewSession) }
        }
        if (loading) item(key = "loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        state.runsError?.let { error ->
            item(key = "runs_error") { ClawStatusChip(localizedErrorMessage(error), tone = ClawTone.Error) }
        }
        if (cli.listError) {
            item(key = "cli_error") {
                ClawStatusChip(stringResource(R.string.sessions_cli_error), tone = ClawTone.Warning)
            }
        }

        sessionGroup(R.string.sessions_your_turn, rows[SessionGroup.YOUR_TURN].orEmpty(), now, onOpenRun, onOpenSession)
        sessionGroup(R.string.sessions_running, rows[SessionGroup.RUNNING].orEmpty(), now, onOpenRun, onOpenSession)
        sessionGroup(R.string.sessions_earlier, shownEarlier, now, onOpenRun, onOpenSession)
        if (shownEarlier.size < earlier.size) {
            item(key = "earlier_more") {
                TextButton(onClick = { showAllEarlier = true }) {
                    Text(stringResource(R.string.sessions_show_all, earlier.size))
                }
            }
        }
        if (rows.isEmpty() && !loading && state.runsError == null && !cli.listError) {
            item(key = "empty") {
                Note(
                    stringResource(
                        if (search.isBlank()) R.string.sessions_empty else R.string.sessions_empty_search,
                    ),
                )
            }
        }
        items(
            cli.listing?.providers.orEmpty().filter { !it.connected },
            key = { "provider:${it.provider}" },
        ) { provider ->
            Note(stringResource(R.string.cli_sessions_disconnected, agentName(provider.provider) ?: provider.provider))
        }

        if (!state.isLoading) {
            item(key = "computers") { GroupTitle(stringResource(R.string.sessions_computers)) }
            state.hostsError?.let { error ->
                item(key = "hosts_error") { ClawStatusChip(localizedErrorMessage(error), tone = ClawTone.Error) }
            }
            items(computers, key = { "computer:${it.id}" }) { computer ->
                ComputerItem(computer, now, onClick = { onOpenComputer(computer.id) })
            }
            if (computers.none { !it.isServer } && state.hostsError == null) {
                item(key = "computers_hint") { Note(stringResource(R.string.sessions_computers_hint)) }
            }
            state.hostsCheckedAt?.let { checked ->
                item(key = "computers_checked") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Note(stringResource(R.string.sessions_checked, relativeTime(checked, now)))
                        TextButton(onClick = onRefresh) { Text(stringResource(R.string.sessions_check_again)) }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.sessionGroup(
    title: Int,
    rows: List<SessionRow>,
    now: Instant,
    onOpenRun: (AgentRun) -> Unit,
    onOpenSession: (CliSession) -> Unit,
) {
    if (rows.isEmpty()) return
    item(key = "group:$title") { GroupTitle(stringResource(title)) }
    items(rows, key = SessionRow::key) { row ->
        Box(Modifier.animateItem()) {
            SessionItem(row, now) {
                when (row) {
                    is SessionRow.Run -> onOpenRun(row.run)
                    is SessionRow.Cli -> onOpenSession(row.session)
                }
            }
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    ClawGroupTitle(text, Modifier.padding(start = 16.dp, top = 18.dp, bottom = 2.dp))
}

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = 16.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SessionItem(row: SessionRow, now: Instant, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val yourTurn = row.group == SessionGroup.YOUR_TURN
    val title: String
    val status: String
    val details: List<String?>
    when (row) {
        is SessionRow.Run -> {
            title = row.run.localizedDisplayTitle()
            status = stringResource(
                if (row.run.status == AgentRunStatus.WAITING_REVIEW) R.string.sessions_review_needed
                else row.run.stage.describeRes(),
            )
            // "worker" is how the work got there, not an agent; the computer's name says it.
            details = listOf(agentName(row.run.provider.takeUnless { it == "worker" }), row.run.hostLabel)
        }
        is SessionRow.Cli -> {
            title = row.session.title
            status = stringResource(
                if (yourTurn) com.clawchat.android.core.R.string.task_stage_needs_input
                else cliStatusLabel(row.session.status),
            )
            details = listOf(agentName(row.session.provider), row.session.cwd.trimEnd('/').substringAfterLast('/'))
        }
    }
    val failed = row is SessionRow.Run && row.run.status == AgentRunStatus.FAILED ||
        row is SessionRow.Cli && row.session.status == "failed"
    val statusColor = when {
        failed -> scheme.error
        yourTurn && row is SessionRow.Run && row.run.status == AgentRunStatus.WAITING_REVIEW -> scheme.primary
        yourTurn -> scheme.tertiary
        else -> scheme.onSurfaceVariant
    }
    PageRow(
        title = title,
        status = status,
        statusColor = statusColor,
        details = listOf(row.at?.let { relativeTime(it, now) }) + details,
        emphasized = yourTurn,
        onClick = onClick,
        leading = if (yourTurn) {
            {
                Box(contentAlignment = Alignment.TopEnd) {
                    ClawIconTile(ClawIcons.Terminal)
                    ClawNewsDot(Modifier.offset(x = 3.dp, y = (-3).dp))
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun NewSessionItem(onClick: () -> Unit) {
    ClawListItemSurface(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ClawIcons.Add, contentDescription = null, modifier = Modifier.size(24.dp))
            Text(
                stringResource(R.string.new_session_title),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun ComputerItem(computer: ComputerRow, now: Instant, onClick: () -> Unit) {
    val on = computer.state == ComputerState.ON
    PageRow(
        title = computer.label,
        status = when (computer.state) {
            ComputerState.ON -> stringResource(R.string.sessions_computer_on)
            ComputerState.OFF -> stringResource(R.string.sessions_computer_off)
            ComputerState.UNKNOWN -> null
        },
        statusColor = MaterialTheme.colorScheme.onSurfaceVariant,
        details = listOf(
            if (computer.isServer) stringResource(R.string.sessions_computer_server) else null,
            computer.lastSeen?.takeIf { !on }?.let { stringResource(R.string.sessions_last_seen, relativeTime(it, now)) },
            computer.sharedFolders.takeIf { it > 0 }?.let {
                pluralStringResource(R.plurals.sessions_shared_folders, it, it)
            },
        ),
        // Only a shared folder gives the computer something to open.
        onClick = onClick.takeIf { computer.sharedFolders > 0 },
        leading = {
            Box(contentAlignment = Alignment.BottomEnd) {
                Icon(
                    ClawIcons.Computer,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val dot = Modifier.offset(x = 2.dp, y = 1.dp).size(9.dp)
                when (computer.state) {
                    ComputerState.ON -> Box(dot.background(clawSemanticColors().connected, CircleShape))
                    ComputerState.OFF -> Box(
                        dot.background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
                            .border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
                    )
                    ComputerState.UNKNOWN -> Unit
                }
            }
        },
    )
}

@Composable
private fun PageRow(
    title: String,
    status: String?,
    statusColor: Color,
    details: List<String?>,
    onClick: (() -> Unit)?,
    emphasized: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    ClawListItemSurface(onClick = onClick) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildAnnotatedString {
                        status?.let { withStyle(SpanStyle(color = statusColor)) { append(it) } }
                        details.filterNot(String?::isNullOrBlank).forEach {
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
            if (onClick != null) {
                Icon(
                    ClawIcons.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun relativeTime(at: Instant, now: Instant): String {
    // A server clock slightly ahead must not read "in 0 minutes".
    val millis = minOf(at, now).toEpochMilli()
    if (now.toEpochMilli() - millis < DateUtils.MINUTE_IN_MILLIS) return stringResource(R.string.sessions_just_now)
    return DateUtils.getRelativeTimeSpanString(millis, now.toEpochMilli(), DateUtils.MINUTE_IN_MILLIS).toString()
}

private const val EARLIER_ROWS = 8
