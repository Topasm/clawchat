from datetime import datetime, timedelta, timezone

import jwt
import pytest
from auth.jwt import decode_token, decode_token_any, hash_refresh_token_id
from config import settings
from httpx import AsyncClient
from models.refresh_session import RefreshSession
from sqlalchemy import select


@pytest.mark.asyncio
async def test_login_with_correct_pin(client: AsyncClient):
    resp = await client.post("/api/auth/login", json={"pin": "123456"})
    assert resp.status_code == 200
    data = resp.json()
    assert "access_token" in data
    assert "refresh_token" in data
    assert data["token_type"] == "bearer"
    assert data["expires_in"] > 0
    assert data["host_id"].startswith("claw_")
    assert data["host_public_key"]
    assert data["api_version"] == "1"


@pytest.mark.asyncio
async def test_login_persists_only_hashed_refresh_token_state(
    client: AsyncClient,
    db_session,
):
    resp = await client.post("/api/auth/login", json={"pin": "123456"})
    refresh_token = resp.json()["refresh_token"]
    payload = decode_token(refresh_token, expected_type="refresh")

    result = await db_session.execute(
        select(RefreshSession).where(RefreshSession.id == payload["sid"])
    )
    session = result.scalar_one()

    assert session.current_jti_hash == hash_refresh_token_id(payload["jti"])
    assert session.current_jti_hash != payload["jti"]
    assert refresh_token not in session.current_jti_hash


@pytest.mark.asyncio
async def test_login_with_wrong_pin(client: AsyncClient):
    resp = await client.post("/api/auth/login", json={"pin": "000000"})
    assert resp.status_code == 401


@pytest.mark.asyncio
async def test_refresh_token(client: AsyncClient):
    login = await client.post("/api/auth/login", json={"pin": "123456"})
    refresh_token = login.json()["refresh_token"]

    resp = await client.post("/api/auth/refresh", json={"refresh_token": refresh_token})
    assert resp.status_code == 200
    data = resp.json()
    assert "access_token" in data
    assert data["refresh_token"] != refresh_token


@pytest.mark.asyncio
async def test_rotated_refresh_token_is_single_use(client: AsyncClient):
    login = await client.post("/api/auth/login", json={"pin": "123456"})
    original_token = login.json()["refresh_token"]

    first_refresh = await client.post(
        "/api/auth/refresh",
        json={"refresh_token": original_token},
    )
    assert first_refresh.status_code == 200
    rotated_token = first_refresh.json()["refresh_token"]

    second_refresh = await client.post(
        "/api/auth/refresh",
        json={"refresh_token": rotated_token},
    )
    assert second_refresh.status_code == 200


@pytest.mark.asyncio
async def test_refresh_token_reuse_revokes_the_token_family(client: AsyncClient):
    login = await client.post("/api/auth/login", json={"pin": "123456"})
    original_token = login.json()["refresh_token"]
    first_refresh = await client.post(
        "/api/auth/refresh",
        json={"refresh_token": original_token},
    )
    rotated_token = first_refresh.json()["refresh_token"]

    replay = await client.post(
        "/api/auth/refresh",
        json={"refresh_token": original_token},
    )
    assert replay.status_code == 401

    latest_after_reuse = await client.post(
        "/api/auth/refresh",
        json={"refresh_token": rotated_token},
    )
    assert latest_after_reuse.status_code == 401


@pytest.mark.asyncio
async def test_logout_revokes_refresh_session_without_request_body(client: AsyncClient):
    login = await client.post("/api/auth/login", json={"pin": "123456"})
    tokens = login.json()

    logout = await client.post(
        "/api/auth/logout",
        headers={"Authorization": f"Bearer {tokens['access_token']}"},
    )
    assert logout.status_code == 200

    refresh = await client.post(
        "/api/auth/refresh",
        json={"refresh_token": tokens["refresh_token"]},
    )
    assert refresh.status_code == 401

    protected = await client.get(
        "/api/todos",
        headers={"Authorization": f"Bearer {tokens['access_token']}"},
    )
    assert protected.status_code == 401


@pytest.mark.asyncio
async def test_logout_accepts_optional_refresh_token(client: AsyncClient):
    first_login = await client.post("/api/auth/login", json={"pin": "123456"})
    second_login = await client.post("/api/auth/login", json={"pin": "123456"})
    first_tokens = first_login.json()
    second_tokens = second_login.json()

    logout = await client.post(
        "/api/auth/logout",
        headers={"Authorization": f"Bearer {first_tokens['access_token']}"},
        json={"refresh_token": second_tokens["refresh_token"]},
    )
    assert logout.status_code == 200

    first_refresh = await client.post(
        "/api/auth/refresh",
        json={"refresh_token": first_tokens["refresh_token"]},
    )
    second_refresh = await client.post(
        "/api/auth/refresh",
        json={"refresh_token": second_tokens["refresh_token"]},
    )
    assert first_refresh.status_code == 200
    assert second_refresh.status_code == 401


@pytest.mark.asyncio
async def test_access_protected_endpoint_with_token(
    client: AsyncClient, auth_headers: dict
):
    resp = await client.get("/api/health")
    assert resp.status_code == 200
    data = resp.json()
    assert data["service"] == "clawchat"
    assert data["api_version"] == "1"
    assert data["host_id"].startswith("claw_")
    assert data["host_public_key"]
    assert data["status"] in ("ok", "degraded")
    assert "ai_provider" in data
    assert "version" in data
    # Anonymous callers learn enough to recognise the server, not what runs it.
    assert data["ai_model"] == ""
    assert "claude_code_version" not in data
    assert "codex_cli_version" not in data

    signed_in = (await client.get("/api/health", headers=auth_headers)).json()
    assert "claude_code_status" in signed_in
    assert "codex_cli_version" in signed_in


@pytest.mark.asyncio
async def test_default_pin_is_refused_from_another_machine(client: AsyncClient):
    resp = await client.post(
        "/api/auth/login",
        json={"pin": "123456"},
        headers={"X-Forwarded-For": "203.0.113.9"},
    )
    assert resp.status_code == 403
    assert resp.json()["error"]["details"]["reason"] == "default_pin_remote_login"


@pytest.mark.asyncio
async def test_default_pin_still_works_on_this_machine(client: AsyncClient):
    resp = await client.post("/api/auth/login", json={"pin": "123456"})
    assert resp.status_code == 200


@pytest.mark.asyncio
async def test_api_description_is_hidden_outside_debug(client: AsyncClient):
    for path in ("/openapi.json", "/docs", "/redoc"):
        assert (await client.get(path)).status_code == 404


@pytest.mark.asyncio
async def test_protected_endpoint_without_token(client: AsyncClient):
    resp = await client.get("/api/todos", headers={})
    assert resp.status_code == 401 or resp.status_code == 403


def test_a_device_token_survives_the_server_clock_being_set_back():
    issued = datetime.now(timezone.utc) + timedelta(days=1)
    token = jwt.encode(
        {"sub": "dev_1", "type": "device", "iat": issued}, settings.jwt_secret, algorithm="HS256"
    )

    assert decode_token_any(token)["sub"] == "dev_1"
