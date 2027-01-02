package com.clawchat.android.feature.runs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.clawchat.android.core.data.SessionStore
import com.clawchat.android.core.data.model.CliSession
import com.clawchat.android.core.data.model.CliSessionStart
import com.clawchat.android.core.data.model.SessionComputer
import com.clawchat.android.core.data.model.SessionFolder
import com.clawchat.android.core.data.repository.CliSessionRepository
import com.clawchat.android.core.network.ApiResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NewSessionState(
    /** False once the server says it cannot start sessions, as one older than this app does. */
    val supported: Boolean = true,
    val open: Boolean = false,
    /** Null until the server has answered. */
    val computers: List<SessionComputer>? = null,
    val computer: SessionComputer? = null,
    val folder: SessionFolder? = null,
    val agent: String? = null,
    val prompt: String = "",
    val starting: Boolean = false,
    val error: ApiResult.Error? = null,
    val started: StartedSession? = null,
) {
    val canStart: Boolean
        get() = !starting && prompt.isNotBlank() && folder != null &&
            computer != null && computer.unavailable == null && (!computer.isServer || agent != null)

    /** The same choices against a new answer, falling back to the first that works. */
    fun withComputers(fresh: List<SessionComputer>): NewSessionState {
        val kept = computer?.let { old -> fresh.find { it.hostId == old.hostId && it.isServer == old.isServer } }
        val next = kept?.takeIf { it.unavailable == null } ?: fresh.find { it.unavailable == null } ?: kept
        return copy(computers = fresh).choosing(next)
    }

    fun choosing(next: SessionComputer?): NewSessionState = copy(
        computer = next,
        folder = next?.folders?.let { all -> all.find { it.path == folder?.path } ?: all.firstOrNull() },
        agent = next?.agents?.let { all -> all.find { it == agent } ?: all.firstOrNull() },
    )
}

/** What the sessions page opens once the request went through. */
sealed interface StartedSession {
    data class Run(val id: String) : StartedSession
    /** Null when the CLI started the session without naming it. */
    data class Cli(val session: CliSession?) : StartedSession
}

@HiltViewModel
class NewSessionViewModel @Inject constructor(
    private val repository: CliSessionRepository,
    sessionStore: SessionStore,
) : ViewModel() {
    private val mutable = MutableStateFlow(NewSessionState())
    val state = mutable.asStateFlow()
    private var workspace: String? = null
    private var loadJob: Job? = null
    private var startJob: Job? = null

    init {
        viewModelScope.launch {
            sessionStore.runtimeState.map { it.workspaceKey }.distinctUntilChanged().collect {
                loadJob?.cancel(); startJob?.cancel()
                workspace = it
                mutable.value = NewSessionState()
                load()
            }
        }
    }

    fun open() {
        mutable.update { it.copy(open = true, error = null) }
        load()
    }

    /** Keeps what was typed, so a sheet pulled down by accident loses nothing. */
    fun dismiss() = mutable.update { it.copy(open = false, error = null) }

    fun setPrompt(text: String) = mutable.update { it.copy(prompt = text.take(MAX_PROMPT)) }
    fun choose(computer: SessionComputer) = mutable.update { it.choosing(computer).copy(error = null) }
    fun choose(folder: SessionFolder) = mutable.update { it.copy(folder = folder, error = null) }
    fun chooseAgent(agent: String) = mutable.update { it.copy(agent = agent, error = null) }
    fun consumeStarted() = mutable.update { it.copy(started = null) }

    private fun load() {
        val expected = workspace ?: return
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            val result = repository.computers(expected)
            mutable.update { state ->
                when (result) {
                    is ApiResult.Success -> state.withComputers(result.data.computers).copy(supported = true)
                    is ApiResult.Error if result.code == 404 || result.serverCode == "CLI_SESSIONS_DISABLED" ->
                        state.copy(supported = false, open = false)
                    is ApiResult.Error -> if (state.open) state.copy(error = result) else state
                    else -> state
                }
            }
        }
    }

    fun start() {
        val expected = workspace ?: return
        val request = mutable.value
        val folder = request.folder
        val computer = request.computer
        if (!request.canStart || folder == null || computer == null) return
        val prompt = request.prompt.trim()
        mutable.update { it.copy(starting = true, error = null) }
        startJob = viewModelScope.launch {
            val result = repository.start(
                expected,
                CliSessionStart(
                    prompt = prompt,
                    path = folder.path,
                    hostId = computer.hostId,
                    provider = request.agent.takeIf { computer.isServer },
                ),
            )
            mutable.update { state ->
                when (result) {
                    is ApiResult.Success -> {
                        val runId = result.data.runId
                        val sessionId = result.data.sessionId
                        val provider = result.data.provider
                        state.copy(
                            starting = false,
                            open = false,
                            prompt = "",
                            started = if (runId != null) {
                                StartedSession.Run(runId)
                            } else {
                                StartedSession.Cli(
                                    if (sessionId == null || provider == null) null else CliSession(
                                        id = sessionId,
                                        provider = provider,
                                        title = prompt.lineSequence().first(),
                                        cwd = folder.path,
                                        status = "running",
                                        kind = "background",
                                    ),
                                )
                            },
                        )
                    }
                    is ApiResult.Error -> state.copy(starting = false, error = result)
                    else -> state.copy(starting = false)
                }
            }
        }
    }

    private companion object {
        const val MAX_PROMPT = 10_000
    }
}
