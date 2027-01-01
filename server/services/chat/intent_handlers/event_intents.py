"""Calendar intents: create / query / update / delete an event."""

from __future__ import annotations

from datetime import datetime, time, timedelta, timezone, tzinfo

from sqlalchemy import select

from models.conversation import Conversation
from models.event import Event
from services.calendar import calendar_service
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
    if action == "delete" and len(matches) > 1 and ctx.params.get("start_time"):
        day = parse_local(ctx.params["start_time"], ctx.zone).date()
        matches = [
            event for event in matches if as_local(event.start_time, ctx.zone).date() == day
        ] or matches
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


async def update_event(ctx: IntentContext) -> IntentReply:
    event, error = await _resolve_target(ctx, "update")
    if error is not None:
        return error
    params = ctx.params
    updates = {}
    if params.get("description"):
        updates["description"] = params["description"]
    if params.get("start_time"):
        updates["start_time"] = to_utc(parse_local(params["start_time"], ctx.zone))
    if params.get("end_time"):
        updates["end_time"] = to_utc(parse_local(params["end_time"], ctx.zone))
    if params.get("location"):
        updates["location"] = params["location"]
    if not updates:
        return f"I found '{event.title}', but I'm not sure what to change. What would you like to update?", None
    event = await calendar_service.update_event(ctx.db, event.id, **updates)
    return (
        f"Updated event '{event.title}'.",
        {"action_type": "event_updated", "module": "events", "event_id": event.id, "event_title": event.title},
    )


async def delete_event(ctx: IntentContext) -> IntentReply:
    event, error = await _resolve_target(ctx, "delete")
    if error is not None:
        return error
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
