package com.clawchat.android.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RowTrackerTest {
    private val tracker = RowTracker<String>()

    private fun update(vararg rows: String) = tracker.update(rows.toList()) { it }

    private fun List<TrackedRow<String>>.names() = map { it.item }

    @Test
    fun `the first rows are simply there`() {
        assertTrue(update("a", "b").all { it.visibility.currentState && it.visibility.targetState })
    }

    @Test
    fun `a row that left keeps its place while it folds away`() {
        update("a", "b", "c")
        val rows = update("a", "c")
        assertEquals(listOf("a", "b", "c"), rows.names())
        assertEquals(listOf(true, false, true), rows.map { it.visibility.targetState })
    }

    @Test
    fun `neighbours that leave together keep their order`() {
        update("a", "b", "c", "d")
        assertEquals(listOf("a", "b", "c", "d"), update("d").names())
    }

    @Test
    fun `a new row unfolds`() {
        update("a")
        val added = update("a", "b").last()
        assertFalse(added.visibility.currentState)
        assertTrue(added.visibility.targetState)
    }

    @Test
    fun `a row that comes back is shown once`() {
        update("a", "b")
        update("a")
        val rows = update("a", "b")
        assertEquals(listOf("a", "b"), rows.names())
        assertTrue(rows.last().visibility.targetState)
    }
}
