"""Scheduling intents: suggest a time, check conflicts, analyze the week."""

from __future__ import annotations

from datetime import datetime, timedelta, timezone

from services.calendar import calendar_service, scheduling_service
from services.chat.intent_handlers import (
    IntentContext,
    IntentHandlerDef,
    IntentReply,
    register_intent_handler,
)
from services.chat.user_time import format_local, parse_local

_ANALYST_PROMPT = (
    "You are a scheduling analyst. Summarize the user's week concisely — "
    "highlight busy days, free days, and any potential issues like "
    "back-to-back meetings."
)


async def suggest_time(ctx: IntentContext) -> IntentReply:
    params = ctx.params
    title = params.get("title", "Meeting")
    duration = params.get("duration", 60)
    preferred = None
    if params.get("preferred_date"):
        preferred = parse_local(params["preferred_date"], ctx.zone).astimezone(timezone.utc)
    suggestions = await scheduling_service.suggest_best_time(
        ctx.db, ctx.ai, title, int(duration), preferred, zone=ctx.zone,
    )
    if not suggestions:
        return "I couldn't find any available time slots in the next week. Your schedule looks quite full!", None
    lines = [f"Here are my top suggestions for '{title}':"]
    for i, s in enumerate(suggestions, 1):
        start_dt = parse_local(s["start"], ctx.zone)
        lines.append(f"{i}. {start_dt.strftime('%A, %b %d at %I:%M %p')} — {s.get('reason', '')}")
    lines.append("\nJust say 'schedule it at [time]' to create the event.")
    return (
        "\n".join(lines),
        {"action_type": "scheduling_suggestions", "suggestions": suggestions, "title": title},
    )


async def check_conflicts(ctx: IntentContext) -> IntentReply:
    params = ctx.params
    start_time = params.get("start_time") or datetime.now(timezone.utc)
    st = parse_local(start_time, ctx.zone).astimezone(timezone.utc)
    end_time = params.get("end_time")
    et = parse_local(end_time, ctx.zone).astimezone(timezone.utc) if end_time else st + timedelta(hours=1)
    conflicts = await scheduling_service.find_conflicts(ctx.db, st, et)
    if not conflicts:
        return (
            "You're free during that time! No scheduling conflicts found.",
            {"action_type": "no_conflicts"},
        )
    lines = [f"You have {len(conflicts)} conflict(s):"]
    for c in conflicts:
        lines.append(f"- {c['title']} ({format_local(datetime.fromisoformat(c['start_time']), ctx.zone)})")
    return (
        "\n".join(lines),
        {"action_type": "conflicts_found", "conflicts": conflicts},
    )


async def analyze_schedule(ctx: IntentContext) -> IntentReply:
    today = datetime.now(ctx.zone).replace(hour=0, minute=0, second=0, microsecond=0)
    range_start = today.astimezone(timezone.utc)
    range_end = range_start + timedelta(days=7)
    events, total = await calendar_service.get_events(
        ctx.db, start_after=range_start, start_before=range_end, limit=100
    )
    if not events:
        return "Your schedule for the next 7 days is completely clear!", None
    # Build summary for AI
    event_lines = []
    for e in events:
        t = e["title"] if isinstance(e, dict) else e.title
        st = e["start_time"] if isinstance(e, dict) else e.start_time
        event_lines.append(f"- {t} at {format_local(st, ctx.zone)}")
    event_summary = "\n".join(event_lines)
    analysis = await ctx.ai.generate_completion(
        system_prompt=_ANALYST_PROMPT,
        user_message=f"Here are my events for the next 7 days:\n{event_summary}",
    )
    return analysis, None


def register() -> None:
    for intent, handler in (
        ("suggest_time", suggest_time),
        ("check_conflicts", check_conflicts),
        ("analyze_schedule", analyze_schedule),
    ):
        register_intent_handler(
            IntentHandlerDef(intent=intent, handle=handler, module_intent=True)
        )
