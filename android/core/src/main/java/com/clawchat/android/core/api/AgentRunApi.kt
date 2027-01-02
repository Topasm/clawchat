package com.clawchat.android.core.api

import com.clawchat.android.core.data.model.AgentRun
import com.clawchat.android.core.data.model.AgentRunEvent
import com.clawchat.android.core.data.model.AgentRunPermissionRequest
import com.clawchat.android.core.data.model.AgentRunResumeRequest
import com.clawchat.android.core.data.model.AgentRunRetryRequest
import com.clawchat.android.core.data.model.CliSessionList
import com.clawchat.android.core.data.model.CliSessionDetail
import com.clawchat.android.core.data.model.CliSessionAction
import com.clawchat.android.core.data.model.CliSessionActionResult
import com.clawchat.android.core.data.model.CliSessionStart
import com.clawchat.android.core.data.model.CliSessionStarted
import com.clawchat.android.core.data.model.ExecutionHost
import com.clawchat.android.core.data.model.SessionComputers
import com.clawchat.android.core.network.ExpectedSessionScope
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Tag

/** Authenticated API used by the mobile run monitor and controls. */
interface AgentRunApi {
    @GET("api/cli-sessions")
    suspend fun listCliSessions(@Tag expectedScope: ExpectedSessionScope): CliSessionList

    @GET("api/cli-sessions/computers")
    suspend fun listSessionComputers(@Tag expectedScope: ExpectedSessionScope): SessionComputers

    @POST("api/cli-sessions")
    suspend fun startCliSession(
        @Body request: CliSessionStart,
        @Tag expectedScope: ExpectedSessionScope,
    ): CliSessionStarted

    @GET("api/cli-sessions/{provider}/{sessionId}")
    suspend fun getCliSession(@Path("provider") provider: String, @Path("sessionId") sessionId: String,
        @Tag expectedScope: ExpectedSessionScope): CliSessionDetail

    @POST("api/cli-sessions/{provider}/{sessionId}/actions")
    suspend fun controlCliSession(
        @Path("provider") provider: String,
        @Path("sessionId") sessionId: String,
        @Body request: CliSessionAction,
        @Tag expectedScope: ExpectedSessionScope,
    ): CliSessionActionResult

    @GET("api/execution-hosts")
    suspend fun listExecutionHosts(@Tag expectedScope: ExpectedSessionScope): List<ExecutionHost>

    @GET("api/runs")
    suspend fun listRuns(
        @Query("project_id") projectId: String? = null,
        @Query("status") status: String? = null,
        @Query("limit") limit: Int = 100,
    ): List<AgentRun>

    @GET("api/runs/{runId}")
    suspend fun getRun(@Path("runId") runId: String): AgentRun

    @GET("api/runs/{runId}/events")
    suspend fun listEvents(@Path("runId") runId: String): List<AgentRunEvent>

    @POST("api/runs/{runId}/cancel")
    suspend fun cancelRun(@Path("runId") runId: String): AgentRun

    @POST("api/runs/{runId}/retry")
    suspend fun retryRun(
        @Path("runId") runId: String,
        @Body request: AgentRunRetryRequest,
    ): AgentRun

    @POST("api/runs/{runId}/resume")
    suspend fun resumeRun(
        @Path("runId") runId: String,
        @Body request: AgentRunResumeRequest,
    ): AgentRun

    @POST("api/runs/{runId}/permission")
    suspend fun resolvePermission(
        @Path("runId") runId: String,
        @Body request: AgentRunPermissionRequest,
    ): AgentRun
}
