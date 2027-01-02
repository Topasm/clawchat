package com.clawchat.android.feature.runs

import com.clawchat.android.core.data.model.AgentRun
import com.clawchat.android.core.data.model.AgentRunStatus
import com.clawchat.android.core.data.model.CliSession
import com.clawchat.android.core.data.model.DataSource
import com.clawchat.android.core.data.model.ExecutionHost
import com.clawchat.android.core.data.model.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class SessionsModelsTest {
    private fun run(
        id: String,
        status: AgentRunStatus,
        todo: String = id,
        at: String = "2026-10-03T08:00:00Z",
        external: String? = null,
    ) = AgentRun(
        id = id, agentTaskId = "task_$id", todoId = todo, todoTitle = "Run $id", todoStatus = TaskStatus.IN_PROGRESS,
        taskType = "research", instruction = id, instructionSnapshot = id, attempt = 1, provider = "codex",
        externalRunId = external, status = status, createdAt = at, updatedAt = at,
    )

    private fun cli(id: String, status: String, at: Double? = null, cwd: String = "") =
        CliSession(id, "claude", "Session $id", cwd = cwd, status = status, kind = "interactive", updatedAt = at)

    private fun groups(rows: List<SessionRow>) = rows.groupBy(SessionRow::group) { it.key }

    @Test
    fun `what waits for the user comes apart from what runs and what is over`() {
        val rows = sessionRows(
            runs = listOf(
                run("question", AgentRunStatus.WAITING_INPUT),
                run("review", AgentRunStatus.WAITING_REVIEW),
                run("running", AgentRunStatus.RUNNING),
                run("done", AgentRunStatus.COMPLETED),
            ),
            sessions = listOf(cli("asks", "waiting_input"), cli("works", "running"), cli("idle", "idle")),
        )
        assertEquals(
            mapOf(
                SessionGroup.YOUR_TURN to listOf("run:question", "run:review", "cli:claude:asks"),
                SessionGroup.RUNNING to listOf("run:running", "cli:claude:works"),
                SessionGroup.EARLIER to listOf("run:done", "cli:claude:idle"),
            ),
            groups(rows),
        )
    }

    @Test
    fun `a failure a later attempt replaced is history`() {
        val rows = sessionRows(
            listOf(
                run("first", AgentRunStatus.FAILED, todo = "a", at = "2026-10-03T08:00:00Z"),
                run("second", AgentRunStatus.RUNNING, todo = "a", at = "2026-10-03T09:00:00Z"),
                run("open", AgentRunStatus.FAILED, todo = "b"),
            ),
            emptyList(),
        )
        assertEquals(listOf("run:open"), groups(rows)[SessionGroup.YOUR_TURN])
        assertEquals(listOf("run:first"), groups(rows)[SessionGroup.EARLIER])
    }

    @Test
    fun `the CLI session behind a run is not listed twice`() {
        val rows = sessionRows(
            listOf(run("r", AgentRunStatus.RUNNING, external = "same")),
            listOf(cli("same", "running"), cli("other", "running")),
        )
        assertEquals(setOf("run:r", "cli:claude:other"), rows.map { it.key }.toSet())
    }

    @Test
    fun `newest first, with undated sessions last`() {
        val epoch = Instant.parse("2026-10-03T10:00:00Z").epochSecond.toDouble()
        val rows = sessionRows(
            listOf(run("r", AgentRunStatus.COMPLETED, at = "2026-10-03T09:00:00Z")),
            listOf(cli("undated", "unknown"), cli("new", "completed", at = epoch)),
        )
        assertEquals(listOf("cli:claude:new", "run:r", "cli:claude:undated"), rows.map { it.key })
    }

    @Test
    fun `search looks at titles and folders`() {
        val sessions = listOf(cli("a", "idle", cwd = "/home/me/paper"), cli("b", "idle"))
        assertEquals(listOf("cli:claude:a"), sessionRows(emptyList(), sessions, " PAPER ").map { it.key })
        assertEquals(listOf("cli:claude:b"), sessionRows(emptyList(), sessions, "session b").map { it.key })
    }

    @Test
    fun `a computer is on when the server says so or a shared folder answers`() {
        fun worker(id: String, online: Boolean?) = ExecutionHost(id, id, kind = "worker", isOnline = online)
        fun source(host: String, online: Boolean) = DataSource(id = "s-$host", hostId = host, name = "notes", isOnline = online)
        val rows = computerRows(
            listOf(
                ExecutionHost("home", "home", kind = "local"),
                worker("on", true),
                worker("off", false),
                worker("sharing", false),
                worker("old-server", null),
                worker("disabled", true).copy(isEnabled = false),
            ),
            listOf(source("sharing", true), source("off", false)),
        )
        assertEquals(
            mapOf(
                "home" to ComputerState.ON,
                "on" to ComputerState.ON,
                "off" to ComputerState.OFF,
                "sharing" to ComputerState.ON,
                "old-server" to ComputerState.UNKNOWN,
            ),
            rows.associate { it.id to it.state },
        )
        assertEquals(1, rows.single { it.id == "off" }.sharedFolders)
    }
}
