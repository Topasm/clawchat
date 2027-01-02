"""Calendar intents: create / query / update / delete an event."""

from __future__ import annotations

from datetime import date, datetime, time, timedelta, timezone, tzinfo

from sqlalchemy import select

from models.conversation import Conversation
from models.event import Event
from services.calendar import calendar_service, series_change
from services.calendar.recurrence_service import WEEKDAYS, series_zone
from services.tasks import todo_service
from services.chat.intent_handlers import (
    IntentContext,
    IntentHandlerDef,
    IntentReply,
    ask_which,
    match_by_title,
    register_intent_handler,
)
from services.chat.user_time import (
    as_local,
    end_of_day,
    format_local,
    parse_local,
    to_utc,
)

#: How far ahead "what's on my calendar" looks. Repeating events are expanded,
#: so an open-ended window would never stop.
UPCOMING_DAYS = 30
#: How far ahead to look for the next day of a series; covers a yearly one.
NEXT_REPEAT_DAYS = 366

_NO_TITLE = {
    "update": "Which event would you like to update? Please mention the event name.",
    "delete": "Which event would you like to delete? Please mention the event name.",
}


def _not_found(title: str) -> str:
    return f"I couldn't find an event matching '{title}'. Try checking your calendar first."


def _start_of_today(zone: tzinfo) -> datetime:
    return datetime.now(zone).replace(hour=0, minute=0, second=0, microsecond=0)


def _is_over(event: Event, zone: tzinfo) -> bool:
    today = _start_of_today(zone)
    if event.recurrence_rule:
        return event.recurrence_end is not None and as_local(event.recurrence_end, zone) < today
    return as_local(event.end_time or event.start_time, zone) < today


def _named_day(ctx: IntentContext, action: str) -> date | None:
    """The day the event is on now, when the user named one."""
    raw = ctx.params.get("start_time" if action == "delete" else "event_day")
    return parse_local(raw, ctx.zone).date() if raw else None


async def _start_on(ctx: IntentContext, event: Event, day: date) -> datetime | None:
    """When ``event``, or one of its repeats, starts on the user's ``day``."""
    midnight = datetime.combine(day, time.min, tzinfo=series_zone(event, ctx.zone))
    last_moment = datetime.combine(day, time.max, tzinfo=midnight.tzinfo)
    starts = await calendar_service.occurrence_starts(ctx.db, event, midnight, last_moment)
    return starts[0] if starts else None


async def _resolve_target(ctx: IntentContext, action: str):
    """Return ``(event, error_reply)`` — exactly one of the two is set.

    The whole calendar is searched. An event that is over is only meant when
    nothing of that name is still to come.
    """
    title = (ctx.params.get("title") or "").strip()
    if not title:
        return None, (_NO_TITLE[action], None)
    events = (await ctx.db.execute(select(Event).order_by(Event.start_time.asc()))).scalars().all()
    matches = match_by_title(events, title)
    matches = [event for event in matches if not _is_over(event, ctx.zone)] or matches
    # "Cancel Friday's team meeting": the day tells same-named events apart.
    day = _named_day(ctx, action)
    if day is not None and len(matches) > 1:
        matches = [event for event in matches if await _start_on(ctx, event, day)] or matches
    if not matches:
        return None, (_not_found(title), None)
    if len(matches) > 1:
        return None, ask_which(
            "event",
            action,
            title,
            matches,
            lambda event: f"{event.title} at {format_local(event.start_time, ctx.zone)}",
        )
    return matches[0], None


def _event_field(event, name: str):
    """Events come back as ORM rows or, for generated occurrences, as dicts."""
    return event[name] if isinstance(event, dict) else getattr(event, name)


async def _project_id_for(ctx: IntentContext) -> str | None:
    if not ctx.conversation_id:
        return None
    conversation = await ctx.db.get(Conversation, ctx.conversation_id)
    return conversation.project_id if conversation is not None else None


async def _create_deadline_task(
    ctx: IntentContext,
    title: str,
    day: datetime,
) -> IntentReply:
    """Turn a day with no clock time into the deadline it actually is.

    This workspace is task-oriented: a day on its own is something to finish
    by, not somewhere to be. Creating a midnight event instead would put an
    appointment on the calendar that nobody is going to attend.

    The deadline lands at the end of that day, the same as one picked on the
    calendar, so "by Friday" does not read as overdue for all of Friday.
    """
    due_date = end_of_day(day)
    todo = await todo_service.create_todo(
        ctx.db,
        title=title,
        description=ctx.params.get("description"),
        project_id=await _project_id_for(ctx),
        due_date=to_utc(due_date),
    )
    return (
        f"Created task: '{todo.title}', due {due_date.date()}.",
        {
            "action_type": "todo_created",
            "module": "todos",
            "todo_id": todo.id,
            "todo_title": todo.title,
        },
    )


async def create_event(ctx: IntentContext) -> IntentReply:
    params = ctx.params
    title = params.get("title", "Untitled event")
    start_time = params.get("start_time")
    if not start_time:
        return (
            f"I'd create event '{title}', but I need a start time. "
            "When should it be?",
            None,
        )
    start = parse_local(start_time, ctx.zone)
    if start.time() == time.min and not params.get("end_time"):
        return await _create_deadline_task(ctx, title, start)
    project_id = await _project_id_for(ctx)
    event = await calendar_service.create_event(
        ctx.db,
        title=title,
        description=params.get("description"),
        project_id=project_id,
        start_time=to_utc(start),
        end_time=(
            to_utc(parse_local(params["end_time"], ctx.zone))
            if params.get("end_time")
            else None
        ),
        location=params.get("location"),
    )
    return (
        f"Created event: '{event.title}' starting at {format_local(start, ctx.zone)}.",
        {"action_type": "event_created", "module": "events", "event_id": event.id, "event_title": event.title, "event_start_time": event.start_time.isoformat()},
    )


async def query_events(ctx: IntentContext) -> IntentReply:
    today = _start_of_today(ctx.zone)
    events, total = await calendar_service.get_events(
        ctx.db,
        start_after=today.astimezone(timezone.utc),
        start_before=(today + timedelta(days=UPCOMING_DAYS)).astimezone(timezone.utc),
        limit=5,
    )
    if not events:
        return f"You don't have any events in the next {UPCOMING_DAYS} days.", None
    lines = [f"You have {total} event(s) in the next {UPCOMING_DAYS} days:"]
    for e in events:
        st = _event_field(e, "start_time")
        t = _event_field(e, "title")
        lines.append(f"- {t} at {format_local(st, ctx.zone)}")
    if total > 5:
        lines.append(f"...and {total - 5} more.")
    return "\n".join(lines), None


def _has_clock(raw: object) -> bool:
    """Whether a classifier-supplied time says more than the day."""
    return len(str(raw)) > len("2027-01-01")


def _new_times(ctx: IntentContext, event: Event, start: datetime) -> dict:
    """The times to store once ``event``, now starting at ``start``, is moved.

    What the user left out stays: a day alone keeps the clock time, and a new
    start alone keeps the length.
    """
    new_start, new_end = ctx.params.get("start_time"), ctx.params.get("end_time")
    times: dict = {}
    moved = start
    if new_start:
        target = parse_local(new_start, ctx.zone)
        if _has_clock(new_start):
            moved = target
            if event.is_all_day:
                times["is_all_day"] = False
        else:
            clock = as_local(start, series_zone(event, ctx.zone))
            moved = datetime.combine(target.date(), clock.time(), tzinfo=clock.tzinfo)
        times["start_time"] = to_utc(moved)
    if new_end and _has_clock(new_end):
        times["end_time"] = to_utc(parse_local(new_end, ctx.zone))
    elif times.get("is_all_day") is False:
        times["end_time"] = None
    elif new_start and event.end_time:
        times["end_time"] = to_utc(moved + (event.end_time - event.start_time))
    return times


def _updated(text: str, event: Event) -> IntentReply:
    return text, {
        "action_type": "event_updated",
        "module": "events",
        "event_id": event.id,
        "event_title": event.title,
    }


async def _update_one_day(
    ctx: IntentContext, series: Event, day: date, details: dict
) -> IntentReply:
    start = await _start_on(ctx, series, day)
    if start is None:
        return (
            f"'{series.title}' isn't on {day}{await _next_start(ctx, series)}. "
            "I haven't changed anything.",
            None,
        )
    length = series.end_time - series.start_time if series.end_time else None
    times = {"start_time": start, "end_time": start + length if length else None}
    event = await calendar_service.move_occurrence(
        ctx.db,
        series.id,
        # Deleted days are stored as UTC dates, which may not be the user's day.
        start.date().isoformat(),
        **{**times, **_new_times(ctx, series, start), **details},
    )
    return _updated(
        f"Updated '{event.title}' on {day} only: it is now at "
        f"{_format_start(ctx, event, event.start_time)}. The other repeats stay.",
        event,
    )


_DAY_NAMES = (
    "Monday",
    "Tuesday",
    "Wednesday",
    "Thursday",
    "Friday",
    "Saturday",
    "Sunday",
)


def _repeat_days(ctx: IntentContext) -> set[int] | None:
    """The weekdays (0 = Monday) the series should repeat on, when the user said."""
    raw = ctx.params.get("repeat_days") or []
    names = raw.split(",") if isinstance(raw, str) else raw
    codes = {str(name).strip().upper()[:2] for name in names}
    return {WEEKDAYS.index(code) for code in codes if code in WEEKDAYS} or None


async def _which_repeats(ctx: IntentContext, series: Event) -> IntentReply:
    return (
        f"'{series.title}' repeats{await _next_start(ctx, series)}. I haven't changed anything. "
        "Please ask again with the day to change, the day to change it from, "
        "or say that every repeat should change.",
        None,
    )


async def _change_repeats(
    ctx: IntentContext, series: Event, day: date | None, details: dict
) -> IntentReply:
    """Change every repeat, or those from a day on: clock time, weekdays, details."""
    onward = ctx.params.get("repeat_scope") == "this_and_future"
    raw_start, raw_end = ctx.params.get("start_time"), ctx.params.get("end_time")
    current = await series_change.weekly_days(ctx.db, series, ctx.zone)
    weekdays = _repeat_days(ctx)
    clock = end_clock = None
    if raw_start:
        target = parse_local(raw_start, ctx.zone)
        if _has_clock(raw_start):
            clock = target.time().replace(second=0, microsecond=0)
        if day is None:
            # With no day named the classifier writes today's date.
            today = datetime.now(ctx.zone).date()
            if weekdays is None and not (
                target.date() == today or await _start_on(ctx, series, target.date())
            ):
                return await _which_repeats(ctx, series)
            day = target.date()
        elif weekdays is None and target.date() != day:
            # "Move every Friday's meeting to Monday": one weekday for another.
            old, new = day.weekday(), target.weekday()
            if current is not None:
                if old == new or (old not in current and len(current) > 1):
                    return await _which_repeats(ctx, series)
                weekdays = (current - {old} if old in current else set()) | {new}
            else:
                weekdays = {new}
    if raw_end and _has_clock(raw_end):
        end_clock = parse_local(raw_end, ctx.zone).time().replace(second=0, microsecond=0)
    if onward and day is None:
        return await _which_repeats(ctx, series)
    if weekdays is not None and current is None:
        return (
            f"'{series.title}' doesn't repeat by the week, so I can't change its weekday. "
            "I haven't changed anything. Please change how it repeats in the calendar.",
            None,
        )
    if series.is_all_day and (clock or end_clock):
        return (
            f"'{series.title}' lasts all day, so I can't give its repeats a clock time. "
            "I haven't changed anything.",
            None,
        )
    if weekdays == current:
        weekdays = None
    if not (weekdays or clock or end_clock or details):
        return f"'{series.title}' already repeats that way. I haven't changed anything.", None

    event = await series_change.change_series(
        ctx.db,
        series,
        zone=ctx.zone,
        from_day=day if onward else None,
        weekdays=weekdays,
        clock=clock,
        end_clock=end_clock,
        details=details,
    )
    if event is None:
        return f"'{series.title}' doesn't repeat after {day}. I haven't changed anything.", None
    now = []
    if weekdays:
        now.append("repeats on " + ", ".join(_DAY_NAMES[index] for index in sorted(weekdays)))
    if clock:
        now.append(f"starts at {clock:%H:%M}")
    what = f": it now {' and '.join(now)}" if now else ""
    if not onward:
        return _updated(f"Updated every '{event.title}'{what}.", event)
    first = _format_start(ctx, event, event.start_time)
    return _updated(
        f"Updated '{event.title}' from {first} on{what}. Earlier days stay.", event
    )


async def _update_series(ctx: IntentContext, series: Event, details: dict) -> IntentReply:
    """Change one day of a repeating event, the later ones or all, or ask which is meant."""
    scope = ctx.params.get("repeat_scope")
    day = _named_day(ctx, "update")
    if scope in ("all", "this_and_future"):
        return await _change_repeats(ctx, series, day, details)
    new_days = scope is None and _repeat_days(ctx) is not None
    if day is not None and not new_days:
        return await _update_one_day(ctx, series, day, details)
    timed = ctx.params.get("start_time") or ctx.params.get("end_time")
    if scope is None and not new_days and not timed:
        # A new place or note, with no day named, describes the series itself.
        return await _change_repeats(ctx, series, None, details)
    return await _which_repeats(ctx, series)


async def update_event(ctx: IntentContext) -> IntentReply:
    event, error = await _resolve_target(ctx, "update")
    if error is not None:
        return error
    params = ctx.params
    details = {key: params[key] for key in ("description", "location") if params.get(key)}
    new_end = params.get("end_time")
    new_days = (
        event.recurrence_rule and params.get("repeat_scope") != "this_only" and _repeat_days(ctx)
    )
    if not (details or new_days or params.get("start_time") or (new_end and _has_clock(new_end))):
        return f"I found '{event.title}', but I'm not sure what to change. What would you like to update?", None
    if event.recurrence_rule:
        return await _update_series(ctx, event, details)
    times = _new_times(ctx, event, as_local(event.start_time, timezone.utc))
    event = await calendar_service.update_event(ctx.db, event.id, **times, **details)
    return _updated(f"Updated event '{event.title}'.", event)


async def _next_start(ctx: IntentContext, event: Event) -> str:
    """", next on <day>" for a series that still has a day to come, else nothing."""
    now = datetime.now(timezone.utc)
    starts = await calendar_service.occurrence_starts(
        ctx.db, event, now, now + timedelta(days=NEXT_REPEAT_DAYS)
    )
    return f", next on {_format_start(ctx, event, starts[0])}" if starts else ""


def _format_start(ctx: IntentContext, event: Event, start: datetime) -> str:
    zone = series_zone(event, ctx.zone)
    return f"{as_local(start, zone).date()}" if event.is_all_day else format_local(start, zone)


async def _delete_from_series(ctx: IntentContext, event: Event) -> IntentReply | None:
    """Cancel part of a repeating event, or ask how much of it is meant.

    ``None`` means the whole series: only when the user said so and named no
    day, because deleting too much cannot be undone.
    """
    scope = ctx.params.get("repeat_scope")
    day = _named_day(ctx, "delete")
    if scope == "all" and day is None:
        return None
    if day is None or scope == "all":
        return (
            f"'{event.title}' repeats{await _next_start(ctx, event)}. I haven't deleted anything. "
            "Please ask again with the day to cancel, the day to stop repeating from, "
            "or 'the whole series' without a day.",
            None,
        )
    start = await _start_on(ctx, event, day)
    if start is None:
        return (
            f"'{event.title}' isn't on {day}{await _next_start(ctx, event)}. "
            "I haven't deleted anything.",
            None,
        )
    title, event_id = event.title, event.id
    when = _format_start(ctx, event, start)
    mode = "this_and_future" if scope == "this_and_future" else "this_only"
    # Deleted days are stored as UTC dates, which may not be the user's day.
    occurrence_date = start.date().isoformat()
    await calendar_service.delete_event_occurrence(ctx.db, event_id, occurrence_date, mode)
    return (
        f"Cancelled '{title}' from {when} on. Earlier days stay."
        if mode == "this_and_future"
        else f"Cancelled '{title}' on {when} only. The other repeats stay.",
        {
            "action_type": "event_days_cancelled",
            "module": "events",
            "event_id": event_id,
            "event_title": title,
            "occurrence_date": occurrence_date,
        },
    )


async def delete_event(ctx: IntentContext) -> IntentReply:
    event, error = await _resolve_target(ctx, "delete")
    if error is not None:
        return error
    if event.recurrence_rule:
        reply = await _delete_from_series(ctx, event)
        if reply is not None:
            return reply
    deleted_title = event.title
    deleted_id = event.id
    await calendar_service.delete_event(ctx.db, event.id)
    return (
        f"Deleted event '{deleted_title}'.",
        {"action_type": "event_deleted", "module": "events", "event_id": deleted_id, "event_title": deleted_title},
    )


def register() -> None:
    for intent, handler in (
        ("create_event", create_event),
        ("query_events", query_events),
        ("update_event", update_event),
        ("delete_event", delete_event),
    ):
        register_intent_handler(
            IntentHandlerDef(intent=intent, handle=handler, module_intent=True)
        )
