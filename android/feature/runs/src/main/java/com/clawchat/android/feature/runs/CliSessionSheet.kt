package com.clawchat.android.feature.runs

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** One CLI session: its recent output and the controls its provider allows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CliSessionSheet(state: CliSessionsState, viewModel: CliSessionsViewModel) {
    state.selected?.let { selected ->
        val session = state.detail?.session ?: state.listing?.sessions?.find { it.key == selected.key } ?: selected
        var message by remember(selected.key) { mutableStateOf("") }
        LaunchedEffect(state.accepted) { if (state.accepted) message = "" }
        ModalBottomSheet(onDismissRequest = { viewModel.select(null) }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(session.title, style = MaterialTheme.typography.titleLarge)
                if (state.detailLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (state.error) Text(stringResource(R.string.cli_sessions_error), color = MaterialTheme.colorScheme.error)
                if (state.accepted) Text(stringResource(R.string.cli_sessions_accepted))
                state.detail?.output?.takeIf { it.isNotBlank() }?.let { output ->
                    SelectionContainer { Text(output, style = MaterialTheme.typography.bodySmall) }
                }
                if (session.provider == "claude" && session.kind == "interactive") Text(stringResource(R.string.cli_sessions_foreground))
                if (session.canSend) {
                    OutlinedTextField(value = message, onValueChange = { message = it.take(10_000) },
                        modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.cli_sessions_message)) })
                    Button(enabled = !state.busy && message.isNotBlank(), onClick = { viewModel.act(session, "message", message.trim()) }) {
                        Text(stringResource(R.string.cli_sessions_send))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (session.canStop) OutlinedButton(enabled = !state.busy, onClick = { viewModel.act(session, "stop") }) { Text(stringResource(R.string.cli_sessions_stop)) }
                    if (session.canRestart) OutlinedButton(enabled = !state.busy, onClick = { viewModel.act(session, "restart") }) { Text(stringResource(R.string.cli_sessions_restart)) }
                    TextButton(onClick = { viewModel.select(session) }) { Text(stringResource(R.string.runs_refresh)) }
                }
                session.resumeCommand?.let { command -> SelectionContainer { Text(command) } }
                Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}

internal fun cliStatusLabel(status: String): Int = when (status) {
    "running" -> R.string.cli_status_running
    "waiting_input" -> R.string.cli_status_waiting
    "idle" -> R.string.cli_status_idle
    "completed" -> R.string.cli_status_completed
    "failed" -> R.string.cli_status_failed
    "stopped" -> R.string.cli_status_stopped
    else -> R.string.cli_status_unknown
}
