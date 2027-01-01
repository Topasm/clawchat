# Backend Guide

The ClawChat backend is a Python FastAPI server in the `server/` directory of the main repository. It handles REST API, SSE streaming, AI orchestration, and module CRUD.

## Directory Structure

```
server/
├── main.py                     # FastAPI app entry point (async lifespan)
├── config.py                   # Pydantic Settings from .env
├── database.py                 # Async SQLAlchemy engine + session factory
├── openapi.json                # Deterministic checked-in API contract snapshot
├── domain/
│   ├── task.py                 # Canonical TaskStatus lifecycle enum
│   └── task_relationship.py    # Canonical relationship-type enum
├── utils/                      # IDs, serialization, vault paths, and atomic-file helpers
├── constants.py                # Shared constants (SYSTEM_PROMPT)
├── exceptions.py               # AppError hierarchy + error handler
├── pyproject.toml              # Python dependency declarations
├── uv.lock                     # Reproducible dependency lock
├── .env.example                # Example environment config
├── routers/
│   ├── __init__.py
│   ├── auth.py                 # POST /api/auth/* (login, refresh, logout)
│   ├── chat.py                 # SSE /stream, message CRUD, conversations
│   ├── todo.py                 # Full CRUD /api/todos + organize, delegate, plan
│   ├── task_relationship.py    # Validated normalized edges /api/task-relationships
│   ├── tasks.py                # Task management /api/tasks (planning, agent tasks)
│   ├── calendar.py             # Full CRUD /api/events
│   ├── attachment.py           # File upload/download /api/attachments
│   ├── admin.py                # Admin dashboard /api/admin/* (11 endpoints)
│   ├── obsidian.py             # Obsidian vault /api/obsidian/* (health, index, CLI, queue)
│   ├── search.py               # GET /api/search
│   ├── settings.py             # User settings /api/settings
│   ├── today.py                # GET /api/today (dashboard aggregation)
│   ├── pairing.py              # Device pairing /api/pairing
│   ├── capabilities.py         # Runtime/client capability discovery
│   ├── voice.py                # Voice transcription proxy
│   └── notifications.py        # POST /api/notifications/register-token
├── models/
│   ├── __init__.py
│   ├── conversation.py         # Conversation model
│   ├── message.py              # Message model (role, content, message_type, intent)
│   ├── todo.py                 # Todo model (status, priority, completed_at, tags)
│   ├── task_relationship.py    # Directed typed task links with FK/unique constraints
│   ├── data_migration_marker.py # Crash-safe runtime data-migration completion markers
│   ├── event.py                # Event model (start/end time, is_all_day, reminder, tags)
│   ├── attachment.py           # Attachment model (filename, content_type, todo_id)
│   ├── agent_task.py           # AgentTask model (queued async work)
│   ├── host_identity.py        # Stable desktop host identity
│   ├── refresh_session.py      # Refresh-token session lifecycle
│   ├── paired_device.py        # PairedDevice model (device pairing)
│   └── user_settings.py        # UserSettings model
├── schemas/
│   ├── __init__.py
│   ├── common.py               # PaginatedResponse
│   ├── auth.py                 # Login/token schemas
│   ├── chat.py                 # SendMessageRequest, MessageEditRequest, conversation/message responses
│   ├── todo.py                 # TodoCreate, TodoUpdate, TodoResponse
│   ├── task_relationship.py    # Relationship create/update/response contracts
│   ├── calendar.py             # EventCreate, EventUpdate, EventResponse
│   ├── task.py                 # Task management schemas
│   ├── bulk.py                 # Bulk operation schemas
│   ├── attachment.py           # AttachmentResponse
│   ├── admin.py                # Admin response models (overview, AI config, activity, sessions, config, data, purge, reindex, backup)
│   ├── today.py                # TodayResponse
│   ├── search.py               # SearchHit, search response schema
│   ├── settings.py             # User settings schemas
│   ├── pairing.py              # Device pairing schemas
│   ├── capabilities.py         # Capability response schemas
│   ├── claude_code.py          # Claude Code integration schemas
├── services/                    # Domain packages; the import graph is a DAG,
│   │                            # leaf-first: vault < tasks < ai < review <
│   │                            # calendar < planning < notifications < agents < chat
│   ├── ai/                      # Provider clients: ai_service (Ollama + OpenAI-compatible),
│   │                            # claude_code_provider, codex_api_provider (Responses API)
│   ├── vault/                   # Obsidian CLI wrapper + write queue, vault context/export,
│   │                            # file indexing, watcher, durable post-commit outbox
│   ├── tasks/                   # Todo CRUD, relationships (DAG checks), placement,
│   │                            # execution + telemetry, projects, recurrence,
│   │                            # graph revision/insight primitives
│   ├── review/                  # Review items, artifacts, agent-run review handoff
│   ├── calendar/                # Event CRUD, recurring expansion, scheduling suggestions
│   ├── planning/                # Plan capture/validation/versioned apply, inbox triage
│   ├── notifications/           # Daily briefing, weekly review, reminders, nudges, push
│   ├── agents/                  # Agent task pipeline, run lifecycle, delegation,
│   │                            # OpenCode and Orca providers, interrupted-run recovery
│   ├── relay/                   # Host identity, relay connector + crypto
│   ├── chat/                    # orchestrator (routes intents, streams over WebSocket),
│   │                            # intent_classifier, conversation_context,
│   │                            # intent_handlers/ (per-intent registry)
│   ├── admin_service.py         # Cross-domain read model: counts, storage, uptime, purge
│   ├── database_backup.py       # Daily and before-update database copies, retention
│   ├── search_service.py        # Cross-domain read model: FTS5 full-text search
│   ├── rate_limiter.py          # Transport-level login/pairing throttles
│   └── scheduler.py             # Process-wide loops (reminders, briefing, queue flush)
├── ws/
│   ├── __init__.py
│   ├── manager.py              # WebSocket ConnectionManager
│   └── handler.py              # WebSocket message router
├── auth/
│   ├── __init__.py
│   ├── jwt.py                  # JWT creation and verification
│   └── dependencies.py         # get_current_user FastAPI dependency
└── data/
    ├── clawchat.db             # SQLite database (auto-created)
    └── uploads/                # Uploaded attachment files (auto-created)
```

## Key Modules

### `main.py` — Application Entry Point

Uses FastAPI's async lifespan to initialize the database, AI service, and orchestrator at startup.

```python
@asynccontextmanager
async def lifespan(app: FastAPI):
    await init_db()

    ai_service = AIService(
        base_url=settings.ai_base_url,
        api_key=settings.ai_api_key,
        model=settings.ai_model,
        provider=settings.ai_provider,  # "ollama" or "openai"
    )
    app.state.ai_service = ai_service
    app.state.session_factory = async_session_factory

    app.state.orchestrator = Orchestrator(
        ai_service=ai_service,
        ws_manager=ws_manager,
        session_factory=async_session_factory,
    )

    app.state.ai_connected = await ai_service.health_check()
    yield
    await ai_service.close()
```

### `services/ai/ai_service.py` — AI Service

Supports two LLM providers with automatic routing based on the `provider` config:

| Provider | Streaming Endpoint          | Format                            |
| -------- | --------------------------- | --------------------------------- |
| `ollama` | `POST /api/chat`            | NDJSON (one JSON object per line) |
| `openai` | `POST /v1/chat/completions` | SSE (`data: {...}` lines)         |

Function calling (for intent classification) always uses the OpenAI-compatible endpoint, which Ollama also supports.

### `routers/chat.py` — Chat Router

Handles two streaming paths:

| Endpoint                | Transport                    | Use Case                                            |
| ----------------------- | ---------------------------- | --------------------------------------------------- |
| `POST /api/chat/stream` | SSE                          | Primary — client streams tokens directly            |
| `POST /api/chat/send`   | WebSocket (via orchestrator) | Background — intent classification + module routing |

SSE streaming flow:

1. Save user message to DB
2. Load last 20 messages as context
3. Pre-create assistant message ID
4. Stream: meta event → token events → `[DONE]`
5. Save accumulated assistant message with fresh DB session

Message CRUD:

- `DELETE .../messages/:id` — delete a message
- `PUT .../messages/:id` — edit message content

### `services/chat/orchestrator.py` — Intent Orchestrator

Routes classified intents to real service calls:

```
general_chat      → LLM streaming via WebSocket
create_todo       → todo_service.create_todo()
query_todos       → todo_service.get_todos()
update_todo       → todo_service.update_todo()
delete_todo       → todo_service.delete_todo()
complete_todo     → todo_service.complete_todo()
create_event      → calendar_service.create_event()
query_events      → calendar_service.get_events()
update_event      → calendar_service.update_event()
delete_event      → calendar_service.delete_event()
search            → search_service.search()
delegate_task     → skills.selector → agent_task_service (skill chain execution)
daily_briefing    → briefing_service.generate_briefing()
suggest_time      → scheduling_service (time suggestion)
check_conflicts   → scheduling_service (conflict detection)
analyze_schedule  → scheduling_service (schedule analysis)
```

### Obsidian Vault Integration

The server integrates with Obsidian vaults via the official Obsidian CLI (using `key=value` parameter syntax). All CLI operations fall back to direct filesystem access if the CLI is unavailable.

**CLI command syntax** (matches [official Obsidian CLI](https://obsidian.md/help/Extending+Obsidian/Obsidian+CLI)):

```
obsidian version                              # Health check
obsidian create path=<path> content=<text>    # Create document
obsidian append path=<path> content=<text>    # Append to document
obsidian rename path=<path> name=<name>       # Rename (updates internal links)
obsidian move path=<path> to=<new_path>       # Move (updates internal links)
obsidian search query=<text>                  # Full-text search
obsidian files folder=<path>                  # List vault files
obsidian commands                             # List plugin commands
obsidian command id=<command_id>              # Execute plugin command
```

**Write queue**: Failed CLI operations are queued to `/data/obsidian_write_queue.json` and replayed when the Companion Node comes online. The scheduler periodically flushes the queue.

**Sync modes** (`OBSIDIAN_SYNC_MODE`): `filesystem` (direct file access), `livesync` (CouchDB + LiveSync plugin), or `disabled`.

**Projects**: a folder holding a `TODO.md` is a project. With a project root set (`OBSIDIAN_PROJECT_ROOT`, or Settings → Obsidian), every folder directly under it is one too; those without a `TODO.md` are listed with `has_todo: false` and Settings offers to create one.

**Startup**: the saved Obsidian options and the CLI write queue load before the server answers; the vault index (tens of seconds on a large vault behind the CLI) is built in the background afterwards, so `/api/health` is not held up by it.

### Inbox Pipeline & Skill-Based Agents

New todos captured via quick-capture enter the inbox pipeline (`inbox_pipeline_service.py`):

1. LLM classifies the todo and suggests relevant skills (`suggested_skills`)
2. Built-in skills: `plan`, `research`, `summarize`, `draft`, `code_review`, `data_analysis`, `obsidian_sync`, `prioritize`
3. Skills are registered in `server/skills/` (registry pattern via `SkillDef` dataclass)
4. Projects bind skills via `Todo.enabled_skills` (JSON array), tasks execute them via `AgentTask.skill_chain`

The `POST /api/todos/{id}/organize` endpoint triggers the pipeline as a background task with a fresh DB session (via `session_factory`, not the request-scoped session).

Captures are filed without a click (`inbox_routing_service.py`): a title naming one upcoming date (`inbox_deadline.py`) becomes a task due then as the capture is created; otherwise the classifier's `kind` decides however sure it is, and the routing keeps `kind_confidence` so a client can mark an unsure row; only a capture it could not read waits for the user. Phone captures arrive as `captured` and are filed the same way. Each move writes an `InboxRouting` with the item's prior state, so undo restores it under the same id. Turning `inboxAutoOrganize` off in settings restores the old behaviour, planning included.

Delegation: `POST /api/todos/{id}/delegate` accepts `{ "skill_id": "research" }`, creates an `AgentTask` with a `skill_chain`, and runs the skill executor. The user-approved path also sends `require_ready=true` and `approved=true`; it recomputes graph readiness and atomically claims `pending → in_progress` before creating a single Run. Legacy `agent_type` and delegation without the Ready guard remain supported for compatibility.

Agent Run review items include a deterministic approval-impact projection from
canonical Graph Insights. Approve, reject, and request-changes transitions use
a Run-level compare-and-set so concurrent decisions have one winner. Approval
returns the applied graph revision and the downstream Tasks that actually
became Ready. A failed, cancelled, or Review-rejected latest Run can use
`POST /api/runs/{run_id}/return-to-ready`; the service preserves Run history,
conditionally changes only `Todo.in_progress → pending`, and reports whether
the recovered Task is now Ready or Blocked.

Skills are executed sequentially in a chain — each skill's output feeds as context to the next (e.g. `research → summarize → draft`). LLM-based skill selection (`skills/selector.py`) replaces the old keyword-based `detect_agent_type()` heuristic.

### `services/chat/intent_classifier.py` — Intent Classification

Uses LLM function calling to classify user messages into 16 actionable intents with parameter extraction.

## Configuration

All configuration via environment variables, loaded by Pydantic Settings in `config.py`.

### `.env` Variables

```bash
# Server
HOST=0.0.0.0
PORT=8000

# Database (async SQLite)
DATABASE_URL=sqlite+aiosqlite:///./data/clawchat.db
AUTO_BACKUP_ENABLED=true                    # Daily copy + one before each schema update
AUTO_BACKUP_KEEP=7                          # Daily copies to keep

# Authentication
JWT_SECRET=your-secret-key-change-in-production
JWT_EXPIRY_HOURS=24
PIN=123456

# AI Provider
AI_PROVIDER=ollama                          # "ollama", "openai", "claude_code", "codex_cli", or "codex"
AI_BASE_URL=http://localhost:11434          # Ollama default
AI_API_KEY=                                 # Optional gateway bearer token
AI_MODEL=llama3.2                           # Model name

# Codex via OpenAI Responses API (optional)
CODEX_API_BASE_URL=https://api.openai.com/v1
CODEX_API_KEY=                              # OPENAI_API_KEY also works
CODEX_API_KEY_FILE=                         # Optional protected secret file
CODEX_MODEL=gpt-6-sol
CODEX_REASONING_EFFORT=medium

# Local Codex CLI (optional; uses the existing `codex login`)
CODEX_CLI_MODEL=gpt-6-luna                # Empty uses ~/.codex/config.toml

# Local Claude Code CLI (optional; uses the existing `claude` login)
CLAUDE_CODE_MODEL=sonnet                    # Empty uses the CLI's own default

# File Uploads
UPLOAD_DIR=data/uploads                     # Directory for uploaded files
MAX_UPLOAD_SIZE_MB=10                       # Max file size in MB
ALLOWED_EXTENSIONS=jpg,jpeg,png,gif,webp,svg,pdf,txt,md,zip

# Scheduler (optional)
ENABLE_SCHEDULER=false
BRIEFING_TIME=08:00                         # Daily briefing time (HH:MM)
REMINDER_CHECK_INTERVAL=5                   # Minutes between reminder checks
DEBUG=false

# Obsidian Vault Integration (optional)
OBSIDIAN_VAULT_PATH=                        # Absolute path to vault
OBSIDIAN_CLI_COMMAND=                       # Path to obsidian CLI binary
OBSIDIAN_SYNC_MODE=filesystem               # "livesync", "filesystem", or "disabled"
OBSIDIAN_PROJECT_TODO_FILENAME=TODO.md      # Filename to scan for project todos
OBSIDIAN_PROJECT_ROOT=                      # Folder whose subfolders are all projects (Settings overrides)
OBSIDIAN_SCAN_INTERVAL_MINUTES=5            # Polling fallback interval
```

## API Contract Workflow

FastAPI/Pydantic owns the wire schema. `TaskStatus` and
`TaskRelationshipType` are defined in `server/domain/`, exported as named
OpenAPI enums, and generated into the React and Android clients. Generated
files must not be edited directly.

```bash
# Run from the repository root after a server contract change
npm run generate:api

# CI-style drift checks: live FastAPI schema vs snapshot, then client contracts
uv run --project server --locked python scripts/export-openapi.py --check
npm run check:api-contract
```

The generation pipeline updates:

- `server/openapi.json`
- `src/app/generated/contracts/taskStatus.ts`
- `src/app/generated/contracts/taskRelationshipType.ts`
- `android/core/src/main/java/com/clawchat/android/core/data/model/TaskStatus.kt`
- `android/core/src/main/java/com/clawchat/android/core/data/model/TaskRelationshipType.kt`

The same command also recreates the ignored Orval React Query client under
`src/app/generated/`; only the small runtime enum contracts are checked in
from that tree.

The canonical lifecycle values are `pending`, `in_progress`, `completed`, and `cancelled`. Dependency-derived `blocked` state is intentionally outside this enum.

## Development Setup

```bash
# From the repository root, install locked backend dependencies
uv sync --project server --locked

# Copy and edit the root environment config used by the standard commands
cp .env.example .env

# Start development server
uv run --project server --locked uvicorn main:app --app-dir server --reload --host 0.0.0.0 --port 8000
```

The server is now accessible at `http://localhost:8000`.

- Swagger docs: `http://localhost:8000/docs`
- ReDoc: `http://localhost:8000/redoc`

## Connecting the Client

In the ClawChat client, go to Settings and set the server URL to `http://localhost:8000` (or your server's address). Enter the PIN configured in `.env` to authenticate.
