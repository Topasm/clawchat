package com.clawchat.android.core.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class CliSession(
    val id: String,
    val provider: String,
    val title: String,
    val cwd: String = "",
    val status: String,
    val kind: String,
    /** Epoch seconds: the last change for Codex, the start for Claude. */
    @SerialName("updated_at") val updatedAt: Double? = null,
    @SerialName("waiting_for") val waitingFor: String? = null,
    @SerialName("can_send") val canSend: Boolean = false,
    @SerialName("can_stop") val canStop: Boolean = false,
    @SerialName("can_restart") val canRestart: Boolean = false,
    @SerialName("can_read") val canRead: Boolean = false,
    @SerialName("resume_command") val resumeCommand: String? = null,
) {
    val key: String get() = "$provider:$id"
}

@Serializable
data class CliProviderState(val provider: String, val connected: Boolean, val message: String? = null)

@Serializable
data class CliSessionList(val sessions: List<CliSession>, val providers: List<CliProviderState>)

@Serializable
data class CliSessionDetail(val session: CliSession, val output: String = "")

@Serializable
data class CliSessionAction(val action: String, val message: String? = null)

@Serializable
data class CliSessionActionResult(val accepted: Boolean)

@Serializable
data class SessionFolder(
    val path: String,
    @SerialName("project_title") val projectTitle: String? = null,
) {
    val name: String get() = projectTitle ?: path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { path }
}

/** A machine a new session can be asked for; [unavailable] says why not when it cannot. */
@Serializable
data class SessionComputer(
    @SerialName("host_id") val hostId: String? = null,
    val label: String? = null,
    @SerialName("is_server") val isServer: Boolean,
    /** Empty on another computer, which uses the agent picked in its own app. */
    val agents: List<String> = emptyList(),
    val folders: List<SessionFolder> = emptyList(),
    val unavailable: String? = null,
)

@Serializable
data class SessionComputers(val computers: List<SessionComputer>)

@Serializable
data class CliSessionStart(
    val prompt: String,
    val path: String,
    @SerialName("host_id") val hostId: String? = null,
    val provider: String? = null,
)

/** A CLI session on the server, or a run on another computer. */
@Serializable
data class CliSessionStarted(
    val provider: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("run_id") val runId: String? = null,
)
