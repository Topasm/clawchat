"""Authenticated controls for CLI sessions on the connected server's host."""

from typing import Annotated

from fastapi import APIRouter, Depends, Path, Request
from sqlalchemy.ext.asyncio import AsyncSession

from auth.dependencies import get_current_user
from config import settings
from database import get_db
from exceptions import AppError
from execution.cli_sessions import CLISessionService
from schemas.cli_session import (
    CLIProvider,
    CLISessionActionRequest,
    CLISessionActionResponse,
    CLISessionDetailResponse,
    CLISessionListResponse,
    CLISessionStartRequest,
    CLISessionStartResponse,
    SessionComputersResponse,
)
from services.agents import session_start_service

router = APIRouter(dependencies=[Depends(get_current_user)])
SessionId = Annotated[str, Path(pattern=r"^[A-Za-z0-9][A-Za-z0-9_-]{0,127}$")]
# One instance for the process so its short-lived listing cache is shared by
# every client polling this host.
_default_service = CLISessionService()


def service(request: Request) -> CLISessionService:
    if not settings.cli_sessions_enabled:
        raise AppError(
            "CLI_SESSIONS_DISABLED", "CLI sessions are disabled on this host", 403
        )
    return (
        getattr(request.app.state, "cli_session_service", None) or _default_service
    )


@router.get("", response_model=CLISessionListResponse)
async def list_sessions(adapter: CLISessionService = Depends(service)):
    return await adapter.list()


@router.get("/computers", response_model=SessionComputersResponse)
async def list_session_computers(
    adapter: CLISessionService = Depends(service),
    db: AsyncSession = Depends(get_db),
):
    """Where a new session can start: each machine, its folders and its CLIs."""
    return SessionComputersResponse(
        computers=await session_start_service.list_computers(db, adapter)
    )


@router.post("", response_model=CLISessionStartResponse, status_code=201)
async def start_session(
    body: CLISessionStartRequest,
    adapter: CLISessionService = Depends(service),
    db: AsyncSession = Depends(get_db),
):
    if not body.prompt.strip():
        raise AppError("INVALID_MESSAGE", "Enter a message", 422)
    try:
        return await session_start_service.start(db, adapter, body)
    except AppError:
        raise
    except Exception as exc:
        raise AppError(
            "CLI_UNAVAILABLE",
            "The CLI did not confirm the new session. Check the list before trying again.",
            502,
        ) from exc


@router.get("/{provider}/{session_id}", response_model=CLISessionDetailResponse)
async def read_session(
    provider: CLIProvider,
    session_id: SessionId,
    adapter: CLISessionService = Depends(service),
):
    try:
        return await adapter.detail(provider, session_id)
    except AppError:
        raise
    except Exception as exc:
        raise AppError(
            "CLI_UNAVAILABLE",
            "Could not read this CLI session. Refresh and try again.",
            502,
        ) from exc


@router.post(
    "/{provider}/{session_id}/actions", response_model=CLISessionActionResponse
)
async def control_session(
    provider: CLIProvider,
    session_id: SessionId,
    body: CLISessionActionRequest,
    adapter: CLISessionService = Depends(service),
):
    if body.action == "message" and not (body.message or "").strip():
        raise AppError("INVALID_MESSAGE", "Enter a message", 422)
    try:
        await adapter.act(provider, session_id, body.action, body.message)
    except AppError:
        raise
    except Exception as exc:
        raise AppError(
            "CLI_UNAVAILABLE",
            "The CLI did not confirm the action. Refresh before retrying.",
            502,
        ) from exc
    return CLISessionActionResponse()
