package com.clawchat.android.core.data.repository

import com.clawchat.android.core.data.model.PaginatedResponse
import com.clawchat.android.core.data.model.Todo
import com.clawchat.android.core.network.ApiResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ListAllTodosTest {
    private val repository = mockk<TodoRepository>()

    private fun page(number: Int) = mapOf("status" to "pending", "limit" to "1000", "page" to "$number")

    private fun todos(ids: Iterable<Int>) = ids.map { Todo(id = "$it", title = "Task $it") }

    @Test
    fun `reads every page and keeps a task that moved between pages once`() = runTest {
        coEvery { repository.listTodos(page(1)) } returns
            ApiResult.Success(PaginatedResponse(todos(1..1000), total = 1200))
        coEvery { repository.listTodos(page(2)) } returns
            ApiResult.Success(PaginatedResponse(todos(1000..1200), total = 1200))

        val result = repository.listAllTodos(mapOf("status" to "pending"))

        val items = (result as ApiResult.Success).data.items
        assertEquals((1..1200).map(Int::toString), items.map(Todo::id))
        coVerify(exactly = 2) { repository.listTodos(any()) }
    }

    @Test
    fun `a failed page fails the whole list instead of looking complete`() = runTest {
        coEvery { repository.listTodos(page(1)) } returns
            ApiResult.Success(PaginatedResponse(todos(1..1000), total = 1200))
        coEvery { repository.listTodos(page(2)) } returns ApiResult.Error("offline")

        assertEquals(
            ApiResult.Error("offline"),
            repository.listAllTodos(mapOf("status" to "pending")),
        )
    }
}
