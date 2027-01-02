package com.clawchat.android.feature.runs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clawchat.android.core.data.SessionStore
import com.clawchat.android.core.data.model.AgentRun
import com.clawchat.android.core.data.model.DataSource
import com.clawchat.android.core.data.model.ExecutionHost
import com.clawchat.android.core.data.repository.AgentRunRepository
import com.clawchat.android.core.data.repository.DataSourceRepository
import com.clawchat.android.core.data.repository.ExecutionHostRepository
import com.clawchat.android.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

data class SessionsUiState(
    val runs: List<AgentRun> = emptyList(),
    val hosts: List<ExecutionHost> = emptyList(),
    val sources: List<DataSource> = emptyList(),
    val isLoading: Boolean = true,
    val runsError: String? = null,
    val hostsError: String? = null,
    /** When the machines last answered, so an old "on" is not taken for a new one. */
    val hostsCheckedAt: Instant? = null,
) {
    val hasExecutingRuns: Boolean get() = runs.any { it.status.isExecuting }
}

/** Runs and machines for the sessions page; CLI sessions come from [CliSessionsViewModel]. */
@HiltViewModel
class SessionsViewModel @Inject constructor(
    private val runs: AgentRunRepository,
    private val hosts: ExecutionHostRepository,
    private val sources: DataSourceRepository,
    sessionStore: SessionStore,
) : ViewModel() {
    private val mutable = MutableStateFlow(SessionsUiState())
    val uiState = mutable.asStateFlow()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            sessionStore.runtimeState.map { it.workspaceKey }.distinctUntilChanged().collect {
                job?.cancel()
                mutable.value = SessionsUiState()
                refresh()
            }
        }
    }

    fun refresh() {
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            val runsResult = async { runs.listRuns() }
            val hostsResult = async { hosts.listHosts() }
            val sourcesResult = async { sources.listSources() }
            val newRuns = runsResult.await()
            val newHosts = hostsResult.await()
            val newSources = sourcesResult.await()
            mutable.update { state ->
                state.copy(
                    runs = (newRuns as? ApiResult.Success)?.data ?: state.runs,
                    hosts = (newHosts as? ApiResult.Success)?.data ?: state.hosts,
                    sources = (newSources as? ApiResult.Success)?.data ?: state.sources,
                    isLoading = false,
                    runsError = (newRuns as? ApiResult.Error)?.message,
                    hostsError = (newHosts as? ApiResult.Error)?.message,
                    hostsCheckedAt = if (newHosts is ApiResult.Success) Instant.now() else state.hostsCheckedAt,
                )
            }
        }
    }
}
