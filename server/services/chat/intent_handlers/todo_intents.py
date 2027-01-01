"""Task intents: create / query / complete / update / delete a todo."""

from __future__ import annotations

import asyncio
import json
import logging
from datetime import datetime, timezone, tzinfo

from domain.task import TaskStatus
from sqlalchemy import func, select
from models.conversation import Conversation
from models.todo import Todo
from services.tasks import todo_service
from utils import make_id
from ws.notifications import notify_module_data_changed
from services.chat.intent_handlers import (
    IntentContext,
    IntentHandlerDef,
    IntentReply,
    ask_which,
    match_by_title,
    register_intent_handler,
)
from services.chat.user_time import as_local, parse_due, to_utc

logger = logging.getLogger(__name__)

_NO_TITLE = {
    "complete": "Which task would you like to complete? Please mention the task name.",
    "update": "Which task would you like to update? Please mention the task name.",
    "delete": "Which task would you like to delete? Please mention the task name.",
}


def _not_found(title: str) -> str:
    return f"I couldn't find a task matching '{title}'. Try listing your tasks first."


async def _conversation_scope(
    ctx: IntentContext,
) -> tuple[Conversation | None, str | None]:
    conversation = (
        await ctx.db.get(Conversation, ctx.conversation_id)
        if ctx.conversation_id
        else None
    )
    if conversation is None:
        return None, None
    if conversation.project_id:
        return conversation, conversation.project_id
    if conversation.project_todo_id:
        todo = await ctx.db.get(Todo, conversation.project_todo_id)
        return conversation, todo.project_id if todo else None
    return conversation, None


_DONE = (TaskStatus.COMPLETED, TaskStatus.CANCELLED)


def _describe(todo: Todo, zone: tzinfo) -> str:
    details = []
    if todo.status in _DONE:
        details.append(TaskStatus(todo.status).value)
    if todo.due_date:
        details.append(f"due {as_local(todo.due_date, zone).date()}")
    return todo.title + (f" ({', '.join(details)})" if details else "")


async def _find_target(
    ctx: IntentContext, title: str, action: str, project_id: str | None
) -> tuple[Todo | None, IntentReply | None]:
    """Return ``(todo, None)``, or ``(None, reply)`` when the name is not enough.

    Every task in scope is searched, not a recent page. Open tasks win over
    finished ones of the same name, except for a deletion, which cannot be
    taken back and so always asks.
    """
    query = select(Todo).order_by(Todo.created_at.desc())
    if project_id is not None:
        query = query.where(Todo.project_id == project_id)
    matches = match_by_title((await ctx.db.execute(query)).scalars().all(), title)
    if action != "delete":
        matches = [todo for todo in matches if todo.status not in _DONE] or matches
    if not matches:
        return None, (_not_found(title), None)
    if len(matches) > 1:
        return None, ask_which(
            "task", action, title, matches, lambda todo: _describe(todo, ctx.zone)
        )
    return matches[0], None


async def _resolve_target(ctx: IntentContext, action: str):
    """Return ``(todo, error_reply)`` — exactly one of the two is set."""
    title = (ctx.params.get("title") or "").strip()
    if not title:
        return None, (_NO_TITLE[action], None)
    _conversation, project_id = await _conversation_scope(ctx)
    return await _find_target(ctx, title, action, project_id)


async def create_todo(ctx: IntentContext) -> IntentReply:
    # A named parent wins ("add a step under X"); otherwise a thread scoped to
    # a task or project puts the new task under it.
    conversation, project_id = await _conversation_scope(ctx)
    parent_id = ctx.params.get("parent_id")
    parent_title = (ctx.params.get("parent_title") or "").strip()
    try:
        origin = json.loads(conversation.metadata_json or "{}") if conversation else {}
    except (ValueError, TypeError):
        origin = {}
    if not isinstance(origin, dict):
        origin = {}
    discovered_from = None
    if origin.get("origin") == "agent_run":
        source_id = origin.get("todo_id")
        source = await ctx.db.get(Todo, source_id) if isinstance(source_id, str) else None
        if source is not None and source.project_id == project_id:
            discovered_from = source.id
            if not parent_id and not parent_title:
                if source.parent_id is None:
                    return "Place this task in a project before proposing follow-up work.", None
                parent_id = source.parent_id
    if not parent_id and parent_title:
        parent, error = await _find_target(ctx, parent_title, "add to", project_id)
        if error is not None:
            return error
        parent_id = parent.id
    if not parent_id and conversation and conversation.project_todo_id:
        parent_id = conversation.project_todo_id
    parent = await ctx.db.get(Todo, parent_id) if parent_id else None
    if parent_id and (parent is None or (project_id and parent.project_id != project_id)):
        return _not_found(parent_title or str(parent_id)), None

    due_date = parse_due(ctx.params.get("due_date"), ctx.zone)
    if (
        conversation
        and conversation.project_todo_id
        and parent_id
        and not ctx.params.get("recurrence_rule")
    ):
        from services.planning import plan_proposal_service

        proposal = await plan_proposal_service.create_add_task_proposal(
            ctx.db,
            parent_id,
            title=ctx.params.get("title", "Untitled task"),
            description=ctx.params.get("description"),
            due_date=due_date.date() if due_date else None,
        )
        parent_label = parent.title if parent is not None else "the selected task"
        # One question; the card under it carries the step and the button.
        return (
            f"Add '{proposal.subtasks[0].title}' as a step under '{parent_label}'?",
            {
                "action_type": "plan_started",
                "module": "todos",
                "todo_id": parent_id,
                "todo_title": parent_label,
                "plan_proposal_id": proposal.proposal_id,
                "plan_requested_at": proposal.created_at.isoformat(),
                "proposal_kind": "add_task",
                **({"discovered_from_task_id": discovered_from} if discovered_from else {}),
            },
        )

    todo = await todo_service.create_todo(
        ctx.db,
        title=ctx.params.get("title", "Untitled task"),
        description=ctx.params.get("description"),
        parent_id=parent_id,
        project_id=project_id,
        due_date=to_utc(due_date),
        recurrence_rule=ctx.params.get("recurrence_rule"),
    )
    text = (
        f"Added '{todo.title}' as a step under '{parent.title}'."
        if parent is not None
        else f"Created task: '{todo.title}'."
    )
    return (
        text,
        {
            "action_type": "todo_created",
            "module": "todos",
            "todo_id": todo.id,
            "todo_title": todo.title,
            "parent_id": parent_id,
        },
    )


async def plan_task(ctx: IntentContext) -> IntentReply:
    """Break a task into steps with the planner; the plan comes back for review.

    Targets the named task, else the task this thread is scoped to. The
    planner is the same pipeline the task page's "Plan this task" runs, and
    it runs in the background: the reply confirms, the proposal arrives as a
    review item and as a plan on the task.
    """
    title = (ctx.params.get("title") or "").strip()
    conversation, project_id = await _conversation_scope(ctx)
    todo = None
    if title:
        todo, error = await _find_target(ctx, title, "plan", project_id)
        if error is not None:
            return error
    elif conversation and conversation.project_todo_id:
        todo = await ctx.db.get(Todo, conversation.project_todo_id)
    if todo is None:
        return (
            "Which task should I plan? Name it, or ask from that task's thread.",
            None,
        )

    from services.planning import plan_proposal_service

    todo_id, ai = todo.id, ctx.ai
    requested_at = datetime.now(timezone.utc).isoformat()
    proposal_id = make_id("proposal_")
    if ctx.session_factory is not None:
        session_factory = ctx.session_factory

        async def _plan() -> None:
            try:
                async with session_factory() as plan_db:
                    await plan_proposal_service.generate_proposal(
                        plan_db,
                        ai,
                        todo_id,
                        proposal_id=proposal_id,
                    )
                    await notify_module_data_changed("todos")
                    await notify_module_data_changed("reviews")
            except Exception:
                logger.exception("Planning from chat failed for todo %s", todo_id)

        asyncio.create_task(_plan())
    else:
        await plan_proposal_service.generate_proposal(
            ctx.db,
            ai,
            todo_id,
            proposal_id=proposal_id,
        )
    return (
        f"Planning '{todo.title}'. I'll propose steps for you to review; they become "
        "sub-tasks once you apply them.",
        {
            "action_type": "plan_started",
            "module": "todos",
            "todo_id": todo.id,
            "todo_title": todo.title,
            "plan_proposal_id": proposal_id,
            # Lets the chat card ignore an older proposal while this request is
            # still being generated in the background.
            "plan_requested_at": requested_at,
        },
    )


async def query_todos(ctx: IntentContext) -> IntentReply:
    """The work still to do; finished tasks are neither counted nor listed."""
    _conversation, project_id = await _conversation_scope(ctx)
    conditions = [Todo.status.not_in(_DONE)]
    if project_id is not None:
        conditions.append(Todo.project_id == project_id)
    total = (
        await ctx.db.execute(select(func.count(Todo.id)).where(*conditions))
    ).scalar_one()
    if not total:
        return "You don't have any open tasks.", None
    todos = (
        await ctx.db.execute(
            select(Todo).where(*conditions).order_by(Todo.created_at.desc()).limit(5)
        )
    ).scalars().all()
    lines = [f"You have {total} open task(s):"]
    for t in todos:
        lines.append(f"- [{TaskStatus(t.status).value}] {_describe(t, ctx.zone)}")
    if total > 5:
        lines.append(f"...and {total - 5} more.")
    return "\n".join(lines), None


async def complete_todo(ctx: IntentContext) -> IntentReply:
    todo, error = await _resolve_target(ctx, "complete")
    if error is not None:
        return error
    if todo.status == TaskStatus.COMPLETED:
        return f"'{todo.title}' is already complete.", None
    todo = await todo_service.update_todo(
        ctx.db,
        todo.id,
        status=TaskStatus.COMPLETED,
    )
    message = f"Marked '{todo.title}' as complete."
    metadata = {
        "action_type": "todo_completed",
        "module": "todos",
        "todo_id": todo.id,
        "todo_title": todo.title,
    }
    return message, metadata


async def update_todo(ctx: IntentContext) -> IntentReply:
    todo, error = await _resolve_target(ctx, "update")
    if error is not None:
        return error
    params = ctx.params
    updates = {}
    if params.get("description"):
        updates["description"] = params["description"]
    if params.get("due_date"):
        updates["due_date"] = to_utc(parse_due(params["due_date"], ctx.zone))
    if params.get("status"):
        updates["status"] = params["status"]
    if not updates:
        return (
            f"I found '{todo.title}', but I'm not sure what to change. What would you like to update?",
            None,
        )
    todo = await todo_service.update_todo(ctx.db, todo.id, **updates)
    return (
        f"Updated task '{todo.title}'.",
        {
            "action_type": "todo_updated",
            "module": "todos",
            "todo_id": todo.id,
            "todo_title": todo.title,
        },
    )


async def delete_todo(ctx: IntentContext) -> IntentReply:
    todo, error = await _resolve_target(ctx, "delete")
    if error is not None:
        return error
    deleted_title = todo.title
    deleted_id = todo.id
    await todo_service.delete_todo(ctx.db, todo.id)
    return (
        f"Deleted task '{deleted_title}'.",
        {
            "action_type": "todo_deleted",
            "module": "todos",
            "todo_id": deleted_id,
            "todo_title": deleted_title,
        },
    )


def register() -> None:
    for intent, handler in (
        ("create_todo", create_todo),
        ("query_todos", query_todos),
        ("complete_todo", complete_todo),
        ("update_todo", update_todo),
        ("delete_todo", delete_todo),
        ("plan_task", plan_task),
    ):
        register_intent_handler(
            IntentHandlerDef(intent=intent, handle=handler, module_intent=True)
        )
