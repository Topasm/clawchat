"""Starting a new session from the sessions page."""

import json
import stat
from contextlib import asynccontextmanager
from datetime import datetime, timedelta, timezone
from unittest.mock import AsyncMock

import pytest
from sqlalchemy import select

from exceptions import AppError
from execution import cli_sessions as cli
from main import app
from models.agent_run import AgentRun
from models.conversation import Conversation
from models.execution_host import ExecutionHost, ProjectHostPath
from models.message import Message
from models.project import Project
from schemas.cli_session import (
    CLIProviderState,
    CLISessionListResponse,
    CLISessionResponse,
)


def cli_row(cwd, **fields):
    return CLISessionResponse(
        id="s1", provider="claude", title="Old", cwd=cwd, status="idle",
        kind="background", **fields,
    )


@pytest.fixture
def service(monkeypatch):
    fake = AsyncMock()
    fake.list.return_value = CLISessionListResponse(
        sessions=[],
        providers=[
            CLIProviderState(provider="codex", connected=False),
            CLIProviderState(provider="claude", connected=True),
        ],
    )
    fake.start.return_value = "job-1"
    monkeypatch.setattr(app.state, "cli_session_service", fake, raising=False)
    return fake


async def add_host(db, kind, path, *, seen=True, rules=None, label=None):
    host = ExecutionHost(
        label=label or kind,
        kind=kind,
        last_seen_at=datetime.now(timezone.utc) - timedelta(hours=0 if seen else 2),
    )
    project = Project(title="Paper", execution_instructions=rules)
    db.add_all([host, project])
    await db.flush()
    db.add(ProjectHostPath(project_id=project.id, host_id=host.id, path=path))
    await db.commit()
    return host, project


async def test_computers_offer_folders_that_exist(
    client, auth_headers, db_session, service, tmp_path
):
    used = tmp_path / "used"
    used.mkdir()
    worktree = tmp_path / ".claude" / "worktrees" / "x"
    worktree.mkdir(parents=True)
    service.list.return_value.sessions.extend(
        [cli_row(str(used)), cli_row(str(worktree)), cli_row("/gone"), cli_row("")]
    )
    local, project = await add_host(db_session, "local", str(tmp_path))
    worker, _ = await add_host(db_session, "worker", "/Users/me/paper", seen=False)

    body = (await client.get("/api/cli-sessions/computers", headers=auth_headers)).json()
    server, laptop = body["computers"]
    assert server["host_id"] == local.id and server["is_server"]
    assert server["agents"] == ["claude"] and server["unavailable"] is None
    assert [(f["path"], f["project_id"]) for f in server["folders"]] == [
        (str(tmp_path), project.id),
        (str(used), None),
    ]
    assert laptop["host_id"] == worker.id
    assert laptop["unavailable"] == "offline"


async def test_server_without_a_registered_host_still_offers_session_folders(
    client, auth_headers, service, tmp_path
):
    service.list.return_value.sessions.append(cli_row(str(tmp_path)))
    (server,) = (
        await client.get("/api/cli-sessions/computers", headers=auth_headers)
    ).json()["computers"]
    assert server["host_id"] is None and server["folders"][0]["path"] == str(tmp_path)
    response = await client.post(
        "/api/cli-sessions",
        headers=auth_headers,
        json={"prompt": " Fix it ", "path": str(tmp_path), "provider": "claude"},
    )
    assert response.status_code == 201
    assert response.json() == {"provider": "claude", "session_id": "job-1", "run_id": None}
    service.start.assert_awaited_once_with("claude", "Fix it", str(tmp_path))


@pytest.mark.parametrize(
    "change, status",
    [
        ({"path": "/etc"}, 409),
        ({"provider": "codex"}, 409),
        ({"provider": None}, 409),
        ({"prompt": "  "}, 422),
        ({"host_id": "host_gone"}, 404),
    ],
)
async def test_server_start_refuses_what_it_did_not_offer(
    client, auth_headers, service, tmp_path, change, status
):
    service.list.return_value.sessions.append(cli_row(str(tmp_path)))
    body = {"prompt": "Fix it", "path": str(tmp_path), "provider": "claude", **change}
    response = await client.post("/api/cli-sessions", headers=auth_headers, json=body)
    assert response.status_code == status
    service.start.assert_not_called()


async def test_another_computer_gets_a_run_it_can_claim(
    client, auth_headers, db_session, service
):
    host, project = await add_host(db_session, "worker", "/Users/me/paper", rules="Be brief")
    response = await client.post(
        "/api/cli-sessions",
        headers=auth_headers,
        json={"prompt": "Fix the intro\nand the title", "host_id": host.id, "path": "/Users/me/paper"},
    )
    assert response.status_code == 201, response.text
    run_id = response.json()["run_id"]
    service.start.assert_not_called()

    job = (
        await client.post(f"/api/execution-hosts/{host.id}/jobs/claim", headers=auth_headers)
    ).json()
    assert job["run_id"] == run_id and job["cwd"] == "/Users/me/paper"
    assert job["project_id"] == project.id
    assert job["instruction"] == (
        "[Project rules]\nBe brief\n\n[Task instruction]\nFix the intro\nand the title"
    )

    result = await client.post(
        f"/api/runs/{run_id}/result", headers=auth_headers, json={"result": "Done"}
    )
    assert result.json()["status"] == "waiting_review"
    run = await db_session.get(AgentRun, run_id)
    assert run.project_id == project.id
    conversation = (await db_session.execute(select(Conversation))).scalar_one()
    assert conversation.title == "Fix the intro"
    messages = (
        await db_session.execute(
            select(Message.role, Message.content).order_by(Message.created_at)
        )
    ).all()
    assert messages[0] == ("user", "Fix the intro\nand the title")
    # Named by the request, not by the project rules its instruction opens with.
    assert messages[-1][1].startswith("“Fix the intro” is ready for your review.")


async def test_nothing_is_queued_for_a_computer_that_is_off(
    client, auth_headers, db_session, service
):
    host, _ = await add_host(db_session, "worker", "/Users/me/paper", seen=False)
    response = await client.post(
        "/api/cli-sessions",
        headers=auth_headers,
        json={"prompt": "Fix", "host_id": host.id, "path": "/Users/me/paper"},
    )
    assert response.status_code == 409
    assert response.json()["error"]["code"] == "EXECUTION_HOST_UNAVAILABLE"
    assert (await db_session.execute(select(AgentRun))).first() is None


async def test_start_routes_require_auth(client):
    assert (await client.get("/api/cli-sessions/computers")).status_code == 401
    assert (
        await client.post("/api/cli-sessions", json={"prompt": "x", "path": "/"})
    ).status_code == 401


@pytest.fixture
def fake_claude(tmp_path, monkeypatch):
    """A stand-in CLI that records how it was called."""

    def install(script):
        program = tmp_path / "claude"
        program.write_text(
            "#!/bin/sh\n"
            f'pwd > "{tmp_path}/cwd"\nprintf "%s\\n" "$@" > "{tmp_path}/args"\n{script}\n'
        )
        program.chmod(program.stat().st_mode | stat.S_IXUSR)
        monkeypatch.setattr(cli, "find_cli", lambda _: str(program))
        monkeypatch.setenv("CLAUDE_CONFIG_DIR", str(tmp_path / "config"))
        return tmp_path

    return install


async def test_claude_starts_in_the_background_of_the_chosen_folder(fake_claude):
    folder = fake_claude('echo "backgrounded · e85b19bd · --help"; echo "  claude agents"')
    work = folder / "work"
    work.mkdir()
    session_id = await cli.CLISessionService().start(
        "claude", "--help me\n$(touch x)", str(work)
    )
    assert session_id == "e85b19bd"
    assert (folder / "cwd").read_text().strip() == str(work)
    # A prompt or title that looks like an option stays text.
    assert (folder / "args").read_text().splitlines() == [
        "--bg", "--permission-mode", "acceptEdits", "--name=--help me", "--",
        "--help me", "$(touch x)",
    ]


async def test_claude_keeps_the_permission_mode_the_user_chose(fake_claude):
    folder = fake_claude('echo "backgrounded · abc"')
    (folder / "config").mkdir()
    (folder / "config" / "settings.json").write_text(
        json.dumps({"permissions": {"defaultMode": "plan"}})
    )
    await cli.start_claude("go", str(folder), "go")
    assert "--permission-mode" not in (folder / "args").read_text()


async def test_an_untrusted_folder_is_reported_not_trusted_for_the_user(fake_claude):
    folder = fake_claude('echo "Workspace not trusted. Run claude once" >&2; exit 1')
    with pytest.raises(AppError) as error:
        await cli.start_claude("go", str(folder), "go")
    assert error.value.code == "CLI_FOLDER_NOT_TRUSTED"


async def test_codex_starts_a_sandboxed_thread_on_the_live_daemon(monkeypatch):
    connection = AsyncMock()
    connection.call.side_effect = [{"thread": {"id": "thread-9"}}, {}]

    @asynccontextmanager
    async def connect(*, require_live=False):
        assert require_live
        yield connection

    monkeypatch.setattr(cli, "codex_connection", connect)
    assert await cli.CLISessionService().start("codex", "go", "/work") == "thread-9"
    start, turn = [call.args for call in connection.call.call_args_list]
    assert start == (
        "thread/start",
        {"cwd": "/work", "approvalPolicy": "never", "sandbox": "workspace-write"},
    )
    assert turn[0] == "turn/start" and turn[1]["threadId"] == "thread-9"
