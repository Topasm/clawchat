"""Large JSON is compressed for clients that accept it; event streams never are."""

import httpx
from fastapi import FastAPI
from fastapi.middleware.gzip import GZipMiddleware
from fastapi.responses import StreamingResponse

from main import app


async def _create_tasks(client, auth_headers):
    for index in range(5):
        response = await client.post(
            "/api/todos", headers=auth_headers, json={"title": f"Task {index}"}
        )
        assert response.status_code == 201


async def test_lists_are_compressed_only_when_the_client_accepts_it(client, auth_headers):
    await _create_tasks(client, auth_headers)

    packed = await client.get("/api/todos", headers={**auth_headers, "Accept-Encoding": "gzip"})
    plain = await client.get(
        "/api/todos", headers={**auth_headers, "Accept-Encoding": "identity"}
    )

    assert packed.headers["content-encoding"] == "gzip"
    assert int(packed.headers["content-length"]) < len(plain.content) / 2
    assert "content-encoding" not in plain.headers
    assert packed.json() == plain.json()


async def test_event_streams_are_not_held_back_for_compression():
    """Chat replies must reach the client token by token."""
    options = next(m.kwargs for m in app.user_middleware if m.cls is GZipMiddleware)
    streaming = FastAPI()
    streaming.add_middleware(GZipMiddleware, **options)

    @streaming.get("/stream")
    async def stream():
        async def tokens():
            for _ in range(200):
                yield "data: a word of the reply\n\n"

        return StreamingResponse(tokens(), media_type="text/event-stream")

    transport = httpx.ASGITransport(app=streaming)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as client:
        response = await client.get("/stream", headers={"Accept-Encoding": "gzip"})

    assert "content-encoding" not in response.headers
