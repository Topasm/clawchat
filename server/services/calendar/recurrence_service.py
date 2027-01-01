"""Recurrence service — RRULE parsing and occurrence expansion."""

import json
import re
from datetime import datetime, timedelta, timezone, tzinfo

from dateutil.rrule import rrulestr

from utils import match_timezone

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
