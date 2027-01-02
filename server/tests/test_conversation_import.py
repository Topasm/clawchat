"""Bringing a backed-up conversation back with what was said in it."""

MESSAGES = [
    {"role": "user", "content": "first", "created_at": "2026-12-01T09:00:00+09:00"},
    {"role": "assistant", "content": "second", "created_at": "2026-12-01T00:00:05Z"},
]


async def _import(client, auth_headers, **body):
    return await client.post(
        "/api/chat/conversations/import",
        headers=auth_headers,
        json={"title": "Old chat", "messages": MESSAGES, **body},
    )


async def test_messages_keep_their_order_and_times(client, auth_headers):
    created = await _import(
        client,
        auth_headers,
        is_main_thread=True,
        created_at="2026-12-01T00:00:00Z",
        updated_at="2026-12-01T00:00:05Z",
    )
    assert created.status_code == 201
    assert created.json()["updated_at"] == "2026-12-01T00:00:05Z"
    assert created.json()["metadata"] is None

    detail = await client.get(
        f"/api/chat/conversations/{created.json()['id']}", headers=auth_headers
    )
    assert [(m["role"], m["content"], m["created_at"]) for m in detail.json()["messages"]] == [
        ("user", "first", "2026-12-01T00:00:00Z"),
        ("assistant", "second", "2026-12-01T00:00:05Z"),
    ]


async def test_a_project_keeps_one_thread_of_its_own(client, auth_headers):
    project = (
        await client.post("/api/projects", headers=auth_headers, json={"title": "Paper"})
    ).json()
    scope = {"project_id": project["id"], "is_main_thread": True}

    first = (await _import(client, auth_headers, **scope)).json()
    second = (await _import(client, auth_headers, **scope)).json()

    assert first["project_todo_id"] == second["project_todo_id"] == project["root_task_id"]
    assert first["metadata"] is None
    assert second["metadata"] == {"origin": "import"}
    own = await client.get(
        f"/api/chat/conversations/by-project/{project['root_task_id']}", headers=auth_headers
    )
    assert own.json()["id"] == first["id"]


async def test_an_unknown_project_stores_nothing(client, auth_headers):
    assert (await _import(client, auth_headers, project_id="gone")).status_code == 404
    listed = await client.get("/api/chat/conversations", headers=auth_headers)
    assert listed.json()["total"] == 0
