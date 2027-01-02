"""Changing a repeating event: every repeat, or the ones from a day on.

A change "from a day on" ends the stored series before that day and keeps the
rest as a series of its own, so earlier days stay as they were. What belongs to
single days (deleted ones, the last one) moves along with the repeats.
"""

from __future__ import annotations

import json
from collections.abc import Callable
from datetime import date, datetime, time, timedelta, timezone, tzinfo

from sqlalchemy.ext.asyncio import AsyncSession

from models.event import Event
from services.calendar import calendar_service
from services.calendar.recurrence_service import (
    WEEKDAYS,
    deleted_days,
    moved_utc_day,
    parse_rrule,
    rule_parts,
    rule_text,
    series_zone,
)
from services.notifications import schedule_settings
from utils import deserialize_tags

#: How far past the named day to look for the next repeat; covers a yearly one.
NEXT_REPEAT_DAYS = 366


def _utc(moment: datetime) -> datetime:
    return moment.replace(tzinfo=timezone.utc) if moment.tzinfo is None else moment.astimezone(timezone.utc)


def _end_of_day(day: date, zone: tzinfo) -> datetime:
    return datetime.combine(day, time(23, 59, 59), tzinfo=zone).astimezone(timezone.utc)


def _days_ahead(moment: datetime, rule_zone: tzinfo, user_zone: tzinfo) -> int:
    """How many days the rule's calendar is ahead of the user's at ``moment``."""
    return (moment.astimezone(rule_zone).date() - moment.astimezone(user_zone).date()).days


def _weekly_days(
    parts: dict[str, str], moment: datetime, rule_zone: tzinfo, user_zone: tzinfo
) -> set[int] | None:
    if parts.get("FREQ") != "WEEKLY":
        return None
    named = [day for day in parts.get("BYDAY", "").split(",") if day in WEEKDAYS]
    if not named:
        return {moment.astimezone(user_zone).weekday()}
    ahead = _days_ahead(moment, rule_zone, user_zone)
    return {(WEEKDAYS.index(day) - ahead) % 7 for day in named}


async def weekly_days(db: AsyncSession, event: Event, zone: tzinfo) -> set[int] | None:
    """The weekdays (0 = Monday) ``event`` repeats on for a user in ``zone``.

    ``None`` when it does not repeat by the week.
    """
    rule_zone = (await schedule_settings.load(db)).zone
    return _weekly_days(
        rule_parts(event.recurrence_rule or ""),
        _utc(event.start_time),
        series_zone(event, rule_zone),
        series_zone(event, zone),
    )


def _day_mover(old: set[int], new: set[int], extra: int) -> Callable[[date], date | None]:
    """Where a day of the series goes when its weekdays change from ``old`` to ``new``.

    Only a weekday swapped for one other has a place to go; the days of a
    weekday that is dropped are gone (``None``).
    """
    removed, added = old - new, new - old

    def move(day: date) -> date | None:
        if day.weekday() not in removed:
            return day
        if len(removed) == len(added) == 1:
            return day + timedelta(days=min(added) - min(removed) + extra)
        return None

    return move


async def change_series(
    db: AsyncSession,
    event: Event,
    *,
    zone: tzinfo,
    from_day: date | None = None,
    weekdays: set[int] | None = None,
    clock: time | None = None,
    end_clock: time | None = None,
    details: dict | None = None,
) -> Event | None:
    """Apply a change to every repeat, or to those from ``from_day`` on.

    Days and clock times are the user's, in ``zone``. ``weekdays`` is the whole
    new set (0 = Monday) and needs a weekly rule. Returns the event that carries
    the change -- a new one when earlier repeats stay behind -- or ``None`` when
    nothing repeats from ``from_day`` on.
    """
    details = details or {}
    series_start = _utc(event.start_time)
    user_zone = series_zone(event, zone)
    rule_zone = series_zone(event, (await schedule_settings.load(db)).zone)

    # The first repeat that changes, and whether any before it stays.
    anchor, splits = series_start, False
    if from_day is not None:
        midnight = datetime.combine(from_day, time.min, tzinfo=user_zone)
        upcoming = await calendar_service.occurrence_starts(
            db, event, midnight, midnight + timedelta(days=NEXT_REPEAT_DAYS)
        )
        if not upcoming:
            return None
        anchor = upcoming[0]
        splits = anchor > series_start and bool(
            await calendar_service.occurrence_starts(
                db, event, series_start, anchor - timedelta(microseconds=1)
            )
        )
    if not splits and weekdays is None and clock is None and end_clock is None:
        return await calendar_service.update_event(db, event.id, **details)

    parts = rule_parts(event.recurrence_rule or "")
    old_first = anchor.astimezone(user_zone)
    old_days = _weekly_days(parts, anchor, rule_zone, user_zone)
    new_days = old_days if weekdays is None or old_days is None else weekdays

    # The new first day stays in the same week, so "every other week" keeps its
    # weeks, unless that week has no such day left.
    first_day, extra = old_first.date(), 0
    if old_days is not None and new_days != old_days:
        monday = first_day - timedelta(days=first_day.weekday())
        in_week = [monday + timedelta(days=day) for day in sorted(new_days)]
        left = [day for day in in_week if day >= (from_day or first_day)]
        if not left:
            extra = 7 * int(parts.get("INTERVAL", "1"))
        first_day = left[0] if left else in_week[0] + timedelta(days=extra)
    new_first = datetime.combine(first_day, clock or old_first.time(), tzinfo=user_zone)
    move_day = _day_mover(old_days or set(), new_days or set(), extra)

    if old_days is not None:
        ahead = _days_ahead(new_first, rule_zone, user_zone)
        if new_days != old_days or (
            "BYDAY" in parts and ahead != _days_ahead(anchor, rule_zone, user_zone)
        ):
            parts["BYDAY"] = ",".join(WEEKDAYS[day] for day in sorted((d + ahead) % 7 for d in new_days))

    if "COUNT" in parts and anchor > series_start:
        done = parse_rrule(
            event.recurrence_rule,
            series_start.astimezone(rule_zone),
            series_start.astimezone(rule_zone),
            (anchor - timedelta(microseconds=1)).astimezone(rule_zone),
        )
        parts["COUNT"] = str(max(1, int(parts["COUNT"]) - len(done)))
    if "UNTIL" in parts:
        until = datetime.fromisoformat(parts["UNTIL"].removesuffix("Z"))
        last = until.date() if "T" not in parts["UNTIL"] else _utc(until).astimezone(rule_zone).date()
        parts["UNTIL"] = f"{_end_of_day(move_day(last) or last, rule_zone):%Y%m%dT%H%M%SZ}"

    def moved(stored: date, move: Callable[[date], date | None]) -> date | None:
        return moved_utc_day(stored, old_first.time(), new_first.time(), user_zone, move)

    end = _utc(event.recurrence_end) if event.recurrence_end else None
    if end is not None and end.microsecond:
        # Cut just before the UTC day of a repeat: that repeat is still the
        # first one missing. Among several weekdays its neighbours decide, so
        # there the day stays.
        missing = (end + timedelta(microseconds=1)).date()
        single = old_days is not None and len(old_days) == 1
        cut = (moved(missing, move_day) if single else None) or moved(missing, lambda day: day)
        end = datetime.combine(cut, time.min, tzinfo=timezone.utc) - timedelta(microseconds=1)
    elif end is not None:
        last = end.astimezone(rule_zone).date()
        end = _end_of_day(move_day(last) or last, rule_zone)

    exceptions = sorted(
        {
            day
            for stored in deleted_days(event)
            if stored >= anchor.date() and (day := moved(stored, move_day)) is not None
        }
    )

    start_utc = new_first.astimezone(timezone.utc)
    if end_clock is not None:
        new_end = datetime.combine(first_day, end_clock, tzinfo=user_zone)
        if end_clock <= new_first.time():
            new_end += timedelta(days=1)
        end_utc = new_end.astimezone(timezone.utc)
    else:
        end_utc = start_utc + (event.end_time - event.start_time) if event.end_time else None
    timing = {
        "start_time": start_utc,
        "end_time": end_utc,
        "recurrence_rule": rule_text(parts),
        "recurrence_end": end,
    }

    if not splits:
        stored = json.dumps([day.isoformat() for day in exceptions]) if exceptions else None
        return await calendar_service.update_event(
            db, event.id, **timing, recurrence_exceptions=stored, **details
        )
    kept = {
        "title": event.title,
        "description": event.description,
        "project_id": event.project_id,
        "location": event.location,
        "is_all_day": event.is_all_day,
        "reminder_minutes": event.reminder_minutes,
        "tags": deserialize_tags(event.tags) or None,
    }
    await calendar_service.delete_event_occurrence(
        db, event.id, anchor.date().isoformat(), "this_and_future"
    )
    return await calendar_service.create_event(
        db, **{**kept, **timing, "recurrence_exceptions": exceptions, **details}
    )
