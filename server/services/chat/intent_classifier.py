import json
import logging
from dataclasses import dataclass, field
from datetime import timezone, tzinfo

from services.ai.ai_service import AIService
from services.chat.user_time import describe_now

logger = logging.getLogger(__name__)

CLASSIFIER_SYSTEM_PROMPT = """You are an intent classifier for a personal AI assistant called ClawChat.
Given a user message, you MUST call the classify_intent function to classify it.

Intents:
- general_chat: General conversation, questions, greetings, or anything that doesn't match other intents
- create_todo: User wants to create a task/todo (e.g., "remind me to buy groceries")
- query_todos: User wants to list or search tasks (e.g., "what are my tasks?")
- update_todo: User wants to modify a task (e.g., "change the due date of...")
- delete_todo: User wants to remove a task
- complete_todo: User wants to mark a task as done
- plan_task: User asks to plan a task or break it into steps (e.g., "plan this", "break it down into steps", "계획 세워줘"). Put the task's name in title when one is named.
- create_event: User wants to be somewhere at a clock time (e.g., "schedule a meeting tomorrow at 3pm"). A day with no clock time is a deadline, not an event -- use create_todo with a due_date for those.
- query_events: User wants to check their calendar (e.g., "what's on my schedule?")
- update_event: User wants to modify an event
- delete_event: User wants to cancel an event
- search: User wants to search across all data (e.g., "find everything about VLA")
- delegate_task: User wants to assign a complex async task to the AI agent
- query_runs: User asks how delegated agent work is going or what the agent is doing now (e.g., "how's the research going?", "is anything waiting on me?")
- daily_briefing: User wants a summary of their day (e.g., "what's my day look like?")
- suggest_time: User wants scheduling suggestions (e.g., "when should I schedule a team meeting?")
- check_conflicts: User wants to check for scheduling conflicts (e.g., "do I have anything at 3pm?")
- analyze_schedule: User wants schedule analysis (e.g., "how busy am I this week?")
- weekly_review: User wants to do a weekly review of tasks and projects (e.g., "let's do a weekly review", "review my week")

Extract relevant parameters from the message when applicable.
For update_event, start_time and end_time are the new times, and event_day is the day the event is on now, when the user names it ("move Friday's meeting to Monday at 4pm": event_day is Friday, start_time is Monday 16:00). When only the clock time changes, start_time is on event_day, or on today when no day is named. For delete_event, start_time is the day of the event to cancel, when the user names one.
When a repeating event is to be cancelled or changed, set repeat_scope from the user's own words: "all" only when they ask for the whole series ("delete the whole series", "반복 일정 전부 삭제", "move every team meeting to 4pm"), "this_and_future" for a day and everything after it ("from next Monday on", "다음 주부터"), "this_only" for one day. Leave it out when they did not say. When cancelling the whole series, leave start_time out too.
When update_event applies from a day on, event_day is the first day it applies to: today for "from now on", "from this week on", "앞으로", "이번 주부터"; Monday of next week for "from next week on", "다음 주부터".
Set repeat_days only when the weekday a repeating event falls on changes for the series ("move the weekly meeting to Tuesdays", "매주 화요일로 바꿔줘"), with every weekday it should repeat on afterwards, and put in start_time only a new clock time. Moving one day of it is not that: use event_day and start_time."""

_CLOCK_PROMPT = """

The user's local time is {now}. Work out relative dates ("tomorrow", "next Friday", "내일") from it.
Write times as the user's local wall-clock time in ISO 8601 with no offset and no "Z" (e.g. 2026-03-05T15:00:00). When only a day is given, write just the date (e.g. 2026-03-05)."""

INTENT_TOOLS_SCHEMA = [
    {
        "type": "function",
        "function": {
            "name": "classify_intent",
            "description": "Classify the user's message intent and extract parameters",
            "parameters": {
                "type": "object",
                "properties": {
                    "intent": {
                        "type": "string",
                        "enum": [
                            "general_chat",
                            "create_todo",
                            "query_todos",
                            "update_todo",
                            "delete_todo",
                            "complete_todo",
                            "plan_task",
                            "create_event",
                            "query_events",
                            "update_event",
                            "delete_event",
                            "search",
                            "delegate_task",
                            "query_runs",
                            "daily_briefing",
                            "suggest_time",
                            "check_conflicts",
                            "analyze_schedule",
                            "weekly_review",
                        ],
                        "description": "The classified intent of the user's message",
                    },
                    "title": {
                        "type": "string",
                        "description": "Title for todo/event/memo if applicable",
                    },
                    "description": {
                        "type": "string",
                        "description": "Description or body text if applicable",
                    },
                    "parent_title": {
                        "type": "string",
                        "description": (
                            "For create_todo: the existing task the new one belongs under, "
                            "when the user names one (e.g. 'add a step under X', "
                            "'X 아래에 추가')"
                        ),
                    },
                    "due_date": {
                        "type": "string",
                        "description": "Due date in ISO 8601 format if applicable",
                    },
                    "start_time": {
                        "type": "string",
                        "description": "Event start time in ISO 8601 format if applicable",
                    },
                    "end_time": {
                        "type": "string",
                        "description": "Event end time in ISO 8601 format if applicable",
                    },
                    "location": {
                        "type": "string",
                        "description": "Event location if applicable",
                    },
                    "query": {
                        "type": "string",
                        "description": "Search query if applicable",
                    },
                    "duration": {
                        "type": "integer",
                        "description": "Event duration in minutes for scheduling suggestions",
                    },
                    "preferred_date": {
                        "type": "string",
                        "description": "Preferred date in ISO 8601 format for scheduling",
                    },
                    "repeat_scope": {
                        "type": "string",
                        "enum": ["this_only", "this_and_future", "all"],
                        "description": "For delete_event and update_event on a repeating event: how much of it is meant, when the user says",
                    },
                    "event_day": {
                        "type": "string",
                        "description": "For update_event: the day the event is on now, as an ISO 8601 date, when the user names it",
                    },
                    "repeat_days": {
                        "type": "array",
                        "items": {
                            "type": "string",
                            "enum": ["MO", "TU", "WE", "TH", "FR", "SA", "SU"],
                        },
                        "description": "For update_event on a repeating event: every weekday it should repeat on from then on, only when the weekday of the series changes",
                    },
                    "recurrence_rule": {
                        "type": "string",
                        "description": "RRULE string for recurring tasks/events, e.g. 'FREQ=DAILY', 'FREQ=WEEKLY;BYDAY=MO,WE,FR', 'FREQ=MONTHLY;BYMONTHDAY=1'",
                    },
                },
                "required": ["intent"],
            },
        },
    }
]


@dataclass
class IntentResult:
    intent: str = "general_chat"
    params: dict = field(default_factory=dict)


async def classify_intent(
    message: str, ai_service: AIService, *, zone: tzinfo = timezone.utc
) -> IntentResult:
    try:
        response = await ai_service.function_call(
            system_prompt=CLASSIFIER_SYSTEM_PROMPT + _CLOCK_PROMPT.format(now=describe_now(zone)),
            user_message=message,
            tools=INTENT_TOOLS_SCHEMA,
            tool_choice={"type": "function", "function": {"name": "classify_intent"}},
        )

        choices = response.get("choices", [])
        if not choices:
            return IntentResult()

        msg = choices[0].get("message", {})
        tool_calls = msg.get("tool_calls", [])
        if not tool_calls:
            return IntentResult()

        args_str = tool_calls[0]["function"]["arguments"]
        args = json.loads(args_str)

        intent = args.pop("intent", "general_chat")
        # Remove None values from params
        params = {k: v for k, v in args.items() if v is not None}

        return IntentResult(intent=intent, params=params)

    except Exception:
        logger.exception("Intent classification failed, falling back to general_chat")
        return IntentResult()
