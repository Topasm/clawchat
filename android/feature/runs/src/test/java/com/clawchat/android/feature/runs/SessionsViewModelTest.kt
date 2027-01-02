package com.clawchat.android.feature.runs

import com.clawchat.android.core.data.AppRuntimeState
import com.clawchat.android.core.data.SessionStore
import com.clawchat.android.core.data.WorkspaceMode
import com.clawchat.android.core.data.model.ExecutionHost
import com.clawchat.android.core.data.repository.AgentRunRepository
import com.clawchat.android.core.data.repository.DataSourceRepository
import com.clawchat.android.core.data.repository.ExecutionHostRepository
import com.clawchat.android.core.network.ApiResult
import io.mockk.coEvery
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val runs = mockk<AgentRunRepository>()
    private val hosts = mockk<ExecutionHostRepository>()
    private val sources = mockk<DataSourceRepository>()
    private val runtime = MutableStateFlow(AppRuntimeState(WorkspaceMode.SERVER, null, true, "host-a"))
    private val store = mockk<SessionStore> { every { runtimeState } returns runtime }
    private val studio = ExecutionHost("studio", "Studio", kind = "worker", isOnline = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { runs.listRuns(any(), any(), any()) } returns ApiResult.Success(emptyList())
        coEvery { hosts.listHosts() } returns ApiResult.Success(listOf(studio))
        coEvery { sources.listSources() } returns ApiResult.Success(emptyList())
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a failed check keeps the last answer and its time`() = runTest(dispatcher) {
        val model = SessionsViewModel(runs, hosts, sources, store)
        advanceUntilIdle()
        val checkedAt = model.uiState.value.hostsCheckedAt
        assertNotNull(checkedAt)

        coEvery { hosts.listHosts() } returns ApiResult.Error("offline")
        model.refresh()
        advanceUntilIdle()

        val state = model.uiState.value
        assertEquals(listOf(studio), state.hosts)
        assertEquals(checkedAt, state.hostsCheckedAt)
        assertEquals("offline", state.hostsError)
        assertNull(state.runsError)
        assertFalse(state.isLoading)
    }

    @Test
    fun `another workspace starts empty`() = runTest(dispatcher) {
        val model = SessionsViewModel(runs, hosts, sources, store)
        advanceUntilIdle()
        coEvery { hosts.listHosts() } returns ApiResult.Error("offline")
        runtime.value = runtime.value.copy(workspaceKey = "host-b")
        advanceUntilIdle()
        assertTrue(model.uiState.value.hosts.isEmpty())
    }
}
