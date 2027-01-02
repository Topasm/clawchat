package com.clawchat.android.feature.runs

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.clawchat.android.core.data.model.AgentRun
import com.clawchat.android.core.data.model.AgentRunStatus
import com.clawchat.android.core.data.model.CliSession
import com.clawchat.android.core.data.model.CliSessionList
import com.clawchat.android.core.data.model.DataSource
import com.clawchat.android.core.data.model.ExecutionHost
import com.clawchat.android.core.data.model.SessionComputer
import com.clawchat.android.core.data.model.SessionFolder
import com.clawchat.android.core.data.model.TaskStatus
import com.clawchat.android.core.ui.theme.ClawChatTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** The sessions page with every group and each computer state. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1100dp-xxhdpi")
class SessionsScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val now = Instant.parse("2026-10-03T12:00:00Z")
    private val opened = mutableListOf<String>()

    private val state = SessionsUiState(
        runs = listOf(
            run("r1", "Draft the release notes", AgentRunStatus.WAITING_REVIEW, "2026-10-03T11:00:00Z", host = "Studio"),
            run("r2", "Summarize the customer interviews", AgentRunStatus.FAILED, "2026-10-03T09:00:00Z"),
            run("r3", "Clean up the figures", AgentRunStatus.RUNNING, "2026-10-03T11:58:00Z"),
            run("r4", "Plan the offsite", AgentRunStatus.COMPLETED, "2026-10-01T12:00:00Z").copy(isAdopted = true),
        ),
        hosts = listOf(
            ExecutionHost("home", "Home", kind = "local"),
            ExecutionHost("studio", "Studio", kind = "worker", isOnline = true),
            ExecutionHost("laptop", "Laptop", kind = "worker", isOnline = false, lastSeenAt = "2026-10-03T07:00:00Z"),
        ),
        sources = listOf(DataSource(id = "s", hostId = "studio", name = "notes", isOnline = true)),
        isLoading = false,
        hostsCheckedAt = now,
    )
    private val cli = CliSessionsState(
        listing = CliSessionList(
            sessions = listOf(
                cli("c1", "Pick a venue", "waiting_input", "2026-10-03T11:30:00Z"),
                cli("c2", "Fix the import script", "idle", "2026-10-02T12:00:00Z"),
            ),
            providers = emptyList(),
        ),
    )

    private fun show(theme: String) = composeRule.setContent {
        ClawChatTheme(themeModeKey = theme) {
            Surface(color = MaterialTheme.colorScheme.background) {
                SessionsContent(
                    state = state,
                    cli = cli,
                    onOpenRun = { opened += it.id },
                    onOpenSession = { opened += it.id },
                    onOpenComputer = { opened += it },
                    onRefresh = {},
                    now = now,
                    onNewSession = { opened += "new" },
                )
            }
        }
    }

    @Test
    fun sessionsLight() {
        show("light")
        composeRule.onRoot().captureRoboImage("src/test/screenshots/sessions_light.png")
    }

    @Test
    @Config(qualifiers = "+ko")
    fun sessionsDarkKorean() {
        show("dark")
        composeRule.onRoot().captureRoboImage("src/test/screenshots/sessions_dark_ko.png")
    }

    @Test
    fun `rows open what they name and a computer without shared folders opens nothing`() {
        show("light")
        listOf("New session", "Draft the release notes", "Pick a venue", "Studio", "Laptop").forEach {
            composeRule.onNodeWithText(it).performClick()
        }
        assertEquals(listOf("new", "r1", "c1", "studio"), opened)
    }

    private fun showForm(theme: String, state: NewSessionState) = composeRule.setContent {
        ClawChatTheme(themeModeKey = theme) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                NewSessionForm(state, {}, {}, {}, {}, {})
            }
        }
    }

    private val studio = SessionComputer(
        "studio", "Studio", isServer = false, folders = listOf(SessionFolder("/Users/me/work/paper", "Journal paper")),
    )
    private val home = SessionComputer(
        "home", "Home", isServer = true, agents = listOf("codex", "claude"),
        folders = listOf(SessionFolder("/home/me/work/site", "Website"), SessionFolder("/home/me/notes")),
    )

    @Test
    @Config(qualifiers = "w393dp-h560dp-xxhdpi")
    fun newSessionLight() {
        showForm("light", NewSessionState(prompt = "Fix the broken links").withComputers(listOf(home, studio)))
        composeRule.onRoot().captureRoboImage("src/test/screenshots/new_session_light.png")
    }

    @Test
    @Config(qualifiers = "ko-w393dp-h560dp-xxhdpi")
    fun newSessionDarkKorean() {
        showForm("dark", NewSessionState(prompt = "그림 3의 축 이름을 고쳐 줘").withComputers(listOf(studio, home)))
        composeRule.onRoot().captureRoboImage("src/test/screenshots/new_session_dark_ko.png")
    }

    private fun run(id: String, title: String, status: AgentRunStatus, at: String, host: String? = null) = AgentRun(
        id = id, agentTaskId = "task_$id", todoId = "todo_$id", todoTitle = title, todoStatus = TaskStatus.IN_PROGRESS,
        taskType = "research", instruction = title, instructionSnapshot = title, attempt = 1, provider = "claude_code",
        hostLabel = host, status = status, createdAt = at, updatedAt = at,
    )

    private fun cli(id: String, title: String, status: String, at: String) = CliSession(
        id, "codex", title, cwd = "/home/me/work", status = status, kind = "interactive",
        updatedAt = Instant.parse(at).epochSecond.toDouble(),
    )
}
