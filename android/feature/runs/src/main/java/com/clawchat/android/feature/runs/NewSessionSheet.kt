package com.clawchat.android.feature.runs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.clawchat.android.core.data.model.SessionComputer
import com.clawchat.android.core.data.model.SessionFolder
import com.clawchat.android.core.data.model.agentName
import com.clawchat.android.core.network.ApiResult
import com.clawchat.android.core.ui.ClawSegmentedToggle
import com.clawchat.android.core.ui.icons.ClawIcons
import com.clawchat.android.core.ui.localizedErrorMessage

/** Hands a computer something to do: what, on which machine, in which folder. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewSessionSheet(state: NewSessionState, viewModel: NewSessionViewModel) {
    if (!state.open) return
    ModalBottomSheet(
        onDismissRequest = viewModel::dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        NewSessionForm(
            state = state,
            onPrompt = viewModel::setPrompt,
            onComputer = viewModel::choose,
            onFolder = viewModel::choose,
            onAgent = viewModel::chooseAgent,
            onStart = viewModel::start,
            modifier = Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding(),
        )
    }
}

@Composable
internal fun NewSessionForm(
    state: NewSessionState,
    onPrompt: (String) -> Unit,
    onComputer: (SessionComputer) -> Unit,
    onFolder: (SessionFolder) -> Unit,
    onAgent: (String) -> Unit,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val computer = state.computer
    Column(
        modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.new_session_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        OutlinedTextField(
            value = state.prompt,
            onValueChange = onPrompt,
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            placeholder = { Text(stringResource(R.string.new_session_prompt)) },
            enabled = !state.starting,
            maxLines = 8,
            shape = MaterialTheme.shapes.large,
        )
        if (state.computers == null && state.error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (computer != null) {
            Picker(
                name = stringResource(R.string.new_session_computer),
                icon = ClawIcons.Computer,
                value = computerName(computer),
                detail = unavailableReason(computer),
                options = state.computers.orEmpty(),
                optionName = { computerName(it) },
                optionDetail = { unavailableReason(it) },
                optionEnabled = { it.unavailable == null },
                enabled = !state.starting,
                onSelect = onComputer,
            )
        }
        state.folder?.takeIf { computer?.unavailable == null }?.let { folder ->
            Picker(
                name = stringResource(R.string.new_session_folder),
                icon = ClawIcons.Folder,
                value = folder.name,
                detail = folder.path,
                options = computer?.folders.orEmpty(),
                optionName = { it.name },
                optionDetail = { it.path },
                enabled = !state.starting,
                onSelect = onFolder,
            )
        }
        val agents = computer?.agents.orEmpty()
        if (agents.size > 1 && computer?.unavailable == null) {
            ClawSegmentedToggle(
                options = agents.map { agentName(it) ?: it },
                selectedIndex = agents.indexOf(state.agent),
                onSelect = { onAgent(agents[it]) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (state.computers != null) {
            Text(
                text = when {
                    computer?.unavailable == "no_folder" -> stringResource(R.string.new_session_no_folder_hint)
                    computer == null || computer.unavailable != null -> stringResource(R.string.new_session_none_hint)
                    computer.isServer && state.agent == "claude" -> stringResource(R.string.new_session_claude_hint)
                    computer.isServer -> stringResource(
                        R.string.new_session_server_hint,
                        agentName(state.agent).orEmpty(),
                    )
                    else -> stringResource(R.string.new_session_worker_hint)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.error?.let { error ->
            Text(
                startError(error),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(
            onClick = onStart,
            enabled = state.canStart,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) {
            if (state.starting) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Text(stringResource(R.string.new_session_start))
            }
        }
    }
}

@Composable
private fun computerName(computer: SessionComputer): String =
    computer.label ?: stringResource(R.string.sessions_computer_server)

@Composable
private fun unavailableReason(computer: SessionComputer): String? = when (computer.unavailable) {
    null -> null
    "offline" -> stringResource(R.string.sessions_computer_off)
    "no_folder" -> stringResource(R.string.new_session_no_folder)
    else -> stringResource(R.string.new_session_no_cli)
}

@Composable
private fun startError(error: ApiResult.Error): String = when {
    error.serverCode == "CLI_FOLDER_NOT_TRUSTED" -> stringResource(R.string.new_session_error_trust)
    error.serverCode == "EXECUTION_HOST_UNAVAILABLE" -> stringResource(R.string.new_session_error_offline)
    error.serverCode == "FOLDER_UNAVAILABLE" -> stringResource(R.string.new_session_error_folder)
    // It may have started all the same, so a second tap could start it twice.
    error.code == null || error.code == 502 -> stringResource(R.string.new_session_error_unconfirmed)
    else -> localizedErrorMessage(error.message)
}

/** One choice as a row that opens a menu, or a plain row when there is nothing else to choose. */
@Composable
private fun <T> Picker(
    name: String,
    icon: ImageVector,
    value: String,
    detail: String?,
    options: List<T>,
    optionName: @Composable (T) -> String,
    optionDetail: @Composable (T) -> String?,
    onSelect: (T) -> Unit,
    enabled: Boolean,
    optionEnabled: (T) -> Boolean = { true },
) {
    var expanded by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val open = enabled && options.size > 1
    Box {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = scheme.surfaceContainerHigh,
        ) {
            Row(
                modifier = Modifier
                    .clickable(enabled = open, role = Role.DropdownList) { expanded = true }
                    .semantics(mergeDescendants = true) { contentDescription = name }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, contentDescription = null, Modifier.size(22.dp), tint = scheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) { TwoLines(value, detail) }
                if (open) {
                    Icon(
                        ClawIcons.ChevronDown,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Column { TwoLines(optionName(option), optionDetail(option)) } },
                    enabled = optionEnabled(option),
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@Composable
private fun TwoLines(title: String, detail: String?) {
    Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (!detail.isNullOrBlank()) {
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            // The end of a path is the part that tells folders apart.
            overflow = TextOverflow.StartEllipsis,
        )
    }
}
