package com.clawchat.android.core.ui

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DueLabelTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private val today = LocalDate.of(2026, 10, 3)

    @Test
    fun `a server instant is read on the phone's calendar`() {
        assertEquals(
            DueMoment(LocalDate.of(2026, 10, 4), LocalTime.of(8, 30)),
            parseDueMoment("2026-10-03T23:30:00Z", seoul),
        )
    }

    @Test
    fun `the end of the day means no clock time`() {
        assertEquals(DueMoment(today, null), parseDueMoment("2026-10-03T14:59:59Z", seoul))
        assertEquals(DueMoment(today, null), parseDueMoment("2026-10-03", seoul))
    }

    @Test
    fun `text that is not a date has no moment`() {
        assertNull(parseDueMoment("soon", seoul))
    }

    @Test
    fun `a day is overdue only once it has passed`() {
        fun state(day: Int) = DueMoment(LocalDate.of(2026, 10, day), LocalTime.MIDNIGHT).state(today)
        assertEquals(DueState.Overdue, state(2))
        assertEquals(DueState.Today, state(3))
        assertEquals(DueState.Tomorrow, state(4))
        assertEquals(DueState.Later, state(5))
    }

    @Test
    fun `finished work is never coloured as late`() {
        assertEquals(ClawTone.Error, dueTone(DueState.Overdue))
        assertEquals(ClawTone.Default, dueTone(DueState.Overdue, completed = true))
    }
}
