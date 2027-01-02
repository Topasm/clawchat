"""External CLI sessions stay separate from ClawChat task execution attempts."""

from typing import Literal

from pydantic import BaseModel, Field

CLIProvider = Literal["codex", "claude"]


class CLISessionResponse(BaseModel):
    id: str
    provider: CLIProvider
    title: str
    cwd: str = ""
    status: Literal[
        "running", "waiting_input", "idle", "completed", "failed", "stopped", "unknown"
    ]
    kind: Literal["interactive", "background", "history"]
    updated_at: float | None = None
    waiting_for: str | None = None
    can_send: bool = False
    can_stop: bool = False
    can_restart: bool = False
    can_read: bool = False
    resume_command: str | None = None


class CLIProviderState(BaseModel):
    provider: CLIProvider
    connected: bool
    message: str | None = None


class CLISessionListResponse(BaseModel):
    sessions: list[CLISessionResponse]
    providers: list[CLIProviderState]


class CLISessionDetailResponse(BaseModel):
    session: CLISessionResponse
    output: str = ""


class CLISessionActionRequest(BaseModel):
    action: Literal["message", "stop", "restart"]
    message: str | None = Field(None, max_length=10_000)


class CLISessionActionResponse(BaseModel):
    accepted: bool = True


class SessionFolder(BaseModel):
    path: str
    #: The project that keeps this folder, or nothing for one a session already used.
    project_id: str | None = None
    project_title: str | None = None


class SessionComputer(BaseModel):
    """A machine a new session can be asked for, and why not when it cannot."""

    #: Nothing for the server's own machine before it is registered as a host.
    host_id: str | None = None
    label: str | None = None
    is_server: bool
    #: CLIs to choose from. Empty on another computer, which uses the one
    #: picked in its own ClawChat app.
    agents: list[CLIProvider] = []
    folders: list[SessionFolder] = []
    unavailable: Literal["offline", "no_cli", "no_folder"] | None = None


class SessionComputersResponse(BaseModel):
    computers: list[SessionComputer]


class CLISessionStartRequest(BaseModel):
    prompt: str = Field(min_length=1, max_length=10_000)
    #: Leave out for the server's own machine.
    host_id: str | None = None
    #: One of the folders offered for that computer.
    path: str = Field(min_length=1)
    #: Required on the server's own machine; another computer has its own setting.
    provider: CLIProvider | None = None


class CLISessionStartResponse(BaseModel):
    """What was started: a CLI session on the server, or a run on another computer."""

    provider: CLIProvider | None = None
    session_id: str | None = None
    run_id: str | None = None
