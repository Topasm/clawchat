package com.clawchat.android.feature.runs

import com.clawchat.android.core.data.model.AgentRun
import com.clawchat.android.core.data.model.AgentRunStatus
import com.clawchat.android.core.data.model.CliSession
import com.clawchat.android.core.data.model.DataSource
import com.clawchat.android.core.data.model.ExecutionHost
import com.clawchat.android.core.data.model.awaitingRetry
import java.time.Instant
import java.time.OffsetDateTime

enum class SessionGroup { YOUR_TURN, RUNNING, EARLIER }

/** One row of the sessions page: a run ClawChat started, or a CLI session found on the server. */
internal sealed interface SessionRow {
    val key: String
    val group: SessionGroup
    val at: Instant?

    data class Run(val run: AgentRun, override val group: SessionGroup) : SessionRow {
        override val key get() = "run:${run.id}"
        override val at get() = parseInstant(run.updatedAt)
    }

    data class Cli(val session: CliSession) : SessionRow {
        override val key get() = "cli:${session.key}"
        override val group
            get() = when (session.status) {
                "waiting_input" -> SessionGroup.YOUR_TURN
                "running" -> SessionGroup.RUNNING
                else -> SessionGroup.EARLIER
            }
        override val at get() = session.updatedAt?.let { Instant.ofEpochMilli((it * 1000).toLong()) }
    }
}

/**
 * Runs and CLI sessions as one list, newest first. A failed run is the user's
 * turn only while a retry is still theirs to make ([awaitingRetry]), the same
 * rule Progress and the menu's count follow.
 */
internal fun sessionRows(
    runs: List<AgentRun>,
    sessions: List<CliSession>,
    search: String = "",
): List<SessionRow> {
    val retryIds = runs.awaitingRetry().map(AgentRun::id).toSet()
    val runRows = runs.map { run ->
        val group = when {
            run.status == AgentRunStatus.WAITING_INPUT || run.status == AgentRunStatus.WAITING_REVIEW ||
                run.id in retryIds -> SessionGroup.YOUR_TURN
            run.status.isExecuting -> SessionGroup.RUNNING
            else -> SessionGroup.EARLIER
        }
        SessionRow.Run(run, group)
    }
    // A run that drives a CLI also shows up in that CLI's own list.
    val ownedByRuns = runs.mapNotNull(AgentRun::externalRunId).toSet()
    val cliRows = sessions.filter { it.id !in ownedByRuns }.map { SessionRow.Cli(it) }
    return (runRows + cliRows)
        .filter { it.matches(search.trim()) }
        .sortedWith(compareByDescending<SessionRow, Instant?>(nullsFirst()) { it.at }.thenBy { it.key })
}

private fun SessionRow.matches(search: String): Boolean {
    if (search.isEmpty()) return true
    val text = when (this) {
        is SessionRow.Run -> "${run.displayTitle} ${run.projectTitle.orEmpty()} ${run.provider} ${run.hostLabel.orEmpty()}"
        is SessionRow.Cli -> "${session.title} ${session.cwd} ${session.provider}"
    }
    return text.contains(search, ignoreCase = true)
}

internal enum class ComputerState { ON, OFF, UNKNOWN }

internal data class ComputerRow(
    val id: String,
    val label: String,
    val state: ComputerState,
    val isServer: Boolean,
    val sharedFolders: Int,
    val lastSeen: Instant?,
)

/** A machine is on when it can take work or is answering for a folder it shares. */
internal fun computerRows(hosts: List<ExecutionHost>, sources: List<DataSource>): List<ComputerRow> =
    hosts.filter(ExecutionHost::isEnabled).map { host ->
        val shared = sources.filter { it.hostId == host.id }
        val isServer = host.kind == "local"
        ComputerRow(
            id = host.id,
            label = host.label,
            state = when {
                // The server that answered this request is on.
                isServer || host.isOnline == true || shared.any(DataSource::isOnline) -> ComputerState.ON
                host.isOnline == false -> ComputerState.OFF
                else -> ComputerState.UNKNOWN
            },
            isServer = isServer,
            sharedFolders = shared.size,
            lastSeen = (shared.map { it.lastSeenAt } + host.lastSeenAt).mapNotNull(::parseInstant).maxOrNull(),
        )
    }

private fun parseInstant(value: String?): Instant? =
    value?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
