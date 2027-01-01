package com.clawchat.android.feature.tasks

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.clawchat.android.core.ui.LocalDueToday
import com.clawchat.android.core.data.model.TaskStatus
import com.clawchat.android.core.data.model.TodoPath
import com.clawchat.android.core.data.model.Todo
import com.clawchat.android.core.ui.theme.ClawChatTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.TimeZone
import java.time.LocalDate
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The task list and a task page, light/English and dark/Korean. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xxhdpi")
class TasksScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun pinTimeZone() {
        // Baseline images must not depend on the machine's zone.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    private val tasks = listOf(
        Todo(id = "t1", title = "Draft the quarterly report", dueDate = "2026-10-03", priority = "high", syncStatus = "synced"),
        Todo(id = "t2", title = "Book the offsite venue", dueDate = "2026-10-06", syncStatus = "synced"),
        Todo(id = "t3", title = "Reply to the reviewers", syncStatus = "synced"),
        Todo(id = "t4", title = "Order new monitors", status = TaskStatus.COMPLETED, syncStatus = "synced"),
    )

    private val detailTask = Todo(
        id = "t1",
        title = "Draft the quarterly report",
        description = "Summarize revenue, hiring and the roadmap changes for the board.",
        dueDate = "2026-10-03",
        priority = "high",
        tags = listOf("finance", "board"),
        syncStatus = "synced",
    )

    @Test
    fun taskListLight() = captureList("light", null)

    @Test
    @Config(qualifiers = "+ko")
    fun taskListDarkKorean() = captureList("dark", "ko")

    @Test
    fun taskListLargeFont() = captureList("light", "large", largeFont = true)

    @Test
    fun taskDetailLight() = captureDetail("light", null)

    @Test
    fun taskDetailLargeFont() = captureDetail("light", "large", largeFont = true)

    @Test
    @Config(qualifiers = "+ko")
    fun taskDetailDarkKorean() = captureDetail("dark", "ko")

    private fun name(kind: String, theme: String, locale: String?) =
        "src/test/screenshots/tasks_${kind}_${theme}${locale?.let { "_$it" } ?: ""}.png"

    private fun captureList(theme: String, locale: String?, largeFont: Boolean = false) {
        composeRule.setContent {
            ClawChatTheme(themeModeKey = theme) {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides if (largeFont) Density(density.density, fontScale = 2f) else density,
                    // The fixture's day, so "Today" reads the same every run.
                    LocalDueToday provides { LocalDate.of(2026, 10, 3) },
                ) {
                    TaskListView(
                        onOpenProjects = {},
                        tasks = tasks,
                        isLoading = false,
                        snackbarHostState = SnackbarHostState(),
                        onOpenSearch = {},
                        onSelect = {},
                        onToggle = {},
                        onDelete = {},
                        onSetDueToday = {},
                        onCreate = {},
                    )
                }
            }
        }
        composeRule.onRoot().captureRoboImage(name("list", theme, locale))
    }

    private fun captureDetail(theme: String, locale: String?, largeFont: Boolean = false) {
        composeRule.setContent {
            ClawChatTheme(themeModeKey = theme) {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides if (largeFont) Density(density.density, fontScale = 2f) else density,
                    // The fixture's day, so "Today" reads the same every run.
                    LocalDueToday provides { LocalDate.of(2026, 10, 3) },
                ) {
                    TaskDetailView(
                        steps = TaskStepsState(
                            items = listOf(
                                Todo(
                                    id = "s2",
                                    title = "Write the hiring section",
                                    parentId = "t1",
                                    status = TaskStatus.COMPLETED,
                                    syncStatus = "synced",
                                    sortOrder = 0,
                                ),
                                Todo(id = "s1", title = "Pull the revenue numbers", parentId = "t1", syncStatus = "synced", sortOrder = 10),
                                Todo(id = "s3", title = "Draft the outlook", parentId = "t1", syncStatus = "synced", sortOrder = 20),
                                Todo(id = "s4", title = "Send to finance", parentId = "t1", syncStatus = "synced", sortOrder = 30),
                            ),
                            edges = listOf(
                                StepEdge("s2", "s1"), StepEdge("s2", "s3"),
                                StepEdge("s1", "s4"), StepEdge("s3", "s4"),
                            ),
                            paths = listOf(
                                TodoPath(id = "p1", kind = "device", hostLabel = "MacBook", path = "~/reports/q3"),
                                TodoPath(id = "p2", kind = "url", path = "https://example.com/brief", inherited = true),
                            ),
                        ),
                        onOpenStep = {},
                        onStepEdit = {},
                        onStepAdd = {},
                        onStepsReload = {},
                        notes = null,
                        onNoteChange = {},
                        onSendNote = {},
                        onReloadNotes = {},
                        task = detailTask,
                        relationships = emptyList(),
                        taskTitles = emptyMap(),
                        snackbarHostState = SnackbarHostState(),
                        onBack = {},
                        onToggle = {},
                        onSetDueDate = {},
                        onDelete = {},
                    )
                }
            }
        }
        composeRule.onRoot().captureRoboImage(name("detail", theme, locale))
    }
}
