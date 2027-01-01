package com.clawchat.android.core.data.repository

import com.clawchat.android.core.api.ClawChatApi
import com.clawchat.android.core.data.SessionStore
import com.clawchat.android.core.data.WorkspaceMode
import com.clawchat.android.core.data.local.DeviceZoneProvider
import com.clawchat.android.core.data.local.EventDao
import com.clawchat.android.core.data.local.LocalEventDao
import com.clawchat.android.core.data.local.LocalTodoDao
import com.clawchat.android.core.data.local.TodoDao
import com.clawchat.android.core.data.local.cachedDayStart
import com.clawchat.android.core.data.local.toEntity
import com.clawchat.android.core.data.local.toModel
import com.clawchat.android.core.data.local.toStoredDueDate
import com.clawchat.android.core.data.model.BriefingResponse
import com.clawchat.android.core.data.model.Event
import com.clawchat.android.core.data.model.TodayResponse
import com.clawchat.android.core.data.model.TodaySuggestion
import com.clawchat.android.core.data.model.TodaySuggestionList
import com.clawchat.android.core.data.model.TodaySuggestionSettings
import com.clawchat.android.core.data.model.Todo
import com.clawchat.android.core.network.ApiResult
import com.clawchat.android.core.network.apiCall
import com.clawchat.android.core.network.workspaceNotConfigured
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the device can still show for today with no server reachable. Empty
 * when nothing has been synced yet.
 */
data class CachedToday(
    val todayTodos: List<Todo> = emptyList(),
    val overdueTodos: List<Todo> = emptyList(),
    val todayEvents: List<Event> = emptyList(),
) {
    val isEmpty: Boolean
        get() = todayTodos.isEmpty() && overdueTodos.isEmpty() && todayEvents.isEmpty()
}

interface TodayRepository {
    suspend fun getToday(): ApiResult<TodayResponse>
    suspend fun getBriefing(): ApiResult<BriefingResponse>

    /** What the calendar suggests; a device-only workspace has no calendar to read. */
    suspend fun getSuggestions(): ApiResult<TodaySuggestionList> = ApiResult.Success(TodaySuggestionList())

    /** [answer] is accept, dismiss, or undo. */
    suspend fun answerSuggestion(id: String, answer: String): ApiResult<TodaySuggestion> =
        ApiResult.Error("Suggestions require a server")

    /** Whether exam and deadline tasks are added without asking; returns what the server kept. */
    suspend fun setSuggestionAutoAdd(enabled: Boolean): ApiResult<Boolean> =
        ApiResult.Error("Suggestions require a server")

    /** Replays the last synced day so an offline launch is not a blank screen. */
    suspend fun getCachedToday(today: LocalDate = LocalDate.now()): CachedToday
}

@Singleton
class TodayRepositoryImpl @Inject constructor(
    private val api: ClawChatApi,
    private val todoDao: TodoDao,
    private val eventDao: EventDao,
    private val localTodoDao: LocalTodoDao,
    private val localEventDao: LocalEventDao,
    private val sessionStore: SessionStore,
    private val deviceZoneProvider: DeviceZoneProvider,
) : TodayRepository {

    override suspend fun getToday(): ApiResult<TodayResponse> {
        val runtimeState = currentRuntimeState()
        val zoneId = deviceZoneProvider.current()
        val day = LocalDate.now(zoneId)
        when (runtimeState.mode) {
            WorkspaceMode.UNCONFIGURED -> return workspaceNotConfigured()
            WorkspaceMode.SERVER -> Unit
            WorkspaceMode.LOCAL -> {
                val local = getLocalToday(day, zoneId)
                return ApiResult.Success(
                    TodayResponse(
                        todayTodos = local.todayTodos,
                        overdueTodos = local.overdueTodos,
                        todayEvents = local.todayEvents,
                        inboxCount = localTodoDao.countOpenInbox(),
                    ),
                )
            }
        }
        val workspaceKey = runtimeState.workspaceKey?.takeIf(String::isNotBlank)
            ?: return workspaceNotConfigured()
        val expectedScope = runtimeState.activeServerRequestScope()
            ?: return workspaceNotConfigured()
        val utcOffsetMinutes = zoneId.rules.getOffset(Instant.now()).totalSeconds / 60
        val result = apiCall {
            api.getToday(day.toString(), utcOffsetMinutes, expectedScope)
        }
        if (result is ApiResult.Success) {
            val today = result.data
            val fromInclusive = day.cachedDayStart(zoneId)
            val toExclusive = day.plusDays(1).cachedDayStart(zoneId)
            todoDao.upsertAll(
                (today.todayTodos + today.overdueTodos).map { it.toEntity(workspaceKey) },
            )
            // Scoped to today so this does not clear the range the calendar
            // cached, while still dropping an event that was deleted upstream.
            eventDao.replaceRange(
                workspaceKey,
                fromInclusive,
                toExclusive,
                today.todayEvents.map { it.toEntity(workspaceKey) },
            )
        }
        return result
    }

    override suspend fun getBriefing(): ApiResult<BriefingResponse> {
        val runtimeState = currentRuntimeState()
        return when (runtimeState.mode) {
            WorkspaceMode.UNCONFIGURED -> workspaceNotConfigured()
            WorkspaceMode.LOCAL -> ApiResult.Error("AI briefing requires a server")
            WorkspaceMode.SERVER -> {
                val expectedScope = runtimeState.activeServerRequestScope()
                    ?: return workspaceNotConfigured()
                apiCall { api.getBriefing(expectedScope) }
            }
        }
    }

    override suspend fun getSuggestions(): ApiResult<TodaySuggestionList> {
        val runtimeState = currentRuntimeState()
        if (runtimeState.mode != WorkspaceMode.SERVER) return ApiResult.Success(TodaySuggestionList())
        val expectedScope = runtimeState.activeServerRequestScope() ?: return workspaceNotConfigured()
        return apiCall { api.getTodaySuggestions(expectedScope) }
    }

    override suspend fun answerSuggestion(id: String, answer: String): ApiResult<TodaySuggestion> {
        val runtimeState = currentRuntimeState()
        if (runtimeState.mode != WorkspaceMode.SERVER) return ApiResult.Error("Suggestions require a server")
        val expectedScope = runtimeState.activeServerRequestScope() ?: return workspaceNotConfigured()
        return apiCall { api.answerTodaySuggestion(id, answer, expectedScope) }
    }

    override suspend fun setSuggestionAutoAdd(enabled: Boolean): ApiResult<Boolean> {
        val runtimeState = currentRuntimeState()
        if (runtimeState.mode != WorkspaceMode.SERVER) return ApiResult.Error("Suggestions require a server")
        val expectedScope = runtimeState.activeServerRequestScope() ?: return workspaceNotConfigured()
        return when (
            val result = apiCall {
                api.updateTodaySuggestionSettings(TodaySuggestionSettings(enabled), expectedScope)
            }
        ) {
            is ApiResult.Success -> ApiResult.Success(result.data.autoAdd)
            is ApiResult.Error -> result
            ApiResult.Loading -> ApiResult.Loading
        }
    }

    override suspend fun getCachedToday(today: LocalDate): CachedToday {
        val runtimeState = currentRuntimeState()
        when (runtimeState.mode) {
            WorkspaceMode.UNCONFIGURED -> return CachedToday()
            WorkspaceMode.LOCAL -> return getLocalToday(today, deviceZoneProvider.current())
            WorkspaceMode.SERVER -> Unit
        }

        val zoneId = deviceZoneProvider.current()
        val workspaceKey = runtimeState.workspaceKey?.takeIf(String::isNotBlank)
            ?: return CachedToday()
        // Deadlines are cached in UTC, whose date can be a day off from the one
        // here, so read a day further and sort them by the day they fall on here.
        // The server owns the real bucketing; offline, the due date is all the
        // device has to separate what is due today from what is already late.
        val due = todoDao.getOpenDueBefore(workspaceKey, today.plusDays(2).toString())
            .map { it.toModel() }
            .groupBy { todo ->
                runCatching { todo.dueDate?.toStoredDueDate(zoneId) }.getOrNull()
                    ?.compareTo(today.toString())?.coerceIn(-1, 1)
            }
        return CachedToday(
            todayTodos = due[0].orEmpty(),
            overdueTodos = due[-1].orEmpty(),
            todayEvents = eventDao.getBetween(
                workspaceKey,
                today.cachedDayStart(zoneId),
                today.plusDays(1).cachedDayStart(zoneId),
            ).map { it.toModel() },
        )
    }

    private suspend fun getLocalToday(today: LocalDate, zoneId: ZoneId): CachedToday {
        val boundary = today.toString()
        val tomorrow = today.plusDays(1).toString()
        val open = localTodoDao.getOpenDueBefore(tomorrow).map { it.toModel() }
        val (dueToday, overdue) = open.partition { todo ->
            todo.dueDate?.take(boundary.length) == boundary
        }
        val inProgressOutsideToday = localTodoDao
            .getInProgressOutside(boundary, tomorrow)
            .map { it.toModel() }
        val fromInclusive = today.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val toExclusive = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return CachedToday(
            todayTodos = (dueToday + inProgressOutsideToday).distinctBy(Todo::id),
            overdueTodos = overdue,
            todayEvents = localEventDao.getBetween(fromInclusive, toExclusive).map { it.toModel() },
        )
    }

    private suspend fun currentRuntimeState() = sessionStore.runtimeState.first()

}
