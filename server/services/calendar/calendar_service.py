"""Async service layer for calendar event CRUD operations."""

import json
from datetime import date, datetime, timedelta, timezone, tzinfo

from icalendar import Alarm, Calendar, Event as ICalEvent, vRecur
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from domain.task import TaskStatus
from exceptions import NotFoundError
from models.event import Event
from models.project import Project
from models.todo import Todo
from services.calendar import calendar_sync_service
from services.calendar.recurrence_service import (
    WEEKDAYS,
    exceptions_at_new_time,
    first_occurrence_deleted,
    generate_occurrences,
    parse_rrule,
    rule_parts,
    rule_text,
    series_zone,
)
from services.notifications import schedule_settings
from utils import apply_model_updates, deserialize_tags, make_id, serialize_tags


async def get_events(
    db: AsyncSession,
    *,
    start_after: datetime | None = None,
    start_before: datetime | None = None,
    project_id: str | None = None,
    page: int = 1,
    limit: int = 50,
) -> tuple[list[Event | dict], int]:
    conditions = []
    if start_after is not None:
        conditions.append(Event.start_time >= start_after)
    if start_before is not None:
        conditions.append(Event.start_time <= start_before)
    if project_id is not None:
        conditions.append(Event.project_id == project_id)

    expanding = bool(start_after and start_before)

    if not expanding:
        # No range to expand into, so the database can do the paging.
        total = (await db.execute(select(func.count(Event.id)).where(*conditions))).scalar() or 0
        rows = (
            await db.execute(
                select(Event)
                .where(*conditions)
                .order_by(Event.start_time.asc(), Event.id.asc())
                .offset((page - 1) * limit)
                .limit(limit)
            )
        ).scalars().all()
        return list(rows), total

    # Occurrences are generated in memory, so they cannot be paged by the
    # database. Paging the stored rows alone appended the whole expansion to
    # every page, repeating occurrences and overrunning the limit. Build the
    # combined series first, then page it.
    results = await events_between(db, start_after, start_before, project_id=project_id)
    offset = (page - 1) * limit
    return results[offset : offset + limit], len(results)


async def events_between(
    db: AsyncSession,
    start_after: datetime,
    start_before: datetime,
    *,
    project_id: str | None = None,
) -> list[Event | dict]:
    """Every event starting between two moments, both included, oldest first.

    Repeats of recurring events come as dicts (see ``generate_occurrences``).
    """
    stored = select(Event).where(
        Event.start_time >= start_after, Event.start_time <= start_before
    )
    recurring = select(Event).where(Event.recurrence_rule.is_not(None))
    if project_id is not None:
        stored = stored.where(Event.project_id == project_id)
        recurring = recurring.where(Event.project_id == project_id)

    stored = stored.order_by(Event.start_time.asc(), Event.id.asc())
    results: list[Event | dict] = [
        event
        for event in (await db.execute(stored)).scalars()
        if not first_occurrence_deleted(event)
    ]
    zone = (await schedule_settings.load(db)).zone
    for series in (await db.execute(recurring)).scalars().all():
        results.extend(generate_occurrences(series, start_after, start_before, zone))
    results.sort(
        key=lambda item: item["start_time"] if isinstance(item, dict) else item.start_time
    )
    return results


async def occurrence_starts(
    db: AsyncSession, event: Event, start: datetime, end: datetime
) -> list[datetime]:
    """When ``event`` takes place between two aware moments, in UTC, oldest first.

    Deleted days are left out, and the first day of a series is included. The
    UTC date of a start is the ``occurrence_date`` that names it.
    """
    zone = (await schedule_settings.load(db)).zone
    starts = [item["start_time"] for item in generate_occurrences(event, start, end, zone)]
    if start <= _utc(event.start_time) <= end and not first_occurrence_deleted(event):
        starts.append(event.start_time)
    return sorted(_utc(moment) for moment in starts)


async def get_event(db: AsyncSession, event_id: str) -> Event:
    event = await db.get(Event, event_id)
    if not event:
        raise NotFoundError(f"Event {event_id} not found")
    return event


async def create_event(
    db: AsyncSession,
    *,
    title: str,
    description: str | None = None,
    project_id: str | None = None,
    start_time: datetime,
    end_time: datetime | None = None,
    location: str | None = None,
    is_all_day: bool = False,
    reminder_minutes: int | None = None,
    recurrence_rule: str | None = None,
    recurrence_end: datetime | None = None,
    recurrence_exceptions: list[date] | None = None,
    tags: list[str] | None = None,
) -> Event:
    if project_id is not None and await db.get(Project, project_id) is None:
        raise NotFoundError(f"Project {project_id} not found")
    event = Event(
        id=make_id("evt_"),
        title=title,
        description=description,
        project_id=project_id,
        start_time=start_time,
        end_time=end_time,
        location=location,
        is_all_day=is_all_day,
        reminder_minutes=reminder_minutes,
        recurrence_rule=recurrence_rule,
        recurrence_end=recurrence_end,
        recurrence_exceptions=(
            json.dumps([day.isoformat() for day in recurrence_exceptions])
            if recurrence_exceptions
            else None
        ),
        tags=serialize_tags(tags),
    )
    db.add(event)
    await db.flush()
    await calendar_sync_service.queue_push(db, event)
    return event


async def update_event(db: AsyncSession, event_id: str, **updates) -> Event:
    event = await get_event(db, event_id)
    calendar_sync_service.ensure_editable(event)
    if (
        "project_id" in updates
        and updates["project_id"] is not None
        and await db.get(Project, updates["project_id"]) is None
    ):
        raise NotFoundError(f"Project {updates['project_id']} not found")
    if event.recurrence_exceptions and updates.get("start_time") is not None:
        zone = (await schedule_settings.load(db)).zone
        event.recurrence_exceptions = exceptions_at_new_time(event, updates["start_time"], zone)
    apply_model_updates(event, updates)
    await db.flush()
    await calendar_sync_service.queue_push(db, event)
    return event


async def delete_event(db: AsyncSession, event_id: str) -> None:
    event = await get_event(db, event_id)
    calendar_sync_service.ensure_editable(event)
    await calendar_sync_service.queue_delete(db, event)
    await db.delete(event)
    await db.flush()


async def delete_event_occurrence(
    db: AsyncSession, event_id: str, occurrence_date: str, mode: str
) -> None:
    """Delete a recurring event occurrence.

    mode: 'this_only' — adds to exceptions list
          'this_and_future' — sets recurrence_end to this date
          'all' — deletes entire series
    """
    event = await get_event(db, event_id)
    calendar_sync_service.ensure_editable(event)

    if mode == "all":
        await calendar_sync_service.queue_delete(db, event)
        await db.delete(event)
        await db.flush()
        return

    if mode == "this_and_future":
        # recurrence_end is inclusive during expansion, so ending the series
        # exactly at the occurrence's date keeps that occurrence whenever it
        # starts at midnight -- every all-day event. End the series just before
        # the chosen date instead, which drops it at any time of day.
        occ_dt = datetime.fromisoformat(occurrence_date).replace(tzinfo=timezone.utc)
        event.recurrence_end = occ_dt - timedelta(microseconds=1)
        parts = rule_parts(event.recurrence_rule or "")
        if "COUNT" in parts:
            # A rule has a count or an end, never both, and exports leave the
            # end out next to a count. The new end comes first, so it replaces
            # the count -- unless the series was over by that day anyway.
            start = _utc(event.start_time).astimezone(
                series_zone(event, (await schedule_settings.load(db)).zone)
            )
            if parse_rrule(event.recurrence_rule, start, occ_dt, occ_dt + timedelta(days=1)):
                del parts["COUNT"]
                event.recurrence_rule = rule_text(parts)
        event.updated_at = datetime.now(timezone.utc)
        await db.flush()
        await calendar_sync_service.queue_push(db, event)
        return

    # mode == "this_only" — add to exceptions
    exceptions: list[str] = []
    if event.recurrence_exceptions:
        try:
            exceptions = json.loads(event.recurrence_exceptions)
        except (json.JSONDecodeError, TypeError):
            exceptions = []
    if occurrence_date not in exceptions:
        exceptions.append(occurrence_date)
    event.recurrence_exceptions = json.dumps(exceptions)
    event.updated_at = datetime.now(timezone.utc)
    await db.flush()
    await calendar_sync_service.queue_push(db, event)


async def move_occurrence(
    db: AsyncSession, event_id: str, occurrence_date: str, **changes
) -> Event:
    """Take one day out of a series and keep it as an event of its own, with ``changes``.

    ``changes`` must carry the new ``start_time`` and ``end_time``.
    """
    series = await get_event(db, event_id)
    await delete_event_occurrence(db, event_id, occurrence_date, "this_only")
    kept = {
        "title": series.title,
        "description": series.description,
        "project_id": series.project_id,
        "location": series.location,
        "is_all_day": series.is_all_day,
        "reminder_minutes": series.reminder_minutes,
        "tags": deserialize_tags(series.tags) or None,
    }
    return await create_event(db, **{**kept, **changes})


def _utc(moment: datetime) -> datetime:
    # SQLite hands back naive datetimes for values stored in UTC. Written as
    # is, they become floating times that each client reads as its own local
    # time, so stamp them UTC before they leave.
    return moment if moment.tzinfo else moment.replace(tzinfo=timezone.utc)


def _utc_weekdays(event: Event, days: list[str], zone: tzinfo) -> list[str]:
    """Weekdays picked on the user's calendar, as the UTC start we export needs them.

    Monday 08:00 in Seoul starts on a Sunday in UTC, so the exported rule has to
    say Sunday.
    """
    start = _utc(event.start_time)
    shift = (start.date() - start.astimezone(series_zone(event, zone)).date()).days
    return [
        WEEKDAYS[(WEEKDAYS.index(day) + shift) % 7] if day in WEEKDAYS else day
        for day in days
    ]


def event_to_vevent(
    event: Event, *, uid: str | None = None, zone: tzinfo = timezone.utc
) -> ICalEvent:
    """One ClawChat event as a VEVENT, for the feed and for calendar sync.

    ``zone`` is the user's, which the weekdays of a repeat are counted in.
    """
    vevent = ICalEvent()
    vevent.add("uid", uid or event.id)
    vevent.add("summary", event.title)
    vevent.add("dtstamp", datetime.now(timezone.utc))

    if event.is_all_day:
        vevent.add("dtstart", event.start_time.date())
        if event.end_time:
            vevent.add("dtend", event.end_time.date())
    else:
        vevent.add("dtstart", _utc(event.start_time))
        if event.end_time:
            vevent.add("dtend", _utc(event.end_time))

    if event.description:
        vevent.add("description", event.description)
    if event.location:
        vevent.add("location", event.location)

    if event.recurrence_rule:
        # recurrence_rule is stored as an RRULE string like "FREQ=WEEKLY;BYDAY=MO"
        params: dict[str, str | list[str]] = {}
        for part in event.recurrence_rule.removeprefix("RRULE:").split(";"):
            if "=" not in part:
                continue
            key, val = part.split("=", 1)
            # BYDAY etc. can have multiple values
            if key == "BYDAY":
                params[key] = _utc_weekdays(event, val.split(","), zone)
            elif "," in val:
                params[key] = val.split(",")
            else:
                params[key] = val
        if event.recurrence_end is not None and "COUNT" not in params:
            params["UNTIL"] = f"{_utc(event.recurrence_end):%Y%m%dT%H%M%SZ}"
        vevent.add("rrule", vRecur.from_ical(";".join(
            f"{key}={','.join(val) if isinstance(val, list) else val}"
            for key, val in params.items()
        )))

    if event.recurrence_exceptions:
        try:
            exception_dates = json.loads(event.recurrence_exceptions)
            for exc_date_str in exception_dates:
                exc_dt = datetime.fromisoformat(exc_date_str)
                if event.is_all_day:
                    vevent.add("exdate", exc_dt.date())
                else:
                    # Only the day is stored; readers match the exact start.
                    start = _utc(event.start_time)
                    vevent.add("exdate", datetime.combine(exc_dt.date(), start.timetz()))
        except (json.JSONDecodeError, TypeError):
            pass

    if event.reminder_minutes is not None:
        alarm = Alarm()
        alarm.add("action", "DISPLAY")
        alarm.add("description", f"Reminder: {event.title}")
        alarm.add("trigger", timedelta(minutes=-event.reminder_minutes))
        vevent.add_component(alarm)

    vevent.add("created", _utc(event.created_at))
    vevent.add("last-modified", _utc(event.updated_at))
    return vevent


async def export_events_ical(db: AsyncSession) -> str:
    """Export the calendar -- events and task deadlines -- as an iCalendar string.

    Events imported from a connected calendar are left out: whoever subscribes
    to this feed already has them in that calendar.
    """
    q = select(Event).where(Event.origin != "remote").order_by(Event.start_time.asc())
    rows = (await db.execute(q)).scalars().all()

    cal = Calendar()
    cal.add("prodid", "-//ClawChat//EN")
    cal.add("version", "2.0")
    cal.add("calscale", "GREGORIAN")

    zone = (await schedule_settings.load(db)).zone
    for event in rows:
        cal.add_component(event_to_vevent(event, zone=zone))

    for todo in await _open_deadlines(db):
        cal.add_component(_deadline_vevent(todo))

    return cal.to_ical().decode("utf-8")


async def _open_deadlines(db: AsyncSession) -> list[Todo]:
    """Tasks a subscriber still has to finish, oldest deadline first."""
    q = (
        select(Todo)
        .where(
            Todo.due_date.is_not(None),
            Todo.status.not_in([TaskStatus.COMPLETED.value, TaskStatus.CANCELLED.value]),
        )
        .order_by(Todo.due_date.asc())
    )
    return list((await db.execute(q)).scalars().all())


def _deadline_vevent(todo: Todo) -> ICalEvent:
    """A deadline as an all-day entry on the day it is due.

    Task-oriented workspaces still want deadlines to show up in whatever
    calendar the person actually looks at, and every client renders an all-day
    VEVENT. VTODO would be more literal, but Google and most subscription
    readers drop it, so the deadline would silently vanish.

    The entry sits on the due date rather than spanning from today, because a
    subscription is re-read for months and a span computed now would be wrong
    tomorrow.
    """
    vevent = ICalEvent()
    vevent.add("uid", todo.id)
    vevent.add("summary", todo.title)
    vevent.add("dtstamp", datetime.now(timezone.utc))
    vevent.add("dtstart", todo.due_date.date())
    vevent.add("categories", ["TASK"])
    if todo.description:
        vevent.add("description", todo.description)
    vevent.add("created", todo.created_at)
    vevent.add("last-modified", todo.updated_at)
    return vevent
