"""SSE chat contract: event ordering, send de-duplication, and intent handling."""

import asyncio
import json
from datetime import datetime, timedelta, timezone
from contextlib import contextmanager

import pytest_asyncio
from httpx import AsyncClient
from sqlalchemy import func, select

from main import app
from models.message import Message
from models.todo import Todo
from services.chat.intent_classifier import IntentResult
from services.chat.orchestrator import Orchestrator


class StubAI:
    """Minimal stand-in for the AI provider used by the chat endpoints."""

    def __init__(self, tokens=("Hello", " there"), title="Generated Title"):
        self._tokens = tokens
        self._title = title

    async def stream_completion(self, messages):
        for token in self._tokens:
            yield token

    async def generate_title(self, content: str) -> str:
        return self._title


def _restore_state(key: str, previous):
    """Put ``app.state`` back as it was.

    Starlette's State keeps values in ``_state``, not ``__dict__``, so clearing
    a key means ``delattr`` -- popping ``__dict__`` silently leaks the stub into
    every later test module.
    """
    if previous is None:
        try:
            delattr(app.state, key)
        except (AttributeError, KeyError):
            pass
    else:
        setattr(app.state, key, previous)


class NullWebSocketManager:
    """The chat stream never pushes over WebSocket; the orchestrator API needs one."""

    async def send_json(self, *args, **kwargs):
        return None


class RecordingOrchestrator(Orchestrator):
    """Real intent resolution, but background dispatch is recorded, not run."""

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.dispatched: list[str] = []
        self.timezones: list[str | None] = []

    async def handle_message(
        self, *, user_id, conversation_id, message_id, content, timezone_name=None
    ):
        self.timezones.append(timezone_name)
        self.dispatched.append(message_id)


@pytest_asyncio.fixture(autouse=True)
async def chat_runtime(session_factory):
    """Install the app.state wiring that ``lifespan`` normally provides."""
    orchestrator = RecordingOrchestrator(
        ai_service=StubAI(),
        ws_manager=NullWebSocketManager(),
        session_factory=session_factory,
        app_state=app.state,
    )
    previous_factory = getattr(app.state, "session_factory", None)
    previous_orchestrator = getattr(app.state, "orchestrator", None)
    app.state.session_factory = session_factory
    app.state.orchestrator = orchestrator
    try:
        yield orchestrator
    finally:
        _restore_state("session_factory", previous_factory)
        _restore_state("orchestrator", previous_orchestrator)


@contextmanager
def stub_ai(ai=None):
    ai = ai or StubAI()
    previous_ai = getattr(app.state, "ai_service", None)
    previous_active = getattr(app.state, "active_ai", None)
    app.state.ai_service = ai
    app.state.active_ai = ai
    try:
        yield ai
    finally:
        _restore_state("ai_service", previous_ai)
        _restore_state("active_ai", previous_active)


async def _create_conversation(client: AsyncClient, auth_headers) -> str:
    resp = await client.post("/api/chat/conversations", headers=auth_headers, json={})
    assert resp.status_code == 201
    return resp.json()["id"]


def _sse_payloads(body: str) -> list[str]:
    return [line[len("data: ") :] for line in body.splitlines() if line.startswith("data: ")]


# --- event ordering ------------------------------------------------------


async def test_done_is_the_final_event(client: AsyncClient, auth_headers, monkeypatch):
    """Clients stop reading at [DONE], so nothing may be emitted after it."""
    monkeypatch.setattr(
        "routers.chat.classify_intent",
        lambda *args, **kwargs: _general_chat(),
    )
    conversation_id = await _create_conversation(client, auth_headers)

    with stub_ai():
        resp = await client.post(
            "/api/chat/stream",
            headers=auth_headers,
            json={"conversation_id": conversation_id, "content": "hi"},
        )

    payloads = _sse_payloads(resp.text)
    assert payloads[-1] == "[DONE]"
    assert payloads.count("[DONE]") == 1


async def test_generated_title_reaches_the_client(
    client: AsyncClient, auth_headers, monkeypatch
):
    """The title used to be emitted after [DONE], where no client could see it."""
    monkeypatch.setattr(
        "routers.chat.classify_intent",
        lambda *args, **kwargs: _general_chat(),
    )
    conversation_id = await _create_conversation(client, auth_headers)

    with stub_ai(StubAI(title="Weekend Plans")):
        resp = await client.post(
            "/api/chat/stream",
            headers=auth_headers,
            json={"conversation_id": conversation_id, "content": "hi"},
        )

    payloads = _sse_payloads(resp.text)
    titles = [
        json.loads(p)["title_generated"]
        for p in payloads
        if p != "[DONE]" and "title_generated" in json.loads(p)
    ]
    assert titles == ["Weekend Plans"]
    assert payloads.index("[DONE]") > payloads.index(
        next(p for p in payloads if p != "[DONE]" and "title_generated" in json.loads(p))
    )


# --- idempotency ---------------------------------------------------------


async def test_repeated_send_with_same_key_stores_one_message(
    client: AsyncClient, auth_headers, db_session, chat_runtime
):
    conversation_id = await _create_conversation(client, auth_headers)
    payload = {
        "conversation_id": conversation_id,
        "content": "duplicate me",
        "idempotency_key": "key-1",
    }

    first = await client.post("/api/chat/send", headers=auth_headers, json=payload)
    second = await client.post("/api/chat/send", headers=auth_headers, json=payload)

    assert first.status_code == 202
    assert second.status_code == 202
    assert first.json()["status"] == "accepted"
    # The retry resolves to the message the first attempt stored.
    assert first.json()["message_id"] == second.json()["message_id"]

    count = (
        await db_session.execute(
            select(func.count())
            .select_from(Message)
            .where(Message.conversation_id == conversation_id, Message.role == "user")
        )
    ).scalar_one()
    assert count == 1
    # The retry must not run the orchestrator a second time over the same message.
    assert len(chat_runtime.dispatched) == 1


async def test_message_history_returns_each_messages_own_metadata(
    client: AsyncClient, auth_headers, db_session
):
    """Regression: ``Message.metadata`` is SQLAlchemy's ``MetaData`` registry.

    Before 1.4.43 the listing validated that class attribute instead of the
    ``metadata_json`` column and answered 500 for every conversation.
    """
    conversation_id = await _create_conversation(client, auth_headers)
    db_session.add_all(
        [
            Message(
                conversation_id=conversation_id,
                role="assistant",
                content="with metadata",
                metadata_json=json.dumps({"action_type": "task_delegated"}),
                created_at=datetime(2026, 1, 1, 0, 0, 1, tzinfo=timezone.utc),
            ),
            Message(
                conversation_id=conversation_id,
                role="user",
                content="without metadata",
                created_at=datetime(2026, 1, 1, tzinfo=timezone.utc),
            ),
        ]
    )
    await db_session.commit()

    response = await client.get(
        f"/api/chat/conversations/{conversation_id}/messages",
        headers=auth_headers,
    )

    assert response.status_code == 200, response.text
    items = {item["content"]: item for item in response.json()["items"]}
    assert items["with metadata"]["metadata"] == {"action_type": "task_delegated"}
    assert items["without metadata"]["metadata"] is None


async def test_message_history_page_starts_with_the_latest_messages(
    client: AsyncClient, auth_headers, db_session
):
    conversation_id = await _create_conversation(client, auth_headers)
    started_at = datetime(2026, 1, 1, tzinfo=timezone.utc)
    db_session.add_all(
        [
            Message(
                conversation_id=conversation_id,
                role="user",
                content=f"message-{index}",
                created_at=started_at + timedelta(seconds=index),
            )
            for index in range(60)
        ]
    )
    await db_session.commit()

    response = await client.get(
        f"/api/chat/conversations/{conversation_id}/messages",
        headers=auth_headers,
    )

    assert response.status_code == 200
    payload = response.json()
    assert payload["total"] == 60
    assert len(payload["items"]) == 50
    assert payload["items"][0]["content"] == "message-59"
    assert payload["items"][-1]["content"] == "message-10"


async def test_stream_metadata_reconciles_the_durable_user_message(
    client: AsyncClient, auth_headers, monkeypatch
):
    monkeypatch.setattr(
        "routers.chat.classify_intent",
        lambda *args, **kwargs: _general_chat(),
    )
    conversation_id = await _create_conversation(client, auth_headers)

    with stub_ai():
        response = await client.post(
            "/api/chat/stream",
            headers=auth_headers,
            json={"conversation_id": conversation_id, "content": "remember me"},
        )

    first_payload = json.loads(_sse_payloads(response.text)[0])
    assert first_payload["conversation_id"] == conversation_id
    assert first_payload["user_message_id"].startswith("msg_")


async def test_sends_without_a_key_are_not_collapsed(
    client: AsyncClient, auth_headers, db_session
):
    """Older clients omit the key; they must keep working as distinct sends."""
    conversation_id = await _create_conversation(client, auth_headers)
    payload = {"conversation_id": conversation_id, "content": "again"}

    await client.post("/api/chat/send", headers=auth_headers, json=payload)
    await client.post("/api/chat/send", headers=auth_headers, json=payload)

    count = (
        await db_session.execute(
            select(func.count())
            .select_from(Message)
            .where(Message.conversation_id == conversation_id, Message.role == "user")
        )
    ).scalar_one()
    assert count == 2


async def test_stream_retry_with_same_key_does_not_duplicate(
    client: AsyncClient, auth_headers, db_session, monkeypatch
):
    monkeypatch.setattr(
        "routers.chat.classify_intent",
        lambda *args, **kwargs: _general_chat(),
    )
    conversation_id = await _create_conversation(client, auth_headers)
    payload = {
        "conversation_id": conversation_id,
        "content": "stream once",
        "idempotency_key": "stream-key",
    }

    with stub_ai():
        await client.post("/api/chat/stream", headers=auth_headers, json=payload)
        await client.post("/api/chat/stream", headers=auth_headers, json=payload)

    count = (
        await db_session.execute(
            select(func.count())
            .select_from(Message)
            .where(Message.conversation_id == conversation_id, Message.role == "user")
        )
    ).scalar_one()
    assert count == 1


# --- intent handling on the SSE path ------------------------------------


async def _general_chat():
    return IntentResult(intent="general_chat", params={})


async def _create_todo_intent():
    return IntentResult(intent="create_todo", params={"title": "Buy milk"})


async def test_streaming_chat_acts_on_a_task_intent(
    client: AsyncClient, auth_headers, db_session, monkeypatch
):
    """The SSE path used to ignore intents entirely, so Android could not
    create tasks by chatting. It must now perform the action."""
    monkeypatch.setattr(
        "routers.chat.classify_intent",
        lambda *args, **kwargs: _create_todo_intent(),
    )
    conversation_id = await _create_conversation(client, auth_headers)

    with stub_ai():
        resp = await client.post(
            "/api/chat/stream",
            headers=auth_headers,
            json={"conversation_id": conversation_id, "content": "add buy milk"},
        )

    assert resp.status_code == 200

    todos = (await db_session.execute(select(Todo).where(Todo.title == "Buy milk"))).scalars().all()
    assert len(todos) == 1

    stored = (
        await db_session.execute(
            select(Message).where(
                Message.conversation_id == conversation_id,
                Message.role == "assistant",
            )
        )
    ).scalars().all()
    assert len(stored) == 1
    assert stored[0].intent == "create_todo"
    # The action's own confirmation is returned, not a chat completion.
    assert "Hello there" not in stored[0].content


async def test_general_chat_still_streams_the_completion(
    client: AsyncClient, auth_headers, db_session, monkeypatch
):
    monkeypatch.setattr(
        "routers.chat.classify_intent",
        lambda *args, **kwargs: _general_chat(),
    )
    conversation_id = await _create_conversation(client, auth_headers)

    with stub_ai(StubAI(tokens=("Hi", "!"))):
        resp = await client.post(
            "/api/chat/stream",
            headers=auth_headers,
            json={"conversation_id": conversation_id, "content": "how are you"},
        )

    tokens = [
        json.loads(p)["token"]
        for p in _sse_payloads(resp.text)
        if p != "[DONE]" and "token" in json.loads(p)
    ]
    assert "".join(tokens) == "Hi!"

    stored = (
        await db_session.execute(
            select(Message).where(
                Message.conversation_id == conversation_id,
                Message.role == "assistant",
            )
        )
    ).scalars().all()
    assert stored[0].content == "Hi!"


async def test_intent_failure_falls_back_to_chat(
    client: AsyncClient, auth_headers, monkeypatch
):
    """A classifier outage must degrade to plain chat, not break the stream."""

    async def _boom(*args, **kwargs):
        raise RuntimeError("classifier down")

    monkeypatch.setattr("routers.chat.classify_intent", _boom)
    conversation_id = await _create_conversation(client, auth_headers)

    with stub_ai(StubAI(tokens=("ok",))):
        resp = await client.post(
            "/api/chat/stream",
            headers=auth_headers,
            json={"conversation_id": conversation_id, "content": "hello"},
        )

    payloads = _sse_payloads(resp.text)
    assert payloads[-1] == "[DONE]"
    tokens = [
        json.loads(p)["token"] for p in payloads if p != "[DONE]" and "token" in json.loads(p)
    ]
    assert "".join(tokens) == "ok"


async def _delegate_intent():
    return IntentResult(
        intent="delegate_task",
        params={"instruction": "Research battery suppliers", "task_type": "research"},
    )


class DelegatingStubAI(StubAI):
    """A provider the delegated run can actually execute against."""

    async def generate_completion(self, *, system_prompt, user_message):
        return f"Result for {user_message}"


async def test_streaming_chat_delegates_a_task(
    client: AsyncClient, auth_headers, db_session, monkeypatch
):
    """Delegation used to be skipped on SSE: Android got prose and no run."""
    from models.agent_run import AgentRun
    from models.agent_task import AgentTask

    monkeypatch.setattr(
        "routers.chat.classify_intent",
        lambda *args, **kwargs: _delegate_intent(),
    )
    conversation_id = await _create_conversation(client, auth_headers)

    with stub_ai(DelegatingStubAI()):
        resp = await client.post(
            "/api/chat/stream",
            headers=auth_headers,
            json={"conversation_id": conversation_id, "content": "research suppliers"},
        )
        assert resp.status_code == 200
        # Let the background run finish before the stub provider is removed.
        for _ in range(100):
            await asyncio.sleep(0.01)
            db_session.expire_all()
            statuses = (await db_session.execute(select(AgentRun.status))).scalars().all()
            if statuses and statuses[0] in {"waiting_review", "failed"}:
                break

    tasks = (
        await db_session.execute(
            select(AgentTask).where(AgentTask.conversation_id == conversation_id)
        )
    ).scalars().all()
    assert len(tasks) == 1
    assert tasks[0].instruction == "Research battery suppliers"
    run = (await db_session.execute(select(AgentRun))).scalars().one()
    assert run.agent_task_id == tasks[0].id
    assert run.status == "waiting_review"

    payloads = _sse_payloads(resp.text)
    tokens = [
        json.loads(p)["token"] for p in payloads if p != "[DONE]" and "token" in json.loads(p)
    ]
    assert "queued" in "".join(tokens) or "skill chain" in "".join(tokens)
    stored = (
        await db_session.execute(
            select(Message).where(
                Message.conversation_id == conversation_id,
                Message.role == "assistant",
                Message.intent == "delegate_task",
            )
        )
    ).scalars().all()
    assert len(stored) == 1
    assert json.loads(stored[0].metadata_json)["action_type"] == "task_delegated"


async def test_send_passes_on_the_senders_timezone(
    client: AsyncClient, auth_headers, chat_runtime
):
    conversation_id = await _create_conversation(client, auth_headers)
    resp = await client.post(
        "/api/chat/send",
        headers=auth_headers,
        json={
            "conversation_id": conversation_id,
            "content": "내일 3시 미팅",
            "timezone": "Asia/Seoul",
        },
    )
    assert resp.status_code == 202
    assert chat_runtime.timezones == ["Asia/Seoul"]
