package com.clawchat.android.core.ui

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.clawchat.android.core.R
import com.clawchat.android.core.data.local.toStoredDueDate
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class DueState { Overdue, Today, Tomorrow, Later }

/** A deadline read on the phone's calendar. [time] is null when only the day was given. */
data class DueMoment(val date: LocalDate, val time: LocalTime?) {
    fun state(today: LocalDate): DueState = when {
        date < today -> DueState.Overdue
        date == today -> DueState.Today
        date == today.plusDays(1) -> DueState.Tomorrow
        else -> DueState.Later
    }
}

/**
 * Reads a bare day or a server instant. The server keeps a deadline without a
 * time as the end of its day, so 23:59 means "the day", as on the web.
 */
fun parseDueMoment(raw: String, zone: ZoneId = ZoneId.systemDefault()): DueMoment? {
    val date = runCatching { LocalDate.parse(raw.toStoredDueDate(zone)) }.getOrNull() ?: return null
    val time = runCatching { OffsetDateTime.parse(raw).atZoneSameInstant(zone).toLocalTime() }
        .recoverCatching { Instant.parse(raw).atZone(zone).toLocalTime() }
        .recoverCatching { LocalDateTime.parse(raw).toLocalTime() }
        .getOrNull()
        ?.takeUnless { it.hour == 23 && it.minute == 59 }
    return DueMoment(date, time)
}

/** What "today" is for due labels; screenshots pin it to their fixture's day. */
val LocalDueToday = compositionLocalOf<() -> LocalDate> { { LocalDate.now() } }

fun dueTone(state: DueState?, completed: Boolean = false): ClawTone = when {
    completed -> ClawTone.Default
    state == DueState.Overdue -> ClawTone.Error
    state == DueState.Today -> ClawTone.Primary
    state == DueState.Tomorrow -> ClawTone.Warning
    else -> ClawTone.Default
}

/**
 * "Today 3:00 PM", "Tomorrow", "Overdue" or "Oct 25", the words the web uses.
 * With [dateWhenOverdue] a late task names its day instead, for places that
 * already say it is late.
 */
@Composable
fun dueLabel(raw: String, dateWhenOverdue: Boolean = false): String {
    val due = parseDueMoment(raw) ?: return raw
    val today = LocalDueToday.current()
    val locale = LocalLocale.current.platformLocale
    val clock = due.time?.let {
        val skeleton = if (DateFormat.is24HourFormat(LocalContext.current)) "Hm" else "hm"
        " " + it.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale))
    }.orEmpty()
    val state = due.state(today)
    return when {
        state == DueState.Today -> stringResource(R.string.due_today) + clock
        state == DueState.Tomorrow -> stringResource(R.string.due_tomorrow) + clock
        state == DueState.Overdue && !dateWhenOverdue -> stringResource(R.string.due_overdue)
        else -> {
            val skeleton = if (due.date.year == today.year) "MMMd" else "yMMMd"
            due.date.format(
                DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale),
            ) + clock
        }
    }
}

/** A task's deadline, worded and coloured the same in every list. */
@Composable
fun ClawDueText(
    raw: String,
    modifier: Modifier = Modifier,
    completed: Boolean = false,
    dateWhenOverdue: Boolean = false,
) {
    Text(
        // A finished task is not late; it only had that day.
        text = dueLabel(raw, dateWhenOverdue = dateWhenOverdue || completed),
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = dueTone(parseDueMoment(raw)?.state(LocalDueToday.current()), completed).ink(),
    )
}

/** The same deadline as a button that changes it. */
@Composable
fun ClawDueInputChip(
    raw: String,
    onClick: () -> Unit,
    completed: Boolean = false,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    val tone = dueTone(parseDueMoment(raw)?.state(LocalDueToday.current()), completed)
    val colors = rememberClawToneColors(tone, MaterialTheme.colorScheme.surfaceContainerHigh)
    InputChip(
        selected = true,
        onClick = onClick,
        label = { Text(dueLabel(raw, dateWhenOverdue = true)) },
        trailingIcon = trailingIcon,
        shape = MaterialTheme.shapes.small,
        colors = InputChipDefaults.inputChipColors(
            selectedContainerColor = colors.container,
            selectedLabelColor = colors.onContainer,
            selectedTrailingIconColor = colors.onContainer,
        ),
        border = BorderStroke(1.dp, colors.outline),
    )
}
