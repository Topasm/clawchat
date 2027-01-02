"""Starting new work from the sessions page, without a task behind it.

On the server's own machine that is a CLI session, like one typed into a
terminal there, and it stays outside ClawChat's runs. Another computer is only
reached by the desktop app running on it, which collects runs, so there the
same request becomes a run: its result comes back for review.

A client never names an arbitrary directory. It picks from the folders offered
here: the ones projects keep on that machine and, on the server, the ones
existing CLI sessions already work in.
"""

from __future__ import annotations

import json
import os

from exceptions import AppError, NotFoundError
from execution.cli_sessions import CLISessionService
from models.agent_task import AgentTask
from models.conversation import Conversation
from models.execution_host import ExecutionHost, ProjectHostPath
from models.message import Message
from models.project import Project
from schemas.cli_session import (
    CLISessionStartRequest,
    CLISessionStartResponse,
    SessionComputer,
    SessionFolder,
)
from services.agents import agent_run_service, execution_host_service
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession
from utils import make_id
from ws.notifications import notify_module_data_changed

#: Folders of old sessions are a convenience after the projects' own.
MAX_SESSION_FOLDERS = 20
#: Where Claude Code keeps the throwaway checkouts of its own sessions.
_CLI_WORKTREES = f"{os.sep}.claude{os.sep}worktrees{os.sep}"


async def list_computers(
    db: AsyncSession, adapter: CLISessionService
) -> list[SessionComputer]:
    hosts = list(
        (
            await db.execute(
                select(ExecutionHost)
                .where(ExecutionHost.is_enabled.is_(True))
                .order_by(ExecutionHost.created_at.asc())
            )
        )
        .scalars()
        .all()
    )
    local = await execution_host_service.get_local_host(db)
    computers = []
    if local is None or local.is_enabled:
        computers.append(await _server(db, adapter, local))
    for host in hosts:
        if host.kind == "worker":
            computers.append(await _worker(db, host))
    return computers


async def _project_folders(db: AsyncSession, host_id: str) -> list[SessionFolder]:
    rows = (
        await db.execute(
            select(ProjectHostPath.path, Project.id, Project.title)
            .join(Project, Project.id == ProjectHostPath.project_id)
            .where(
                ProjectHostPath.host_id == host_id,
                Project.status.not_in(("completed", "archived")),
            )
            .order_by(Project.updated_at.desc())
        )
    ).all()
    return [
        SessionFolder(path=path, project_id=project_id, project_title=title)
        for path, project_id, title in rows
    ]


async def _legacy_server_folders(db: AsyncSession) -> list[SessionFolder]:
    """Projects that recorded a path before paths belonged to a machine."""
    projects = (
        await db.execute(
            select(Project).where(
                Project.execution_host_id.is_(None),
                Project.execution_workspace_path.is_not(None),
                Project.status.not_in(("completed", "archived")),
            )
        )
    ).scalars()
    return [
        SessionFolder(
            path=project.execution_workspace_path.strip(),
            project_id=project.id,
            project_title=project.title,
        )
        for project in projects
        if project.execution_workspace_path.strip()
    ]


async def _server(
    db: AsyncSession, adapter: CLISessionService, host: ExecutionHost | None
) -> SessionComputer:
    listing = await adapter.list()
    agents = [state.provider for state in listing.providers if state.connected]
    folders: dict[str, SessionFolder] = {}
    recorded = await _project_folders(db, host.id) if host else []
    for folder in [*recorded, *await _legacy_server_folders(db)]:
        path = os.path.expanduser(folder.path)
        if os.path.isdir(path):
            folders.setdefault(path, folder.model_copy(update={"path": path}))
    used = 0
    for session in sorted(listing.sessions, key=lambda row: -(row.updated_at or 0)):
        if used == MAX_SESSION_FOLDERS:
            break
        cwd = session.cwd
        if not cwd or cwd in folders or _CLI_WORKTREES in cwd or not os.path.isdir(cwd):
            continue
        folders[cwd] = SessionFolder(path=cwd)
        used += 1
    return SessionComputer(
        host_id=host.id if host else None,
        label=host.label if host else None,
        is_server=True,
        agents=agents,
        folders=list(folders.values()),
        unavailable=None if agents and folders else "no_folder" if agents else "no_cli",
    )


async def _worker(db: AsyncSession, host: ExecutionHost) -> SessionComputer:
    folders = await _project_folders(db, host.id)
    online = execution_host_service.host_is_online(host)
    return SessionComputer(
        host_id=host.id,
        label=host.label,
        is_server=False,
        folders=folders,
        unavailable="offline" if not online else None if folders else "no_folder",
    )


async def start(
    db: AsyncSession, adapter: CLISessionService, body: CLISessionStartRequest
) -> CLISessionStartResponse:
    prompt = body.prompt.strip()
    host = await db.get(ExecutionHost, body.host_id) if body.host_id else None
    if body.host_id and (host is None or not host.is_enabled):
        raise NotFoundError("That computer is no longer registered")
    if host is not None and host.kind == "worker":
        return await _start_on_worker(db, host, body.path, prompt)

    local = host or await execution_host_service.get_local_host(db)
    if local is not None and (local.kind != "local" or not local.is_enabled):
        raise NotFoundError("That computer is no longer registered")
    computer = await _server(db, adapter, local)
    _require_folder(computer, body.path)
    if body.provider not in computer.agents:
        raise AppError(
            "CLI_UNAVAILABLE", "That agent is not available on this computer", 409
        )
    session_id = await adapter.start(body.provider, prompt, body.path)
    return CLISessionStartResponse(provider=body.provider, session_id=session_id)


def _require_folder(computer: SessionComputer, path: str) -> SessionFolder:
    for folder in computer.folders:
        if folder.path == path:
            return folder
    raise AppError(
        "FOLDER_UNAVAILABLE", "That folder is no longer available on this computer", 409
    )


async def _start_on_worker(
    db: AsyncSession, host: ExecutionHost, path: str, prompt: str
) -> CLISessionStartResponse:
    computer = await _worker(db, host)
    if computer.unavailable == "offline":
        # Nothing is queued for a machine that is off, here as for a task.
        raise AppError(
            "EXECUTION_HOST_UNAVAILABLE",
            f"{host.label} is offline. Open ClawChat there and try again.",
            409,
        )
    folder = _require_folder(computer, path)
    project = await db.get(Project, folder.project_id)
    # The run finds its project, and so its folder, through its conversation.
    conversation = Conversation(
        id=make_id("conv_"),
        title=prompt.splitlines()[0][:80],
        project_id=project.id,
        project_todo_id=project.root_task_id,
        metadata_json=json.dumps({"origin": "agent_run"}),
    )
    db.add(conversation)
    await db.flush()
    message = Message(
        id=make_id("msg_"),
        conversation_id=conversation.id,
        role="user",
        content=prompt,
    )
    db.add(message)
    await db.flush()
    task = AgentTask(
        id=make_id("task_"),
        agent_type="general",
        task_type="session",
        instruction=prompt,
        conversation_id=conversation.id,
        message_id=message.id,
    )
    db.add(task)
    await db.flush()
    # The project may run its tasks on another machine, whose folder snapshot
    # does not describe this one. The CLI reads the folder it is started in.
    rules = (project.execution_instructions or "").strip()
    run = await agent_run_service.create_run(
        db,
        task,
        provider="worker",
        host_id=host.label,
        instruction_snapshot=(
            f"[Project rules]\n{rules}\n\n[Task instruction]\n{prompt}" if rules else prompt
        ),
    )
    run.execution_host_id = host.id
    await db.commit()
    await notify_module_data_changed("runs")
    return CLISessionStartResponse(run_id=run.id)
