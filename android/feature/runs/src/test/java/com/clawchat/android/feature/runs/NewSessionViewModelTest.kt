package com.clawchat.android.feature.runs

import com.clawchat.android.core.data.AppRuntimeState
import com.clawchat.android.core.data.SessionStore
import com.clawchat.android.core.data.WorkspaceMode
import com.clawchat.android.core.data.model.CliSessionStart
import com.clawchat.android.core.data.model.CliSessionStarted
import com.clawchat.android.core.data.model.SessionComputer
import com.clawchat.android.core.data.model.SessionComputers
import com.clawchat.android.core.data.model.SessionFolder
import com.clawchat.android.core.data.repository.CliSessionRepository
import com.clawchat.android.core.network.ApiResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NewSessionViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = mockk<CliSessionRepository>()
    private val store = mockk<SessionStore>()
    private val runtime = MutableStateFlow(AppRuntimeState(WorkspaceMode.SERVER, null, true, "host-a"))
    private val off = SessionComputer("laptop", "Laptop", false, folders = listOf(SessionFolder("/l")), unavailable = "offline")
    private val server = SessionComputer(
        "home", "Home", true, listOf("codex", "claude"), listOf(SessionFolder("/a"), SessionFolder("/b")),
    )
    private val studio = SessionComputer("studio", "Studio", false, folders = listOf(SessionFolder("/s", "Paper")))

    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        every { store.runtimeState } returns runtime
        coEvery { api.computers(any()) } returns ApiResult.Success(SessionComputers(listOf(off, server, studio)))
    }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun `starts on the server with the chosen folder and agent and opens the session once`() = runTest(dispatcher) {
        coEvery { api.start(any(), any()) } returns ApiResult.Success(CliSessionStarted("claude", "job-1"))
        val model = NewSessionViewModel(api, store)
        advanceUntilIdle()
        // A computer that is off is never the default.
        assertEquals(server, model.state.value.computer)
        assertFalse(model.state.value.canStart)
        model.open()
        model.setPrompt(" Fix it\nnow ")
        model.choose(server.folders[1])
        model.chooseAgent("claude")
        advanceUntilIdle()
        model.start()
        model.start()
        advanceUntilIdle()
        coVerify(exactly = 1) { api.start("host-a", CliSessionStart("Fix it\nnow", "/b", "home", "claude")) }
        val session = (model.state.value.started as StartedSession.Cli).session!!
        assertEquals("job-1" to "Fix it", session.id to session.title)
        assertFalse(model.state.value.open)
        assertEquals("", model.state.value.prompt)
        model.consumeStarted()
        assertNull(model.state.value.started)
    }

    @Test fun `another computer gets no agent choice and opens its run`() = runTest(dispatcher) {
        coEvery { api.start(any(), any()) } returns ApiResult.Success(CliSessionStarted(runId = "run-1"))
        val model = NewSessionViewModel(api, store)
        advanceUntilIdle()
        model.choose(studio)
        model.setPrompt("Go")
        model.start()
        advanceUntilIdle()
        coVerify { api.start("host-a", CliSessionStart("Go", "/s", "studio", null)) }
        assertEquals(StartedSession.Run("run-1"), model.state.value.started)
    }

    @Test fun `a failed start keeps what was typed`() = runTest(dispatcher) {
        coEvery { api.start(any(), any()) } returns ApiResult.Error("no", 409, "CLI_FOLDER_NOT_TRUSTED")
        val model = NewSessionViewModel(api, store)
        advanceUntilIdle()
        model.open()
        model.setPrompt("Go")
        model.start()
        advanceUntilIdle()
        val state = model.state.value
        assertTrue(state.open && state.canStart)
        assertEquals("Go", state.prompt)
        assertEquals("CLI_FOLDER_NOT_TRUSTED", state.error?.serverCode)
    }

    @Test fun `a server that cannot start sessions is not offered`() = runTest(dispatcher) {
        coEvery { api.computers(any()) } returns ApiResult.Error("Not Found", 404)
        val model = NewSessionViewModel(api, store)
        advanceUntilIdle()
        assertFalse(model.state.value.supported)
        // Being offline for a moment is not the same thing.
        coEvery { api.computers(any()) } returns ApiResult.Error("Network error: x")
        runtime.value = runtime.value.copy(workspaceKey = "host-b")
        advanceUntilIdle()
        assertTrue(model.state.value.supported)
    }
}
