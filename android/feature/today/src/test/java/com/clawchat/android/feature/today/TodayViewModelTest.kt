package com.clawchat.android.feature.today

import app.cash.turbine.test
import com.clawchat.android.core.data.ActiveSession
import com.clawchat.android.core.data.AppRuntimeState
import com.clawchat.android.core.data.SessionStore
import com.clawchat.android.core.data.WorkspaceMode
import com.clawchat.android.core.data.model.AgentRun
import com.clawchat.android.core.data.model.AgentRunStatus
import com.clawchat.android.core.data.model.PaginatedResponse
import com.clawchat.android.core.data.model.TaskStatus
import com.clawchat.android.core.data.model.Todo
import com.clawchat.android.core.data.model.TodoCreate
import com.clawchat.android.core.data.model.TodoUpdate
import com.clawchat.android.core.data.model.TodayResponse
import com.clawchat.android.core.data.model.TodaySuggestion
import com.clawchat.android.core.data.model.TodaySuggestionList
import com.clawchat.android.core.data.repository.AgentRunRepository
import com.clawchat.android.core.data.repository.CachedToday
import com.clawchat.android.core.data.repository.ReviewRepository
import com.clawchat.android.core.data.repository.TodayRepository
import com.clawchat.android.core.data.repository.TodoRepository
import com.clawchat.android.core.network.ApiResult
import com.clawchat.android.core.sync.SyncManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var todayRepository: TodayRepository
    private lateinit var todoRepository: TodoRepository
    private lateinit var syncManager: SyncManager
    private lateinit var viewModel: TodayViewModel
    private val reviewRepository = mockk<ReviewRepository>()
    private val agentRunRepository = mockk<AgentRunRepository>()
    private val runtime = MutableStateFlow(
        AppRuntimeState(WorkspaceMode.SERVER, ActiveSession("token", "https://home.example", null, "manual"), true, "home"),
    )
    private val sessions = mockk<SessionStore> { every { runtimeState } returns runtime }

    private val sampleTodo = Todo(
        id = "1",
        title = "Today task",
        status = TaskStatus.PENDING,
    )

    private val sampleOverdueTodo = Todo(
        id = "2",
        title = "Overdue task",
        status = TaskStatus.PENDING,
    )

    private val sampleUndatedTodo = Todo(
        id = "3",
        title = "Undated task",
        status = TaskStatus.PENDING,
    )

    private val sampleTodayResponse = TodayResponse(
        greeting = "Good morning!",
        todayTodos = listOf(sampleTodo),
        overdueTodos = listOf(sampleOverdueTodo),
        todayEvents = emptyList(),
        needsDateTodos = listOf(sampleUndatedTodo),
        inboxCount = 3,
    )

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        todayRepository = mockk()
        todoRepository = mockk()
        syncManager = mockk(relaxed = true)
        every { syncManager.todoChanged } returns MutableSharedFlow()
        every { syncManager.eventChanged } returns MutableSharedFlow()
        coEvery { todayRepository.getBriefing() } returns ApiResult.Error("Unavailable")
        coEvery { todayRepository.getCachedToday(any()) } returns CachedToday()
        coEvery { todayRepository.getSuggestions() } returns ApiResult.Success(TodaySuggestionList())
        every { syncManager.reviewChanged } returns MutableSharedFlow()
        every { syncManager.runChanged } returns MutableSharedFlow()
        coEvery { reviewRepository.listPending(any()) } returns ApiResult.Success(listOf(mockk(), mockk()))
        coEvery { agentRunRepository.listRuns(any(), any(), any()) } returns ApiResult.Success(
            listOf(
                run(AgentRunStatus.RUNNING),
                run(AgentRunStatus.WAITING_REVIEW),
                run(AgentRunStatus.WAITING_INPUT),
                run(AgentRunStatus.COMPLETED),
                run(AgentRunStatus.FAILED),
            ),
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): TodayViewModel {
        return TodayViewModel(todayRepository, todoRepository, syncManager, reviewRepository, agentRunRepository, sessions)
    }

    @Test
    fun `initial refresh success populates state`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todoRepository.listTodos(any()) } returns
            ApiResult.Success(PaginatedResponse(items = emptyList(), total = 0))

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.todayTodos.size)
        assertEquals(1, state.overdueTodos.size)
        assertEquals(false, state.isRefreshing)
        assertNull(state.error)
    }

    @Test
    fun `initial refresh error sets error state when nothing is cached`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Error("Connection refused")

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(false, state.isRefreshing)
        assertEquals("Connection refused", state.error)
        assertEquals(false, state.isOffline)
    }

    @Test
    fun `an unreachable server falls back to the last synced day`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Error("Connection refused")
        coEvery { todayRepository.getCachedToday(any()) } returns CachedToday(
            todayTodos = listOf(sampleTodo),
            overdueTodos = listOf(sampleOverdueTodo),
        )

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(true, state.isOffline)
        assertEquals(listOf(sampleTodo), state.todayTodos)
        assertEquals(listOf(sampleOverdueTodo), state.overdueTodos)
        assertNull(state.error)
    }

    @Test
    fun `a successful refresh clears the offline fallback`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todoRepository.listTodos(any()) } returns
            ApiResult.Success(PaginatedResponse(items = emptyList(), total = 0))

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(false, viewModel.uiState.value.isOffline)
    }

    @Test
    fun `agent work folds into review and running counts`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.reviewCount)
        assertEquals(1, viewModel.uiState.value.runCount)
        assertEquals(1, viewModel.uiState.value.waitingCount)
        assertEquals(1, viewModel.uiState.value.retryCount)
        coVerify(exactly = 0) { todoRepository.listTodos(any()) }
    }

    @Test
    fun `a device-only workspace never asks for agent work`() = runTest {
        runtime.value = runtime.value.copy(mode = WorkspaceMode.LOCAL, workspaceKey = "local")
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, viewModel.uiState.value.reviewCount)
        coVerify(exactly = 0) { reviewRepository.listPending(any()) }
        coVerify(exactly = 0) { agentRunRepository.listRuns(any(), any(), any()) }
    }

    @Test
    fun `toggleComplete on today todo optimistically updates`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todoRepository.listTodos(any()) } returns
            ApiResult.Success(PaginatedResponse(items = emptyList(), total = 0))
        coEvery { todoRepository.updateTodo("1", any()) } returns
            ApiResult.Success(sampleTodo.copy(status = TaskStatus.COMPLETED))

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.uiState.test {
            val current = awaitItem()
            assertEquals(TaskStatus.PENDING, current.todayTodos.first().status)

            viewModel.onAction(TodayAction.ToggleComplete("1"))
            val optimistic = awaitItem()
            assertEquals(TaskStatus.COMPLETED, optimistic.todayTodos.first().status)
        }

        coVerify { todoRepository.updateTodo("1", TodoUpdate(status = TaskStatus.COMPLETED)) }
    }

    @Test
    fun `toggleComplete rolls back on API failure`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todoRepository.listTodos(any()) } returns
            ApiResult.Success(PaginatedResponse(items = emptyList(), total = 0))
        coEvery { todoRepository.updateTodo("1", any()) } returns
            ApiResult.Error("Server error")

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.uiState.test {
            val loaded = awaitItem()
            assertEquals(TaskStatus.PENDING, loaded.todayTodos.first().status)

            viewModel.onAction(TodayAction.ToggleComplete("1"))
            // Optimistic update
            val optimistic = awaitItem()
            assertEquals(TaskStatus.COMPLETED, optimistic.todayTodos.first().status)
            // Rollback
            val rolledBack = awaitItem()
            assertEquals(TaskStatus.PENDING, rolledBack.todayTodos.first().status)
        }
    }

    @Test
    fun `toggleComplete on overdue todo updates correctly`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todoRepository.listTodos(any()) } returns
            ApiResult.Success(PaginatedResponse(items = emptyList(), total = 0))
        coEvery { todoRepository.updateTodo("2", any()) } returns
            ApiResult.Success(sampleOverdueTodo.copy(status = TaskStatus.COMPLETED))

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.uiState.test {
            val current = awaitItem()
            assertEquals(TaskStatus.PENDING, current.overdueTodos.first().status)

            viewModel.onAction(TodayAction.ToggleComplete("2"))
            val optimistic = awaitItem()
            assertEquals(TaskStatus.COMPLETED, optimistic.overdueTodos.first().status)
        }

        coVerify { todoRepository.updateTodo("2", TodoUpdate(status = TaskStatus.COMPLETED)) }
    }

    @Test
    fun `createTask triggers refresh on success`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todoRepository.listTodos(any()) } returns
            ApiResult.Success(PaginatedResponse(items = emptyList(), total = 0))
        coEvery { todoRepository.createTodo(any()) } returns
            ApiResult.Success(Todo(id = "new", title = "Quick", status = TaskStatus.PENDING))
        val input = TodoCreate(
            title = "Quick",
            description = "From sheet",
            dueDate = "2026-03-23",
            source = "quick_capture",
            inboxState = "classifying",
        )

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onAction(TodayAction.Create(input))
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { todoRepository.createTodo(input) }
        coVerify(atLeast = 2) { todayRepository.getToday() }
    }

    @Test
    fun `createTask with blank title is ignored`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todoRepository.listTodos(any()) } returns
            ApiResult.Success(PaginatedResponse(items = emptyList(), total = 0))

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onAction(
            TodayAction.Create(
                TodoCreate(
                    title = "  ",
                    source = "quick_capture",
                    inboxState = "classifying",
                ),
            ),
        )
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 0) { todoRepository.createTodo(any()) }
    }

    @Test
    fun `setDueToday moves overdue todo into today list`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todoRepository.listTodos(any()) } returns
            ApiResult.Success(PaginatedResponse(items = emptyList(), total = 0))
        coEvery { todoRepository.updateTodo("2", any()) } returns
            ApiResult.Success(sampleOverdueTodo.copy(dueDate = java.time.LocalDate.now().toString()))

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.setDueToday("2")
        testDispatcher.scheduler.advanceUntilIdle()

        val updated = viewModel.uiState.value
        assertEquals(0, updated.overdueTodos.size)
        assertEquals(2, updated.todayTodos.size)
        assertEquals("2", updated.todayTodos.last().id)

        coVerify {
            todoRepository.updateTodo(
                "2",
                TodoUpdate(dueDate = java.time.LocalDate.now().toString()),
            )
        }
    }

    @Test
    fun `calendar suggestions load with the day`() = runTest {
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todayRepository.getSuggestions() } returns ApiResult.Success(
            TodaySuggestionList(listOf(TodaySuggestion(id = "evsug_1", kind = "prepare_meeting", title = "Notes for 1:1"))),
        )

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("evsug_1"), viewModel.uiState.value.suggestions.map { it.id })
    }

    @Test
    fun `dismissing hides the suggestion at once and asks the server`() = runTest {
        val pending = TodaySuggestion(id = "evsug_1", kind = "prepare_meeting", title = "Notes for 1:1")
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todayRepository.getSuggestions() } returnsMany listOf(
            ApiResult.Success(TodaySuggestionList(listOf(pending))),
            ApiResult.Success(TodaySuggestionList()),
        )
        coEvery { todayRepository.answerSuggestion("evsug_1", "dismiss") } returns
            ApiResult.Success(pending.copy(status = "dismissed"))

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.answerSuggestion("evsug_1", SUGGESTION_DISMISS)

        assertEquals(emptyList<TodaySuggestion>(), viewModel.uiState.value.suggestions)
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify { todayRepository.answerSuggestion("evsug_1", "dismiss") }
        assertEquals(emptyList<TodaySuggestion>(), viewModel.uiState.value.suggestions)
    }

    @Test
    fun `a failed dismissal brings the suggestion back`() = runTest {
        val pending = TodaySuggestion(id = "evsug_1", kind = "submit", title = "HW3")
        coEvery { todayRepository.getToday() } returns ApiResult.Success(sampleTodayResponse)
        coEvery { todayRepository.getSuggestions() } returns
            ApiResult.Success(TodaySuggestionList(listOf(pending)))
        coEvery { todayRepository.answerSuggestion(any(), any()) } returns ApiResult.Error("Offline")

        viewModel = createViewModel()
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.answerSuggestion("evsug_1", SUGGESTION_DISMISS)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("evsug_1"), viewModel.uiState.value.suggestions.map { it.id })
    }

    private fun run(status: AgentRunStatus) = AgentRun(
        id = status.name,
        agentTaskId = "task-$status",
        taskType = "general",
        instruction = "Do work",
        instructionSnapshot = "Do work",
        attempt = 1,
        provider = "test",
        status = status,
        createdAt = "2026-09-01T00:00:00Z",
        updatedAt = "2026-09-01T00:00:00Z",
    )
}
