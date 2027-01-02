package com.clawchat.android.core.data.repository

import com.clawchat.android.core.api.AgentRunApi
import com.clawchat.android.core.data.SessionStore
import com.clawchat.android.core.data.WorkspaceMode
import com.clawchat.android.core.data.model.ExecutionHost
import com.clawchat.android.core.network.ApiResult
import com.clawchat.android.core.network.apiCall
import com.clawchat.android.core.network.workspaceNotConfigured
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** The machines registered with the workspace server. */
@Singleton
class ExecutionHostRepository @Inject constructor(
    private val api: AgentRunApi,
    private val sessionStore: SessionStore,
) {
    suspend fun listHosts(): ApiResult<List<ExecutionHost>> {
        val runtime = sessionStore.runtimeState.first()
        if (runtime.mode != WorkspaceMode.SERVER) return workspaceNotConfigured()
        val scope = runtime.activeServerRequestScope() ?: return workspaceNotConfigured()
        return apiCall { api.listExecutionHosts(scope) }
    }
}
