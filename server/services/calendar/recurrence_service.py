"""Recurrence service — RRULE parsing and occurrence expansion."""

import json
import re
from collections.abc import Callable
from datetime import date, datetime, time, timedelta, timezone, tzinfo

from dateutil.rrule import rrulestr

from utils import match_timezone

WEEKDAYS = ("MO", "TU", "WE", "TH", "FR", "SA", "SU")

_UNTIL = re.compile(r"UNTIL=(\d{8})(T\d{6})?Z?", re.IGNORECASE)


def _align_until(rule_string: str, dtstart: datetime) -> str:
    """Write UNTIL in the same awareness as *dtstart*, which dateutil insists on.

    Clients send ``UNTIL=...Z`` while SQLite returns the start naive (in UTC);
    left alone the rule is refused and every repeat disappears. A day without a
    time means through the end of that day where the series lives.
    """

    def aligned(match: re.Match) -> str:
        day, clock = match[1], match[2]
        if dtstart.tzinfo is None:
            return f"UNTIL={day}{clock or 'T235959'}"
        if clock:
            return f"UNTIL={day}{clock}Z"
        end = datetime.strptime(f"{day}T235959", "%Y%m%dT%H%M%S").replace(tzinfo=dtstart.tzinfo)
        return f"UNTIL={end.astimezone(timezone.utc):%Y%m%dT%H%M%SZ}"

    return _UNTIL.sub(aligned, rule_string)


def rule_parts(rule_string: str) -> dict[str, str]:
    """A stored rule as its fields, e.g. ``{"FREQ": "WEEKLY", "BYDAY": "MO"}``."""
    fields = rule_string.upper().removeprefix("RRULE:").split(";")
    return dict(field.split("=", 1) for field in fields if "=" in field)


def rule_text(parts: dict[str, str]) -> str:
    return "RRULE:" + ";".join(f"{key}={value}" for key, value in parts.items())


def series_zone(event, zone: tzinfo) -> tzinfo:
    """The zone whose calendar a rule is read in: "every Monday" is the user's Monday.

    An all-day event sits on midnight UTC of its day, so its weekdays are UTC's.
    """
    start = event.start_time
    if event.is_all_day and (start.hour, start.minute) == (0, 0):
        return timezone.utc
    return zone


def parse_rrule(rule_string: str, dtstart: datetime, range_start: datetime, range_end: datetime) -> list[datetime]:
    """Parse an RRULE string and return occurrence datetimes within the given range."""
    try:
        rule = rrulestr(_align_until(rule_string, dtstart), dtstart=dtstart)
        return list(rule.between(range_start, range_end, inc=True))
    except (ValueError, TypeError):
        return []


def _exception_dates(event) -> set[str]:
    if not event.recurrence_exceptions:
        return set()
    try:
        return set(json.loads(event.recurrence_exceptions))
    except (json.JSONDecodeError, TypeError):
        return set()


def moved_utc_day(
    stored: date,
    old_clock: time,
    new_clock: time,
    zone: tzinfo,
    move_day: Callable[[date], date | None] = lambda day: day,
) -> date | None:
    """The UTC date that names a repeat, after its clock time or its day changed.

    Another clock time can put the same day of the user's calendar on another
    UTC date. ``move_day`` says where a day of that calendar goes, or ``None``
    when it is no longer in the series.
    """

    def utc_date(day: date, clock: time) -> date:
        return datetime.combine(day, clock, tzinfo=zone).astimezone(timezone.utc).date()

    nearby = (stored + timedelta(days=shift) for shift in (0, 1, -1))
    local_day = next((day for day in nearby if utc_date(day, old_clock) == stored), stored)
    moved = move_day(local_day)
    return utc_date(moved, new_clock) if moved is not None else None


def deleted_days(event) -> list[date]:
    """The deleted days stored with a series, as UTC dates."""
    return [date.fromisoformat(stored[:10]) for stored in _exception_dates(event)]


def exceptions_at_new_time(event, new_start: datetime, zone: tzinfo) -> str | None:
    """The stored deleted days, once the series starts at the clock time of ``new_start``.

    Left alone, a deleted day could come back (see ``moved_utc_day``).
    """
    local_zone = series_zone(event, zone)

    def local_clock(moment: datetime) -> time:
        aware = moment if moment.tzinfo else moment.replace(tzinfo=timezone.utc)
        return aware.astimezone(local_zone).time()

    clocks = local_clock(event.start_time), local_clock(new_start)
    moved = {moved_utc_day(day, *clocks, local_zone).isoformat() for day in deleted_days(event)}
    return json.dumps(sorted(moved)) if moved else None


def first_occurrence_deleted(event) -> bool:
    """True when the series' own first day was deleted, which leaves its row in place."""
    if not event.recurrence_rule:
        return False
    if event.start_time.date().isoformat() in _exception_dates(event):
        return True
    end = event.recurrence_end
    return end is not None and match_timezone(end, event.start_time) < event.start_time


def generate_occurrences(
    event, range_start: datetime, range_end: datetime, zone: tzinfo = timezone.utc
) -> list[dict]:
    """Expand a recurring event into virtual occurrence dicts within the range.

    Each returned dict has the same shape as EventResponse fields plus
    `is_occurrence=True` and `occurrence_date` (ISO date string, counted in UTC
    like the deleted days stored with the series). The rule is read on the
    calendar of ``zone``, the user's own.
    """
    if not event.recurrence_rule:
        return []

    exceptions = _exception_dates(event)

    # SQLite may return naive datetimes even for timezone-aware columns. Match
    # the query range to the series timezone before dateutil comparisons.
    series_start = event.start_time
    aligned_start = match_timezone(range_start, series_start)
    effective_end = match_timezone(range_end, series_start)
    recurrence_end = (
        match_timezone(event.recurrence_end, series_start)
        if event.recurrence_end
        else None
    )
    if recurrence_end and recurrence_end < effective_end:
        effective_end = recurrence_end

    def local(moment: datetime) -> datetime:
        aware = moment if moment.tzinfo else moment.replace(tzinfo=timezone.utc)
        return aware.astimezone(series_zone(event, zone))

    dates = [
        match_timezone(moment.astimezone(timezone.utc), series_start)
        for moment in parse_rrule(
            event.recurrence_rule, local(series_start), local(aligned_start), local(effective_end)
        )
    ]

    # Compute event duration for end_time calculation
    duration = timedelta(0)
    if event.end_time:
        duration = event.end_time - event.start_time

    occurrences = []
    for dt in dates:
        date_key = dt.date().isoformat()
        if date_key in exceptions:
            continue

        # Skip the original event date — it's already returned as the base event
        if dt == event.start_time:
            continue

        occ = {
            "id": event.id,
            "project_id": event.project_id,
            "title": event.title,
            "description": event.description,
            "start_time": dt,
            "end_time": dt + duration if duration else None,
            "location": event.location,
            "is_all_day": event.is_all_day,
            "reminder_minutes": event.reminder_minutes,
            "recurrence_rule": event.recurrence_rule,
            "recurrence_end": event.recurrence_end,
            "is_occurrence": True,
            "occurrence_date": date_key,
            "recurring_event_id": event.id,
            "tags": event.tags,
            "created_at": event.created_at,
            "updated_at": event.updated_at,
        }
        occurrences.append(occ)

    return occurrences
