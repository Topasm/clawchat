# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

ClawChat is a privacy-first, self-hosted agentic todo app that turns captured work into structured plans, runs approved ready tasks with AI agents, and routes results through human review. It unifies tasks, graphs, calendar, documents, agents, and chat across web, Tauri desktop, and native Android clients backed by one FastAPI server and one SQLite database.

## Setup & Development

```bash
make setup                  # Install frontend + backend deps, create .env
make dev                    # Start frontend (:5173) + backend (:8000) together
```

Or use npm directly:
```bash
npm run dev:full            # Same as make dev (uses concurrently)
npm run dev                 # Frontend only (Vite)
npm run dev:tauri           # Tauri + Vite (desktop)
npm run test                # Run all Vitest tests
npm run typecheck           # TypeScript check (tsconfig.app.json)
npm run build               # Typecheck + production web build
npm run generate:api        # Refresh OpenAPI plus generated TS/Kotlin contracts
npm run readme:media        # Re-render docs/media (README screenshots + walkthrough GIF)
```

Single test file: `npx vitest run src/app/stores/__tests__/useAuthStore.test.ts`

Backend only: `make dev-backend` or `uv run --project server --locked uvicorn main:app --app-dir server --reload --host 0.0.0.0 --port 8000`

### Docker

```bash
docker compose up --build -d                    # Server only (BYO LLM)
docker compose --profile ollama up --build -d   # Server + Ollama
```

Server config is via environment variables (see `.env.example`). Key vars: `AI_PROVIDER` (`ollama`, `openai`, `claude_code`, or `codex`), `AI_BASE_URL`, `AI_MODEL`, `CODEX_API_KEY`/`OPENAI_API_KEY`, `CODEX_MODEL`, and `PIN`. CLI providers pick their own cost tier: `CLAUDE_CODE_MODEL` (default `sonnet`, passed to `claude --model`; empty defers to the CLI default) and `CODEX_CLI_MODEL` (default `gpt-6-luna`; empty defers to `~/.codex/config.toml`). `JWT_SECRET` auto-generates if not set. For remote access: `PUBLIC_URL` (backend, used in pairing QR codes), `VITE_DEFAULT_SERVER_URL` (frontend build-time default).

## Architecture

### Two-process system

- **Frontend:** React 18 + TypeScript, built with Vite. Runs in browsers and Tauri. iOS is not a supported target.
- **Backend:** Python FastAPI async server. Communicates via REST + SSE (streaming chat) + WebSocket (real-time sync).

### Frontend (`src/`)

- **Pages** (`src/app/pages/`): Today, Chat, Kanban, Calendar, Settings, Admin, etc.
- **State**: Zustand stores (`src/app/stores/`) for auth, chat, modules (todos/events), settings, toasts. Server state via TanStack React Query (`src/app/hooks/`).
- **API layer**: Axios client with JWT token refresh (`src/app/services/apiClient.ts`), SSE client for streaming chat, WebSocket client for real-time.
- **Styling**: Plain CSS with BEM naming using `.cc-` prefix. Theme via CSS custom properties. Files in `src/styles/`.
- **TypeScript config**: `tsconfig.app.json` covers the renderer. Root `tsconfig.json` references that project.
- **Tests**: Vitest + jsdom + Testing Library. Tests live in `__tests__/` directories adjacent to source. Setup in `src/test/setup.ts`.

### Backend (`server/`)

- **Routers** (`server/routers/`): auth, chat, todo, tasks, calendar, search, admin, attachment, obsidian, etc.
- **Services** (`server/services/`): Business logic layer. Key services:
  - `ai_service.py` — LLM client (Ollama or OpenAI-compatible)
  - `intent_classifier.py` — Classifies user intent via LLM function calling
  - `orchestrator.py` — Routes classified intents to appropriate service
  - `scheduler.py` — Background tasks (reminders, daily briefing, queue flush)
  - `inbox_pipeline_service.py` — Inbox classification + skill suggestion
- **Skills** (`server/skills/`): Composable agent capabilities (registry pattern). Built-in skills are Agent Skills `SKILL.md` files in `server/skills/builtin/<name>/` (plan, research, summarize, draft, code-review, data-analysis, obsidian-sync, prioritize, weekly-review): the body is the system prompt, ClawChat fields live under `metadata`, and the skill id is the name with hyphens as underscores (`code_review`). Edit the files, not Python; the same directory is handed to OpenCode runs, and worker and Orca runs (which hand the frozen instruction to a CLI) get the chain's skill text in that instruction. `metadata.mcp-servers` limits which MCP servers or `server__tool` names a skill is offered (absent = all, `none` = none). The user's own skills load from `SKILLS_DIR` (default `data/skills`) after the built-ins and replace a built-in of the same name. Skills are chained on AgentTask and executed sequentially.
- **Chat tools** (`server/services/chat/chat_tools.py`): a chat reply may call web search and MCP servers marked read-only; approval-required servers stay with delegated runs because a chat turn has no run to park in Attention. Tool use is reported as a `tool_activity` event (SSE key / WS type) before the reply text.
  - `obsidian_cli_service.py` — Obsidian CLI wrapper (official `key=value` syntax) + write queue
  - `obsidian_context_service.py` / `obsidian_export_service.py` / `obsidian_vault_indexer.py` — Vault integration
- **Models** (`server/models/`): SQLAlchemy async ORM models (conversation, message, todo, event, attachment, etc.)
- **Schemas** (`server/schemas/`): Pydantic request/response schemas. FastAPI OpenAPI is snapshotted in `server/openapi.json`; canonical runtime contracts such as `TaskStatus` and `TaskRelationshipType` are generated for TypeScript and Kotlin.
- **Auth**: PIN-based login, JWT tokens (`server/auth/`).

### AI Data Flow

User message → SSE stream to `/api/chat/stream` → intent classification via LLM function calling → orchestrator dispatches to service (todo/calendar/etc.) → DB update → streamed response back to client.

### Tauri (`src-tauri/`)

The Rust shell supervises the FastAPI sidecar and provides secure storage, tray, updater, Obsidian, notification, and desktop lifecycle commands through `src/app/platform/`.

### Android (`android/`)

Native Kotlin + Jetpack Compose app. Multi-module Gradle project (app, core, feature modules, widget). Uses Hilt DI, Retrofit/OkHttp, DataStore, Navigation Compose. Connects to the backend via REST + SSE. Pairs with desktop via 6-digit code or QR, or falls back to PIN login.

## Key Conventions

- CSS class prefix: `.cc-` (e.g., `.cc-chat-panel`, `.cc-kanban-board`)
- Frontend path alias: none configured — use relative imports
- Backend runs from `server/` directory; imports are relative to that root
- Run `npm run generate:api` after a server contract change; never hand-edit generated TypeScript/Kotlin runtime enum values
- Task status is server-owned: `pending | in_progress | completed | cancelled`; `blocked` is derived from dependencies
- Screens never show raw run/plan/review states: `src/app/utils/taskStage.ts` maps them to five steps (Captured → Plan → Run → Review → Done) plus two badges (needs input, failed), and every task row, task page and run card uses it. Keep the accent for the current step and the one primary button. An Android list row tells its state as one coloured word (`TaskStageLabel` / `TaskStageState.tone()`), and says nothing for a task that has only been captured; the five steps are on the task page
- A deadline reads the same on both clients: Today / Tomorrow / Overdue, otherwise the day (year only when it is another one), plus the clock time when it has one (23:59 local means none). Web: `formatDueDate`; Android: `dueLabel` / `ClawDueText` in core, which also own the colour (overdue red, today accent, tomorrow amber). Section headings are neutral, and web content sits in cards on `--cc-radius-card`
- Android task and event rows lie flat on the page (`ClawListSection` / `ClawPlainRows`, text from `ClawTaskText`) under a grey `ClawGroupTitle`, and a row becomes a card only while it is swiped. Cards (`MaterialTheme.shapes.large`) are for things that open something else: sessions, chats, runs, what needs the user. Dark is near black so cards part from it by brightness; icons are `ClawIcons` / `HomeIcons` outlines, never Material's filled ones
- Android list rows swipe through one component, `SwipeToDismissCard` in core: right completes (or reopens) on release, left uncovers a delete tile that must be tapped. A list a completed task leaves, such as This week, offers Undo
- A task's unfinished prerequisites are server-owned too: list and get responses carry `open_prerequisites` (id + title) for active tasks, and every row (web `TaskListView`/`TaskCard`, Android `TaskRow`) prints "Waiting on · ‹task›" from it rather than recomputing from relationships. The line is grey with a pause mark, amber only when the blocked task is itself overdue, and names the prerequisite as a button to that task
- What waits on the user is counted in one place, `src/app/hooks/useNeedsYou.ts` (questions, pending reviews, failed runs that are still the newest attempt of their work): the sidebar badge and project dots, the app icon, Today's card and Progress all read it, so never count runs or reviews separately for a badge. Today starts the loop (a row opens `/attention?item=<id>`), Progress hands focus to the next item as each is settled, and an empty Progress leads back to Today
- On the desktop every page title is 20px on one line with the sidebar's buttons (centre 32px from the top: `--cc-content-pad-top` plus a 32px line), and a page's own controls sit at the far end of that line. Whatever is open or chosen takes `--cc-nav-selected` / `--cc-selected-surface`, a wash of the accent, never an outline. The task list puts the tasks behind `useNeedsYou().taskIds` first under "Needs you"
- The desktop shell's two toolbars (`Layout.tsx`, `cc-window-toolbar`) never move: sidebar, search, back and forward at the top left, AI and the right panel at the top right, whether a panel is open or not (⌘B, ⌥⌘B). So a pane never draws its own close button and leaves 84px free at the end of its header. The right panel reopens on the task last open on that screen. A delegated task's state is told once, by `TaskTimeline` (model in `utils/taskTimeline.ts`): earlier steps and attempts folded, the current step open with its result and one button, then what comes next
- On Android, Sessions, Search, Devices and Settings cover the screen from below and close by being pulled down (`NavigationCapabilities.closesByPullDown`, `PullDownDestination`). The pull is sent to the NavHost as a back gesture, which is what shows the screen behind, so a page with a `BackHandler` of its own or with pull-to-refresh must stay out. Sessions lists runs and CLI sessions together (`sessionRows`) plus the computers; `ExecutionHostResponse.is_online` is decided by the server, never from the phone's clock
- Review risk is assessed by the server when a run stops for review (`services/review/run_risk.py`): `low` only when every skill in the chain is read-only and the run called no tool at all; `read_only_tools` when such a chain only looked things up (web search, a server the user marked read-only, `vault_search`/`vault_read`, OpenCode's read tools) with no permission request and no recorded file change; a vault-writing chain is `high`; everything else, a call that needed permission included, is `medium`. Brokered calls are read from `agent_tool_calls` (a `decided_at` means it needed permission), executor-run tools from run events. Only a project's own policy adopts `read_only_tools` (below), never the phone's one-tap Approve. An automation with `auto_approve_low_risk` adopts low-risk results as they land and keeps the approved review item as the record; the review card's "Don't ask next time" checkbox and the phone's Approve action (push data `risk_level`) both key off this, so never widen what counts as low. The card shows the checkbox only when the server says so (`metadata.automation.offer_skip_review`: a low-risk result, after two results in a row were approved untouched, or while the job already skips review); results adopted without asking carry `auto_approved`, and Today lists them with the one place to turn skipping back off
- A project's autonomy policy (`projects.autonomy`: `manual | auto_start | auto_start_and_accept`, with `default_skill_chain`) is run by `services/automation/project_autonomy_service.start_ready_tasks` after a review approval frees tasks, after a plan proposal is applied, and when the policy is switched on. It hands every ready leaf with no active run to `delegate_todo_to_skill` (`require_ready`, `approved`; the task-status CAS is the single winner), records `provenance: policy` in the task payload (run responses carry `provenance`, review metadata `policy`), never runs `plan`, never starts work for a machine that is off, and stops at `PROJECT_AUTONOMY_DAILY_CAP` runs per project per UTC day, saying so once a day in the project thread. `auto_start_and_accept` adopts only the policy's own `low` and `read_only_tools` results (`POLICY_APPROVED_NOTE`); `medium`/`high` always wait
- Task relationships are server-owned rows in `task_relationships`; for `depends_on`, source is the dependent task and target is its prerequisite. `todos.depends_on` is a deprecated compatibility shadow, not a client read model
- A workspace path is meaningless without its machine: projects record a path per host in `project_host_paths` and name one `execution_host_id` to run on. Work never falls back to another host, and nothing is queued for a machine that is off: delegating to an unreachable host is refused with `EXECUTION_HOST_UNAVAILABLE`, which is distinct from the work being unconfigured. `projects.execution_workspace_path` is a compatibility shadow
- The desktop app can act as a worker: its renderer polls for runs addressed to that machine and the Rust shell runs the CLI there, with write access confined to the project's bound path. Off by default and tied to the window — a worker exists only while its app runs
- One server per database (ADR 021): the server locks `<db>.lock` before `init_db` and records pid/port/`SERVER_OWNER` in `<db>.owner.json`; a second server exits (`ClawChat database in use`, code 75 from the packaged entry). `clawchat-tauri --server-only` runs the bundled server without a window, with the window's folders, settings and environment (`ServerSupervisor::server_process`), for a systemd user service. The window uses a server that already holds the database and never stops one it did not start; a restart for new settings SIGTERMs it and whoever claims next reads them
- The server backs up its own database (`services/database_backup.py`) into `backups/` beside it: one copy per local calendar day, whatever `ENABLE_SCHEDULER` says, and one in `init_db` before Alembic changes an existing schema, where a failed copy stops the startup. Retention is per kind and never touches the admin screen's copies or the oldest copy from the revision being updated, since a half-failed update is retried on every start
- Device data sources: a desktop app can offer a local folder (an Obsidian vault first) to one workspace, read-only. Home checks each list/read/search against the shared and held-back folders, relays it through `data_source_queries`, and keeps only a light index (paths, titles, dates) plus the audit trail -- never contents, and never the folder's path on the device. Machines collect requests with the long poll `POST /api/execution-hosts/{id}/data-queries/claim`, kept apart from `jobs/claim`; asking marks the sources online without offering the machine for runs. Two per-source switches, both off and both set only by the machine's own registration: `ai_access` offers the source to chat and agents as `vault_search`/`vault_read` (plus `vault_add_task` with writes; a skill's `mcp-servers` names them `vault`), logged as `chat:<id>`/`run:<id>`; `allow_writes` permits one change, appending a task line to a shared `TODO.md`, which waits as a `data_source_write` review item and is sent only on approval to an online machine that also allows writes locally
- OpenCode (`OPENCODE_ENABLED`) is an execution backend like Orca, not a chat provider: each run starts its own `opencode serve` under bubblewrap, writable only in the project's path and OpenCode's state dirs, with every permission answered up front through `OPENCODE_CONFIG_CONTENT` (a delegated run is unattended). The process dies with the run and with the server, so nothing is reattached on restart. OpenCode's own `external_directory` rule is not a sandbox -- an approved shell command escapes it
- Orca (`ORCA_ENABLED`) is the external execution backend (it replaced Paseo). By default (`ORCA_MANAGE_RUNTIME`) `execution/orca_runtime.py` starts, restarts and stops ClawChat's own `orca-ide serve` in a private profile. It turns Orca's agent hooks off there before the first start, with `HOME` pointed at a scratch folder, and has every repository keep its worktrees in the profile and leave trust to the agent (`repo.update`). Never relax this: a first start with hooks on, or a later `hooks off`, writes into the user's `~/.claude` and `~/.codex`. With it off, ClawChat connects to the user's own `orca-ide serve` and changes nothing in that profile. `execution/orca_cli.py` alone speaks Orca -- its `--json` CLI for worktrees and chats, and the runtime's local socket (token in `orca-runtime.json`, writes fingerprinted) for permission mode, send, approvals, cancel and diff; that socket is internal and can change with an Orca release. A new Orca chat inherits `full-access`, so the mode is set before the first message and only `ask`/`auto` are accepted. Allow / Deny answers only the requests ClawChat surfaced. Runs are reattached on restart, which only helps when Orca outlived it: ClawChat's own Orca stops with the server and keeps no chats. Bots are not used (ADR 020). An approved worktree run lands from the run card (`POST /api/runs/{id}/land`, `orca_landing_service.py`): merge into the base branch computed with `git merge-tree` first, so a conflict refuses with the file list and moves nothing, and merging never pushes; or, on a GitHub remote with `gh`, push only the run branch and open a PR. `AgentRunResponse.landing` carries the outcome
- An Inbox capture is filed as a task, a note or an event (`services/planning/inbox_routing_service.py`); every move is one `inbox_routings` row (`kind` task|note|event, with the id it produced) that undo reverses under the old id. Rules file a lone upcoming date as a task at once, but a clock time waits for the classifier, which says whether it is an appointment (an event, with the time) or something due by then (a task whose `due_date` keeps the time; a day alone is 23:59:59 local, which clients read as "no clock time"). Whenever the stored title differs from the text as typed (a date stripped, a long memo given a short title), the typed text is kept as the description. Clients send `date` and `utc_offset_minutes` to `/today` and `/today/briefing`; the server never decides "today" from its own clock
- A repeat rule is read on the user's calendar (`schedule_settings.load(db).zone`, passed to `generate_occurrences`), so "every Monday" is their Monday and keeps its clock time across DST; all-day series stay on UTC days. `occurrence_date` and the stored deleted days are UTC dates. Read events for a period through `calendar_service.events_between`, never from `events` rows alone, which miss the repeats
- Chat commands read and print times through `services/chat/user_time.py`: the client sends its IANA `timezone` with each message, the classifier is told that local time, and only UTC reaches the database. A handler never picks between several tasks or events a name fits; it asks (`ask_which`). Cancelling or changing a repeating event takes only the named day (or, for a cancellation, from that day on); the whole series is cancelled only on `repeat_scope: all` with no day named and re-timed only on `all`, and anything unclear is asked about. A changed day leaves the series and becomes an event of its own (`calendar_service.move_occurrence`)
- Calendar suggestions (`services/calendar/event_suggestion_service.py`) are rule-based, one `event_suggestions` row per (kind, event UID, occurrence) whatever its answer, so nothing is suggested twice. Upcoming titles no rule matches are sent (titles only, ≤30 per refresh, one call) to the active AI, whose answer -- `none` included -- is kept in `event_kind_guesses` by event UID so a title is never sent twice; AI-found work is only suggested. Only exams and deadlines the rules find are added without asking, every addition is undoable, and Today shows them behind one "Suggestions N" line. A Google calendar is a read-only `ics_url` account whose secret address is stored encrypted and never returned
- A task's steps are its direct children, ordered by `depends_on` between siblings. Add and move them through `POST /api/todos/{id}/steps` (and `/steps/move`), which write the child, its edges and sort order as one `task_step_changes` record undone by `/step-changes/{id}/undo`; never wire step order with separate relationship calls. The web draws one task's flow at a time (`components/task-flow`); there is no global task graph view
- Search (`services/search_service.py`) ranks word starts first (FTS5), then Korean text holding the word in the middle (회의 in 연구실회의), then matches with the query's particle dropped (교수님과 → 교수님). The last two read the whole table and run only for Korean queries; single syllables and words led by a digit stay word-start only
- Relationship provenance is server-owned. Preserve retained edge IDs/metadata, validate the whole DAG, and keep the durable migration marker atomic with legacy import
- Docker deployment: single `docker-compose.yml` with `--profile ollama` for local LLM
