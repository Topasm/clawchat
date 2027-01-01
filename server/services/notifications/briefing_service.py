"""Async service for generating daily briefings."""

import logging
from datetime import date, datetime, time, timedelta, timezone, tzinfo
from types import SimpleNamespace

from sqlalchemy import func, or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from domain.task import TaskStatus
from exceptions import AIUnavailableError
from models.agent_task import AgentTask
from models.todo import Todo
from services.ai.ai_service import AIService
from services.calendar import calendar_service
from services.notifications import schedule_settings
from utils import parse_json_object

logger = logging.getLogger(__name__)


def _in_zone(moment: datetime, zone: tzinfo) -> datetime:
    """``moment`` on the wall clock of ``zone``; a naive value is a UTC instant."""
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=timezone.utc)
    return moment.astimezone(zone)


async def _events(db: AsyncSession, start: datetime, end: datetime) -> list:
    """Events between two moments; repeats, which come as dicts, read like rows."""
    rows = await calendar_service.events_between(db, start, end)
    return [SimpleNamespace(**row) if isinstance(row, dict) else row for row in rows]


async def gather_briefing_data(
    db: AsyncSession, *, today: date | None = None, zone: tzinfo | None = None
) -> dict:
    """Today's and the next three days' items, bucketed by the user's calendar day.

    ``zone`` defaults to the schedule settings' zone (the server's own when none is
    set), and ``today`` to the current date there. Windows are half-open local days
    expressed in UTC, so a 23:30 task the night before never counts as today's.
    """
    if zone is None:
        zone = (await schedule_settings.load(db)).zone
    if today is None:
        today = datetime.now(timezone.utc).astimezone(zone).date()
    today_start = datetime.combine(today, time.min, tzinfo=zone).astimezone(timezone.utc)
    today_end = today_start + timedelta(days=1)
    upcoming_end = today_start + timedelta(days=4)

    # Today's events
    last = timedelta(microseconds=1)
    events = await _events(db, today_start, today_end - last)

    # Upcoming events (next 3 days, excluding today)
    upcoming_events = await _events(db, today_end, upcoming_end - last)

    # Pending todos due today
    pending_q = (
        select(Todo)
        .where(
            Todo.due_date >= today_start,
            Todo.due_date < today_end,
            Todo.status.notin_([TaskStatus.COMPLETED, TaskStatus.CANCELLED]),
        )
        .order_by(Todo.created_at.asc())
    )
    pending_todos = list((await db.execute(pending_q)).scalars().all())

    # Upcoming todos (next 3 days)
    upcoming_todos_q = (
        select(Todo)
        .where(
            Todo.due_date >= today_end,
            Todo.due_date < upcoming_end,
            Todo.status.notin_([TaskStatus.COMPLETED, TaskStatus.CANCELLED]),
        )
        .order_by(Todo.due_date.asc())
    )
    upcoming_todos = list((await db.execute(upcoming_todos_q)).scalars().all())

    # Overdue todos
    overdue_q = (
        select(Todo)
        .where(
            Todo.due_date < today_start,
            Todo.status.in_([TaskStatus.PENDING, TaskStatus.IN_PROGRESS]),
        )
        .order_by(Todo.due_date.asc())
    )
    overdue_todos = list((await db.execute(overdue_q)).scalars().all())

    # In-progress tasks (not due today; late ones are listed as overdue)
    in_progress_q = select(Todo).where(
        Todo.status == TaskStatus.IN_PROGRESS,
        or_(
            Todo.due_date == None,  # noqa: E711
            Todo.due_date >= today_end,
        ),
    )
    in_progress = list((await db.execute(in_progress_q)).scalars().all())

    # Inbox count (no due date, pending)
    inbox_q = select(func.count(Todo.id)).where(
        Todo.due_date == None,  # noqa: E711
        Todo.status == TaskStatus.PENDING,
    )
    inbox_count = (await db.execute(inbox_q)).scalar() or 0

    # Running agent tasks
    agent_q = select(AgentTask).where(AgentTask.status.in_(["queued", "running"]))
    agent_tasks = list((await db.execute(agent_q)).scalars().all())

    return {
        "events": events,
        "upcoming_events": upcoming_events,
        "pending_todos": pending_todos,
        "upcoming_todos": upcoming_todos,
        "overdue_todos": overdue_todos,
        "in_progress": in_progress,
        "inbox_count": inbox_count,
        "agent_tasks": agent_tasks,
        "date": today,
        "zone": zone,
    }


def _format_briefing_prompt(data: dict) -> str:
    zone = data.get("zone") or timezone.utc
    lines = [f"Today is {data['date'].strftime('%A, %B %d, %Y')}."]
    lines.append("")

    if data["events"]:
        lines.append("## Today's Events")
        for e in data["events"]:
            t = _in_zone(e.start_time, zone).strftime("%H:%M") if e.start_time else "all day"
            lines.append(f"- {t}: {e.title}" + (f" @ {e.location}" if e.location else ""))
        lines.append("")

    if data["pending_todos"]:
        lines.append("## Tasks Due Today")
        for t in data["pending_todos"]:
            lines.append(f"- {t.title} (id: {t.id})")
        lines.append("")

    if data["overdue_todos"]:
        lines.append("## Overdue Tasks")
        for t in data["overdue_todos"]:
            due = _in_zone(t.due_date, zone).strftime("%b %d") if t.due_date else "unknown"
            lines.append(f"- {t.title} (was due {due}, id: {t.id})")
        lines.append("")

    if data["in_progress"]:
        lines.append("## In Progress")
        for t in data["in_progress"]:
            lines.append(f"- {t.title} (id: {t.id})")
        lines.append("")

    if data.get("upcoming_todos"):
        lines.append("## Upcoming (next 3 days)")
        for t in data["upcoming_todos"][:5]:
            due = _in_zone(t.due_date, zone).strftime("%b %d") if t.due_date else ""
            lines.append(f"- {t.title} (due {due})")
        lines.append("")

    if data.get("upcoming_events"):
        lines.append("## Upcoming Events (next 3 days)")
        for e in data["upcoming_events"][:5]:
            t = _in_zone(e.start_time, zone).strftime("%a %H:%M") if e.start_time else "all day"
            lines.append(f"- {t}: {e.title}")
        lines.append("")

    if data["inbox_count"] > 0:
        lines.append(f"Inbox: {data['inbox_count']} unsorted task(s).")
        lines.append("")

    if data["agent_tasks"]:
        lines.append(f"Background tasks: {len(data['agent_tasks'])} queued/running.")
        lines.append("")

    lines.append(f"Load: {len(data['events'])} meetings + {len(data['pending_todos'])} tasks due + {len(data['overdue_todos'])} overdue.")

    return "\n".join(lines)


_BRIEFING_SYSTEM_PROMPT = """\
You are a personal assistant generating an actionable daily briefing.
Analyze the user's schedule and tasks, then respond with ONLY a JSON object (no markdown fences):

{
  "summary": "2-3 sentence friendly overview of the day",
  "highlights": ["key point 1", "key point 2", "..."],
  "suggestions": [
    {"action": "start_with", "todo_id": "...", "title": "...", "reason": "..."},
    {"action": "move_to_tomorrow", "todo_id": "...", "title": "...", "reason": "..."},
    {"action": "reschedule", "todo_id": "...", "title": "...", "reason": "..."}
  ],
  "load_assessment": "light|moderate|heavy",
  "load_message": "Short description of day's intensity"
}

Rules:
- "start_with": suggest the most important task to start the day with
- "move_to_tomorrow": suggest moving a task to tomorrow if the day is heavy
- Only include suggestions that reference actual todo_ids from the data
- Keep suggestions to 1-3 items max
- load_assessment: "light" (0-3 items), "moderate" (4-7), "heavy" (8+)
- Always respond with valid JSON only"""

_LANGUAGE_RULES = {
    "en": "- Write summary, highlights, reason and load_message in English",
    "ko": (
        "- Write summary, highlights, reason and load_message in Korean "
        "(한국어, 친근한 존댓말). Keep todo_id and action values as given"
    ),
}

_CLEAR_DAY = {
    "en": (
        "Your schedule is clear today. No tasks, events, or pending items.",
        "Nothing on the agenda today.",
    ),
    "ko": (
        "오늘은 일정이 비어 있어요. 할 일도, 이벤트도, 기다리는 항목도 없습니다.",
        "오늘 예정된 일이 없어요.",
    ),
}


def briefing_system_prompt(language: str = "en") -> str:
    """The briefing prompt, asking for prose in the reader's language."""
    rule = _LANGUAGE_RULES.get(language, _LANGUAGE_RULES["en"])
    return f"{_BRIEFING_SYSTEM_PROMPT}\n{rule}"


async def generate_briefing(
    db: AsyncSession,
    ai_service: AIService,
    *,
    today: date | None = None,
    zone: tzinfo | None = None,
    language: str = "en",
) -> dict:
    """The briefing for ``today`` in ``zone`` (see ``gather_briefing_data``).

    Every result carries ``date``, the calendar day it describes; its prose is
    in ``language`` (``en`` or ``ko``).
    """
    data = await gather_briefing_data(db, today=today, zone=zone)

    stats = {
        "events": len(data["events"]),
        "tasks_due": len(data["pending_todos"]),
        "overdue": len(data["overdue_todos"]),
        "in_progress": len(data["in_progress"]),
        "inbox": data["inbox_count"],
        "agent_tasks": len(data["agent_tasks"]),
        "upcoming_tasks": len(data.get("upcoming_todos", [])),
        "upcoming_events": len(data.get("upcoming_events", [])),
    }

    # Nothing to brief
    has_items = any(v > 0 for v in stats.values())
    if not has_items:
        summary, load_message = _CLEAR_DAY.get(language, _CLEAR_DAY["en"])
        return {
            "summary": summary,
            "stats": stats,
            "suggestions": [],
            "load_assessment": "light",
            "load_message": load_message,
            "date": data["date"].isoformat(),
        }

    prompt_text = _format_briefing_prompt(data)

    try:
        raw = await ai_service.generate_completion(
            system_prompt=briefing_system_prompt(language),
            user_message=prompt_text,
        )
        # Try parsing as JSON for structured response
        parsed = _parse_briefing_json(raw)
        if parsed:
            return {
                "summary": parsed.get("summary", raw),
                "highlights": parsed.get("highlights", []),
                "suggestions": parsed.get("suggestions", []),
                "load_assessment": parsed.get("load_assessment", "moderate"),
                "load_message": parsed.get("load_message", ""),
                "stats": stats,
                "date": data["date"].isoformat(),
            }
        # Fallback: LLM didn't return valid JSON
        return {
            "summary": raw,
            "stats": stats,
            "suggestions": [],
            "load_assessment": _compute_load(stats),
            "load_message": "",
            "date": data["date"].isoformat(),
        }
    except AIUnavailableError:
        logger.warning("LLM unavailable for briefing, using plain text fallback")
        return {
            "summary": _format_briefing_prompt(data),
            "stats": stats,
            "suggestions": [],
            "load_assessment": _compute_load(stats),
            "load_message": "",
            "date": data["date"].isoformat(),
        }


def _parse_briefing_json(raw: str) -> dict | None:
    """Try to parse the LLM response as JSON. Strip markdown fences if present."""
    return parse_json_object(raw)


def _compute_load(stats: dict) -> str:
    """Compute load assessment from stats when LLM is unavailable."""
    total = stats.get("events", 0) + stats.get("tasks_due", 0) + stats.get("overdue", 0)
    if total <= 3:
        return "light"
    if total <= 7:
        return "moderate"
    return "heavy"
