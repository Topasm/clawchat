# API Design

Clients use REST (HTTPS) for CRUD, SSE (Server-Sent Events) for streamed AI responses, and WebSocket notifications for cross-client synchronization.

This document is a usage guide, not the machine-readable source of truth. FastAPI's deterministic snapshot at `server/openapi.json` is authoritative for request/response schemas. After changing a Pydantic schema or route contract, run:

```bash
npm run generate:api        # refresh OpenAPI and generated TypeScript/Kotlin contracts
uv run --project server --locked python scripts/export-openapi.py --check
npm run check:api-contract  # verify generated TS/Kotlin values against the snapshot
```

## Base URL

```
https://<server-address>:<port>/api
```

## Authentication

All endpoints (except `GET /api/health`) require a JWT bearer token.

### Login Flow

1. User enters their server URL and PIN/API key in the app
2. App sends `POST /api/auth/login` with the credentials
3. Server returns a JWT access token + refresh token
4. App includes `Authorization: Bearer <token>` on all subsequent requests

### Endpoints

```
POST /api/auth/login          # Authenticate and receive tokens
POST /api/auth/refresh        # Refresh an expired access token
POST /api/auth/logout         # Invalidate the current token
```

#### `POST /api/auth/login`

```json
// Request
{
  "pin": "123456"
}

// Response 200
{
  "access_token": "eyJ...",
  "refresh_token": "eyJ...",
  "token_type": "bearer",
  "expires_in": 3600
}
```

---

## Health Check

```
GET /api/health
```

Returns server status (no auth required).

```json
// Response 200
{
  "status": "ok",
  "version": "0.1.0",
  "ai_provider": "ollama",
  "ai_model": "llama3.2"
}
```

---

## Chat Endpoints

### Conversations

```
GET    /api/chat/conversations              # List all conversations (paginated)
POST   /api/chat/conversations              # Create a new conversation
GET    /api/chat/conversations/:id          # Get conversation with messages
DELETE /api/chat/conversations/:id          # Archive/delete a conversation
```

#### `GET /api/chat/conversations`

```json
// Query params: ?page=1&limit=20&archived=false

// Response 200
{
  "items": [
    {
      "id": "conv_abc123",
      "title": "Meeting planning",
      "updated_at": "2026-02-21T10:30:00Z",
      "last_message_preview": "I've scheduled the meeting for 3 PM.",
      "is_archived": false
    }
  ],
  "total": 42,
  "page": 1,
  "limit": 20
}
```

### Messages

```
POST   /api/chat/send                                          # Send a message (echo mode fallback)
POST   /api/chat/stream                                        # Send a message with SSE streaming response
GET    /api/chat/conversations/:id/messages                    # Get messages for a conversation (paginated)
DELETE /api/chat/conversations/:id/messages/:message_id        # Delete a specific message
PUT    /api/chat/conversations/:id/messages/:message_id        # Edit a message's content
```

#### `POST /api/chat/send`

This is the primary endpoint. Sending a message triggers intent classification and returns an immediate acknowledgment. The AI response streams back via WebSocket.

```json
// Request
{
  "conversation_id": "conv_abc123",
  "content": "Schedule a meeting with Haechan tomorrow at 3 PM about VLA model review",
  "timezone": "Asia/Seoul"
}

// Response 202 (Accepted — full response streams via WebSocket)
{
  "message_id": "msg_xyz789",
  "conversation_id": "conv_abc123",
  "status": "delivered"
}
```

#### `POST /api/chat/stream`

Primary endpoint for chat. Sends a message and streams the AI response via Server-Sent Events.

```json
// Request
{
  "conversation_id": "conv_abc123",
  "content": "Explain the difference between SSE and WebSocket",
  "timezone": "Asia/Seoul"
}

// Response: text/event-stream
// Event 1 — metadata:
data: {"conversation_id": "conv_abc123", "message_id": "msg_xyz789"}

// Event 2..N — tokens:
data: {"token": "SSE"}
data: {"token": " is"}
data: {"token": " a"}
data: {"token": " simpler"}

// Final event:
data: [DONE]
```

The frontend uses `fetch()` with a `ReadableStream` reader to consume tokens in real time. An `AbortController` allows the user to stop generation mid-stream.

#### `DELETE /api/chat/conversations/:id/messages/:message_id`

Delete a specific message. Returns `{"detail": "Message deleted"}`.

#### `PUT /api/chat/conversations/:id/messages/:message_id`

Edit a message's content. Returns the updated `MessageResponse`.

```json
// Request
{
  "content": "Updated message text"
}
```

---

## Todo Endpoints

```
GET    /api/todos                  # List todos (filterable by status, priority, due date)
GET    /api/todos/execution-telemetry # Sparse Task-level Run, Review, and Artifact projection
POST   /api/todos                  # Create a todo
PATCH  /api/todos/bulk             # Update or delete multiple todos
GET    /api/todos/:id              # Get a specific todo
PATCH  /api/todos/:id              # Update a todo (status, title, etc.)
DELETE /api/todos/:id              # Delete a todo
```

`GET /api/todos/execution-telemetry` accepts an optional `project_id` and
returns only Tasks that have a linked Run, pending Review, or Artifact. It is a
derived read model: Task ownership is resolved from the current Todo row, and
no telemetry value is persisted back onto the Todo.

`status` is the server-owned task lifecycle enum:

```text
pending | in_progress | completed | cancelled
```

`blocked` is not a status. A task is blocked while a normalized `depends_on`
prerequisite is not completed (a cancelled one still blocks). `GET /api/todos`
and `GET /api/todos/{id}` name those prerequisites for an active task in
`open_prerequisites: [{id, title}]`, so a list row can say what it waits on
without walking the graph; a completed or cancelled task always returns `[]`.
The legacy nullable `depends_on: string[]` Todo field is still accepted and
returned during the compatibility window, but new clients must use the
task-relationship endpoints below.

#### `GET /api/todos`

```json
// Query params: ?status=pending&priority=high&due_before=2026-02-28&page=1&limit=20

// Response 200
{
  "items": [
    {
      "id": "todo_001",
      "title": "Review VLA paper",
      "status": "pending",
      "priority": "high",
      "due_date": "2026-02-25T23:59:00Z",
      "tags": ["research", "vla"],
      "created_at": "2026-02-21T09:00:00Z"
    }
  ],
  "total": 5,
  "page": 1,
  "limit": 20
}
```

#### `POST /api/todos`

```json
// Request
{
  "title": "Review VLA paper",
  "description": "Read and summarize key findings",
  "priority": "high",
  "due_date": "2026-02-25T23:59:00Z",
  "tags": ["research", "vla"]
}

// Response 201
{
  "id": "todo_001",
  "title": "Review VLA paper",
  "description": "Read and summarize key findings",
  "status": "pending",
  "priority": "high",
  "due_date": "2026-02-25T23:59:00Z",
  "tags": ["research", "vla"],
  "created_at": "2026-02-21T09:00:00Z",
  "updated_at": "2026-02-21T09:00:00Z"
}
```

#### `PATCH /api/todos/bulk`

```json
// Request: set an exact canonical status
{
  "ids": ["todo_001", "todo_002"],
  "status": "in_progress"
}

// Response 200
{
  "updated": 2,
  "deleted": 0,
  "errors": []
}
```

## Agent Run and Review Endpoints

```text
GET  /api/runs                              # List durable execution attempts
GET  /api/runs/:run_id                      # Read one attempt and linked Todo status
POST /api/runs/:run_id/retry                # Retry the latest unsuccessful attempt
POST /api/runs/:run_id/resume               # Resume a Run waiting for input
POST /api/runs/:run_id/cancel               # Cancel an executing Run
POST /api/runs/:run_id/return-to-ready      # Release its Todo back to pending
GET  /api/reviews                           # List unified pending/history review items
POST /api/reviews/:review_id/decision       # Approve, reject, or request changes
```

For an Agent Run, each Review item contains a read-only impact snapshot:

```json
{
  "metadata": {
    "approval_impact": {
      "todo_id": "todo_experiment",
      "graph_revision": 33,
      "newly_ready_tasks": [
        { "id": "todo_analysis", "title": "Analyze experiment" }
      ]
    }
  }
}
```

Approval recomputes the graph after the compare-and-set decision and returns
the actual handoff. Only one concurrent decision can change the Run:

```json
{
  "outcome": {
    "run_id": "run_123",
    "agent_task_id": "task_123",
    "todo_id": "todo_experiment",
    "todo_status": "completed",
    "graph_revision": 34,
    "newly_ready_tasks": [
      { "id": "todo_analysis", "title": "Analyze experiment" }
    ],
    "adopted": true,
    "attempt": 1
  }
}
```

`return-to-ready` preserves the terminal Run and Review as history. It accepts
only the latest failed, cancelled, or explicitly rejected Todo-backed attempt
while the Todo is still `in_progress` and no active Run exists. Since graph
dependencies may have changed, `pending` does not guarantee Ready:

```json
{
  "run_id": "run_123",
  "todo_id": "todo_experiment",
  "todo_status": "pending",
  "graph_revision": 35,
  "execution_state": "blocked",
  "is_ready": false,
  "direct_blocker_ids": ["todo_dataset"]
}
```

## Task Relationship Endpoints

```text
GET    /api/task-relationships       # List/filter normalized task links
POST   /api/task-relationships       # Create and validate one link
POST   /api/task-relationships/commands/dependency/preview # Validate and preview impact
POST   /api/task-relationships/commands/dependency         # Revision-safe dependency apply
PATCH  /api/task-relationships/:id   # Change endpoints, type, or label
DELETE /api/task-relationships/:id   # Delete one link
```

`GET` accepts `task_id`, `source_task_id`, `target_task_id`, `type`, and
`limit`. `task_id` matches either endpoint. For `depends_on`, the source is the
task being executed and the target is its prerequisite:

```json
// POST /api/task-relationships
{
  "source_task_id": "todo_analysis",
  "target_task_id": "todo_experiment",
  "type": "depends_on"
}

// Response 201
{
  "id": "rel_3f04c7b8c1a2",
  "source_task_id": "todo_analysis",
  "target_task_id": "todo_experiment",
  "type": "depends_on",
  "label": null,
  "created_by": "user",
  "proposal_id": null,
  "created_at": "2026-08-27T09:00:00Z",
  "updated_at": "2026-08-27T09:00:00Z"
}
```

The server rejects missing endpoints, self-links, duplicate typed edges, and a
`depends_on` mutation that would introduce a cycle. Deleting a Todo cascades to
all incident relationships. The inverse `blocks` direction is derived rather
than persisted. `created_by` and `proposal_id` are server-owned provenance and
cannot be supplied or changed through the public relationship mutation API.
Malformed or invalid graphs return the named `ErrorResponse` contract with
HTTP 400, an existing/conflicting edge returns 409, and request-schema failures
return 422.

Inbox connectors use semantic endpoint names and an optimistic-concurrency
revision. Preview performs the same relationship validation as apply but rolls
back its savepoint, so neither the edge, compatibility shadow, nor graph
revision changes:

```json
{
  "dependent_task_id": "todo_figure",
  "prerequisite_task_id": "todo_ablation",
  "expected_graph_revision": 32
}
```

The preview response includes `base_graph_revision`, `affected_task_ids`, and
Ready/Blocked/critical-path deltas. Apply additionally returns the persisted
relationship and new `graph_revision`. Cycle errors include
`details.cycle_task_ids`; stale revisions return HTTP 409 with expected and
current revisions.

## Execution Graph Insights

```text
GET /api/todos/graph/insights?root_task_id=:root_id&limit=2000
```

Omit `root_task_id` for a global snapshot. A root-scoped response includes the
root, all structural descendants, and the recursive prerequisite closure.
Prerequisites outside the root are returned as `scope_role: "context"`; summary
lifecycle/Ready/Blocked/risk counts cover only the primary root scope, while
critical-path and health diagnostics include relevant context.

```json
{
  "graph_revision": 21,
  "generated_at": "2026-08-27T07:00:00Z",
  "scope": {
    "root_task_id": "todo_project",
    "task_count": 7,
    "primary_task_count": 6,
    "relationship_count": 5,
    "prerequisite_task_count": 1
  },
  "nodes": [
    {
      "task_id": "todo_analysis",
      "scope_role": "descendant",
      "execution_state": "blocked",
      "is_ready": false,
      "is_blocked": true,
      "direct_blocker_ids": ["todo_experiment"],
      "transitive_blocker_ids": ["todo_data"],
      "downstream_count": 2,
      "is_on_critical_path": true,
      "remaining_path_minutes": 420,
      "remaining_path_known_minutes": 420,
      "estimate_complete": true,
      "due_risk": "insufficient_time"
    }
  ],
  "summary": {
    "ready_count": 2,
    "blocked_count": 3,
    "critical_path_task_ids": ["todo_data", "todo_experiment", "todo_analysis"],
    "critical_path_minutes": 420,
    "critical_path_estimate_complete": true,
    "at_risk_count": 1,
    "issue_count": 0,
    "is_healthy": true
  },
  "issues": [],
  "issues_truncated": false
}
```

Only `completed` prerequisites release a dependent; a cancelled prerequisite
remains a blocker. `ready` applies to pending actionable leaf tasks, while
`in_progress` remains separate. Null or invalid estimates are not treated as
zero: exact critical-path and deadline values become nullable and the response
retains a known lower bound. Deadline risk is a continuous wall-clock lower
bound, not a work-hours or resource scheduler.

Transitive blocker and downstream ID lists are capped at 20 items per node. If
the corresponding `*_truncated` flag is true, its count is a lower bound (for
example, `21` means at least 21) and clients must not present it as an exact
total. Oversized scopes fail with HTTP 400 rather than returning partial graph
semantics.

---

## Calendar Endpoints

```
GET    /api/events                 # List events (filterable by date range)
POST   /api/events                 # Create an event
GET    /api/events/:id             # Get a specific event
PATCH  /api/events/:id             # Update an event
DELETE /api/events/:id             # Delete an event
GET    /api/events/export.ics      # Download events + task deadlines as iCalendar (bearer auth)
GET    /api/events/subscription    # Subscription status (bearer auth)
POST   /api/events/subscription    # Issue/reissue the subscription URL (bearer auth)
DELETE /api/events/subscription    # Revoke the subscription URL (bearer auth)
GET    /api/events/feed/:token.ics # The subscribable feed itself (no header)
```

#### `GET /api/events`

```json
// Query params: ?start_after=2026-02-21&start_before=2026-02-28&page=1&limit=50
// Oldest first. Repeats of recurring events are included only when both bounds are
// given; limit is at most 200, so read `total` and ask for the remaining pages.

// Response 200
{
  "items": [
    {
      "id": "evt_001",
      "title": "VLA Model Review with Haechan",
      "start_time": "2026-02-22T15:00:00Z",
      "end_time": "2026-02-22T16:00:00Z",
      "location": null,
      "is_all_day": false,
      "reminder_minutes": 15
    }
  ],
  "total": 3,
  "page": 1,
  "limit": 50
}
```

### Calendar Subscription (ICS feed)

Both the download and the feed carry two kinds of entry: events as they are
stored, and every open task with a due date as an all-day entry on the day it
is due. A task-oriented workspace still wants its deadlines to show up in
whichever calendar the person actually looks at, and an all-day `VEVENT`
renders everywhere a `VTODO` would be dropped. Completed and cancelled tasks,
and tasks with no due date, are left out.

`GET /api/events/export.ics` is a bearer-authenticated *download*. External
calendar applications cannot use it: Google Calendar, Apple Calendar, Outlook
and Thunderbird fetch a subscribed URL on their own schedule and have no way to
attach an `Authorization` header. Subscription therefore has a second entry
point whose credential lives in the URL.

#### Security properties — read before sharing the URL

> **Anyone who has the feed URL can read your entire calendar.**
> Every event title, description, location and time — and every open task
> title, description and deadline — is served to any client
> that requests that URL, with no login, from anywhere the server is reachable.
> The URL *is* the credential. Treat it like a password: do not post it in a
> shared document, a chat channel, or a public issue.
>
> This is the same property as Google Calendar's "secret address in iCal
> format" and Apple Calendar's public share link — an unguessable URL is the
> whole access-control mechanism — and it is why the URL can be revoked.

The design bounds the damage a leaked URL can do:

- **The feed token is not a session.** It is an opaque 256-bit random string,
  not a JWT. It carries no claims, decodes nowhere, and is rejected by the
  bearer authentication path (`decode_token_any` / `get_current_principal`).
  Presented as `Authorization: Bearer <feed token>` it returns 401 on every
  endpoint in the API, including the subscription endpoints themselves.
- **Read-only, calendar-only.** The token unlocks exactly one route,
  `GET /api/events/feed/:token.ics`. It cannot create, modify or delete
  anything, and it exposes no todos, chats, documents or settings.
- **Not recoverable from the database.** Only a SHA-256 hash of the token is
  stored, in `calendar_feed_tokens`, the same way refresh tokens are handled.
  A stolen database copy yields no working URL.
- **Revocable, and revocation is immediate.** See below.
- **Not cached.** The feed is served with `Cache-Control: private, no-store`.

The token does not expire on its own — an expiring subscription would silently
go stale in the user's calendar app — so a URL stays valid until it is revoked.

#### How to revoke

Either of these invalidates the outstanding URL immediately; the next fetch
from any subscribed calendar app gets `401`:

- `DELETE /api/events/subscription` — revoke and issue nothing new.
- `POST /api/events/subscription` — reissue. The previous URL stops working at
  the same moment the new one starts, so reissuing is the right move if a URL
  was shared by accident and the subscription is still wanted.

Re-subscribing in the calendar app is required after either, because the URL
changes. Revoked rows are retained with a `revoked_at` timestamp rather than
deleted, so the record of which feed was live when survives a reissue.

#### `POST /api/events/subscription`

Issues a new subscription URL, revoking any previous one. **This is the only
response that ever contains the URL** — it cannot be read back afterwards, so
the client must show it to the user immediately. If it is lost, reissue.

```json
// Response 201
{
  "active": true,
  "created_at": "2026-03-01T09:12:00Z",
  "last_used_at": null,
  "url": "https://home.example.com/api/events/feed/kZ8x...Qw.ics",
  "webcal_url": "webcal://home.example.com/api/events/feed/kZ8x...Qw.ics"
}
```

`url` is the `http(s)` form, for pasting into Google Calendar's "From URL".
`webcal_url` is the same address under the `webcal://` scheme, which makes
Apple Calendar and Outlook subscribe on click instead of importing a one-off
snapshot. The host comes from `PUBLIC_URL` when it is configured, and from the
incoming request otherwise — a calendar app on the public internet can only
reach a feed whose host is reachable from there.

#### `GET /api/events/subscription`

Reports whether a feed is live. The URL is deliberately absent: the server
stores only a hash and cannot reconstruct it.

```json
// Response 200
{
  "active": true,
  "created_at": "2026-03-01T09:12:00Z",
  "last_used_at": "2026-03-01T10:00:04Z"
}

// Response 200 when no feed has been issued (or it was revoked)
{ "active": false, "created_at": null, "last_used_at": null }
```

`last_used_at` is the last time a calendar client fetched the feed. It is the
signal to surface if a user wants to check whether the subscription is actually
being polled, or whether an unexpected client is polling it.

#### `DELETE /api/events/subscription`

Revokes the live feed. Returns `204` whether or not one existed.

#### `GET /api/events/feed/:token.ics`

The feed. No `Authorization` header; the path token is the entire credential.
Returns `200` with `text/calendar`, or `401 UNAUTHORIZED` for a token that is
unknown, revoked, or malformed — the three are deliberately indistinguishable
in the response.

---

## Execution Hosts

```
GET    /api/execution-hosts                        # Machines registered to run work
POST   /api/execution-hosts                        # Register one
PATCH  /api/execution-hosts/:id                    # Rename, retarget, enable/disable
DELETE /api/execution-hosts/:id                    # Remove, releasing projects pinned to it

GET    /api/projects/:id/workspace                 # Where this project runs, and whether it can now
PUT    /api/projects/:id/workspace/paths           # Record the project's path on one machine
DELETE /api/projects/:id/workspace/paths/:host_id  # Forget that path
PUT    /api/projects/:id/workspace/host            # Choose the machine work runs on
```

A workspace path only means something together with the machine holding it:
`/Users/me/papers` is real on a laptop and absent on the server. A project
therefore records a path per host and names the one host its work runs on.

Work is never moved to another machine on its own, even when the project has a
path there — another machine holds different files. Nor is it queued for a
machine that is off: delegating to an unreachable host is refused with
`EXECUTION_HOST_UNAVAILABLE`. Holding the work instead would run it hours later
against files that have moved on, so the request fails while the person is
still there to decide. The distinct `PASEO_WORKSPACE_REQUIRED` still means
nobody has said where the work lives.

A desktop app checks its own machine in through `POST /api/execution-hosts/register`
(idempotent per label) and keeps it counted as reachable with
`POST /api/execution-hosts/:id/heartbeat`. A worker that stops checking in is
treated as gone, since it only exists while its app is running.

#### Work handed to a worker

```
POST /api/execution-hosts/:id/jobs/claim   # take the next run waiting for this machine
POST /api/runs/:run_id/heartbeat           # progress, while it runs (existing)
POST /api/runs/:run_id/result              # finish: result, or error
```

Delegating a task whose project runs on a worker creates the run and stops
there: nothing executes on the server. The run stays `queued` until that
machine claims it, which it only does while its app is running and asking for
work — so a queued run is never work waiting for a machine that is off, because
delegation refuses that case up front.

Claiming moves the run out of `queued` in the transaction that returns it, so
two polls, or a worker restarted mid-poll, cannot both pick up the same run. A
run whose project has lost its path on that machine fails at claim time rather
than being handed over with nowhere to run.

The result goes through the same `mark_waiting_review` path as work the server
ran itself, so where a run executed changes nothing about how its result is
reviewed.

The desktop app is the worker. Its polling loop lives in the renderer so it
inherits the session the app already holds, and the Rust shell contributes only
what a browser cannot do: starting a CLI in a directory on that machine. The
CLI may write — editing the project is the work — and is held to the directory
the binding named, so what a run can touch is decided by the binding rather
than by the model. Both CLIs run without stopping for approval, because the
person who delegated the task is on another device and a prompt nobody answers
is a run that hangs; the result still waits for review on the server. `agent_runs.host_id` remains the label a provider reported after the
fact; `agent_runs.execution_host_id` is the registered machine the work was
addressed to before it ran.

`projects.execution_workspace_path` remains as a compatibility shadow of the
chosen host's path, the way `todos.depends_on` does, and is no longer the read
model.

## Attachment Endpoints

```
POST   /api/attachments                    # Upload a file (multipart/form-data)
GET    /api/attachments                    # List attachments (filter by todo_id)
GET    /api/attachments/:id/download       # Download an attachment file
DELETE /api/attachments/:id                # Delete an attachment (removes file + DB row)
```

#### `POST /api/attachments`

Upload a file attachment linked to a todo.

```
Content-Type: multipart/form-data
Query params: ?todo_id=todo_xyz789
Body: file (binary)
```

```json
// Response 201
{
  "id": "att_abc123",
  "filename": "screenshot.png",
  "stored_filename": "a1b2c3d4e5f6.png",
  "content_type": "image/png",
  "size_bytes": 102400,
  "todo_id": "todo_xyz789",
  "url": "/api/attachments/att_abc123/download",
  "created_at": "2026-02-22T12:00:00Z"
}
```

**Validation:**

- Allowed extensions: `jpg, jpeg, png, gif, webp, svg, pdf, txt, md, zip` (configurable)
- Max file size: 10 MB (configurable via `MAX_UPLOAD_SIZE_MB`)
- Files stored on disk as `{uuid}.{ext}` in the configured `upload_dir`

#### `GET /api/attachments`

```json
// Query params: ?todo_id=todo_xyz789

// Response 200
[
  {
    "id": "att_abc123",
    "filename": "screenshot.png",
    "stored_filename": "a1b2c3d4e5f6.png",
    "content_type": "image/png",
    "size_bytes": 102400,
    "todo_id": "todo_xyz789",
    "url": "/api/attachments/att_abc123/download",
    "created_at": "2026-02-22T12:00:00Z"
  }
]
```

#### `DELETE /api/attachments/:id`

Deletes the attachment file from disk and the DB row. Returns `204 No Content`.

**Cascade behavior:** Deleting a todo automatically deletes all associated attachment DB rows (via `ON DELETE CASCADE`). Orphaned files on disk are cleaned up by the delete endpoint.

---

## Today Dashboard Endpoint

```
GET    /api/today                   # Consolidated today view (tasks, events, overdue, inbox count)
```

#### `GET /api/today`

Returns all data needed for the Today dashboard in a single request.

```json
// Response 200
{
  "today_tasks": [
    {
      "id": "todo_001",
      "title": "Review VLA paper",
      "status": "pending",
      "priority": "high",
      "due_date": "2026-02-21T23:59:00Z",
      "tags": ["research"],
      "created_at": "2026-02-21T09:00:00Z",
      "updated_at": "2026-02-21T09:00:00Z"
    }
  ],
  "overdue_tasks": [],
  "today_events": [
    {
      "id": "evt_001",
      "title": "VLA Model Review",
      "start_time": "2026-02-21T15:00:00Z",
      "end_time": "2026-02-21T16:00:00Z",
      "is_all_day": false
    }
  ],
  "inbox_count": 3,
  "greeting": "Good morning",
  "date": "2026-02-21"
}
```

---

## Notification Endpoints

```
POST   /api/notifications/register-token   # Register a platform push token
```

#### `POST /api/notifications/register-token`

The token is stored on the caller's `paired_devices` row, which is where
`PushService.send_to_all_devices` reads from. A device token identifies its own
row and needs no `device_id`; a PIN-authenticated caller must supply one, and
gets `{"status": "ignored", "reason": "no_device"}` if it omits it, because a
token with no device attached can never be delivered to.

```json
// Request
{
  "token": "<platform-push-token>",
  "device_id": "required only for PIN-authenticated callers"
}

// Response 200
{
  "status": "registered",
  "device_id": "dev_..."
}
```

Registering an unknown `device_id` returns 404. Re-registering replaces the
stored token, so rotation works without a separate call.

---

## Search Endpoint

```
GET    /api/search                 # Full-text search across all data types
```

#### `GET /api/search`

```json
// Query params: ?q=VLA+model&types=todos,events,messages&page=1&limit=20

// Response 200
{
  "items": [
    {
      "type": "todo",
      "id": "todo_001",
      "title": "Review VLA paper",
      "preview": "Read and summarize key findings about VLA model...",
      "rank": -0.95,
      "created_at": "2026-02-21T09:00:00Z"
    },
    {
      "type": "event",
      "id": "evt_001",
      "title": "VLA Model Review with Haechan",
      "preview": "Meeting about VLA model review...",
      "rank": -0.88,
      "created_at": "2026-02-21T10:30:00Z"
    }
  ],
  "total": 2,
  "page": 1,
  "limit": 20
}
```

---

## WebSocket Synchronization Protocol

`POST /api/chat/stream` over SSE is the primary chat-streaming path. The persistent WebSocket remains active for cache invalidation, background-task progress, reminders, briefings, liveness, and compatibility with the asynchronous `/api/chat/send` path.

### Connection

```text
POST /api/auth/ws-ticket                    # Authorization: Bearer <access token>
wss://<server-address>:<port>/ws?ticket=<short-lived-ticket>
```

The client exchanges its bearer token for a short-lived ticket before opening the socket. A legacy `?token=` parameter is accepted only during the mobile migration window. On reconnect, clients refetch authoritative REST state so missed ephemeral events cannot create permanent drift.

### Message Format

All WebSocket messages are JSON with a `type` field:

```json
{
  "type": "<message_type>",
  "data": { ... }
}
```

### Server -> Client Message Types

#### `stream_start`

Signals the beginning of a streaming AI response.

```json
{
  "type": "stream_start",
  "data": {
    "message_id": "msg_xyz789",
    "conversation_id": "conv_abc123"
  }
}
```

#### `stream_chunk`

A chunk of streaming text from the AI.

```json
{
  "type": "stream_chunk",
  "data": {
    "message_id": "msg_xyz789",
    "content": "I'll schedule",
    "index": 0
  }
}
```

#### `stream_end`

Signals the streaming response is complete.

```json
{
  "type": "stream_end",
  "data": {
    "message_id": "msg_xyz789",
    "full_content": "I'll schedule a meeting with Haechan tomorrow at 3 PM about VLA model review.",
    "intent": "create_event",
    "usage": {
      "prompt_tokens": 150,
      "completion_tokens": 45
    }
  }
}
```

#### `module_data_changed`

Tells clients to invalidate cached module data and refetch it from REST.

```json
{
  "type": "module_data_changed",
  "data": {
    "module": "todos"
  }
}
```

#### Background and notification events

Current clients also handle `task_completed`, `task_failed`, `task_progress`, `reminder`, `nudge`, `daily_briefing`, `weekly_review`, and `conversation_updated`. Liveness messages use `heartbeat`, `tick`, and `pong`.

### Client -> Server Message Types

#### `ping`

The client periodically sends a liveness probe; the server responds with `pong`.

```json
{
  "type": "ping"
}
```

#### `typing`

User typing indicator (optional).

```json
{
  "type": "typing",
  "data": {
    "conversation_id": "conv_abc123",
    "is_typing": true
  }
}
```

---

## Admin Endpoints

Server management and monitoring endpoints. All require JWT authentication.

```
GET    /api/admin/overview                    # Server stats, table counts, storage
GET    /api/admin/ai                          # AI config + available models
POST   /api/admin/ai/test                     # Test AI connectivity + measure latency
GET    /api/admin/activity                    # Recent activity feed + agent task history
GET    /api/admin/sessions                    # Active WebSocket connections
POST   /api/admin/sessions/:user_id/disconnect  # Force-close a WebSocket connection
GET    /api/admin/config                      # Read-only server config from .env
GET    /api/admin/data                        # Per-module data overview (counts + date ranges)
POST   /api/admin/db/reindex                  # Trigger FTS5 reindex
POST   /api/admin/db/backup                   # Create timestamped DB backup
POST   /api/admin/db/purge                    # Purge old data (conversations, messages, completed todos)
```

#### `GET /api/admin/overview`

```json
// Response 200
{
  "server": {
    "uptime_seconds": 3600.5,
    "version": "0.1.0",
    "ai_provider": "ollama",
    "ai_model": "llama3.2",
    "ai_base_url": "http://localhost:11434",
    "ai_connected": true,
    "active_ws_connections": 1,
    "scheduler_enabled": false,
    "scheduler_running": false
  },
  "counts": {
    "conversations": 12,
    "messages": 150,
    "todos": 25,
    "events": 8,
    "agent_tasks": 3,
    "attachments": 2
  },
  "storage": {
    "db_size_bytes": 524288,
    "upload_dir_size_bytes": 102400,
    "attachment_count": 2,
    "attachment_total_bytes": 98304
  }
}
```

#### `POST /api/admin/db/purge`

```json
// Request
{
  "target": "conversations",
  "older_than_days": 90
}

// Response 200
{
  "deleted_count": 5,
  "target": "conversations"
}
```

Valid targets: `conversations`, `messages`, `todos` (only completed todos are purged).

---

## Todo Task Management Endpoints

### Organize (Inbox Pipeline)

```
POST   /api/todos/:id/organize              # Trigger inbox classification + persona suggestion
```

Runs the inbox pipeline as a background task. Classifies the todo and suggests an assignee persona.

```json
// Response 200
{
  "status": "processing",
  "todo_id": "todo_001"
}
```

### Inbox Auto-Organize

```text
GET  /api/inbox/routings                 # What the Inbox filed in the last 24 hours (not cleared, not undone)
POST /api/inbox/routings/acknowledge     # Clear that list
POST /api/inbox/routings/:id/undo        # Put the item back exactly as it was, under its old id
POST /api/todos/:id/to-note              # A task with nothing attached becomes a note
POST /api/todos/:id/file-as-task         # An Inbox capture leaves the Inbox, with the date its title names
POST /api/notes/:id/to-task              # A note becomes a task (first line the title)
GET  /api/inbox/project-candidates       # Vault project folders no project is named after yet
```

With `inboxAutoOrganize` on (the default; `PUT /api/settings`), a root
capture (`inbox_state` `captured` or `classifying`) whose title names one
upcoming date -- `11월 3일`, `11/3`, `3일까지`, `다음 주 화요일`, `Nov 3 2pm`
-- leaves the Inbox at once as a task due then, with the date taken out of
the title. Otherwise the classifier returns `kind` (task or note),
`kind_confidence` and an optional `due_date`, and the capture is filed as that
kind however sure it is (file first, fix later): the routing keeps
`kind_confidence`, and clients mark rows under 0.8 so the user can move them.
Only a capture the classifier could not read (no AI, an error) waits under
"Needs a look". The Inbox never
drafts a plan by itself. Every move, by the server (`origin: auto`) or the
user (`origin: user`), is an `inbox_routings` row, so the share of captures
that needed a hand is measurable, and the user's own recent moves are shown
to the classifier as examples.

### Place in Project Tree

```text
POST /api/todos/:id/placement
POST /api/todos/placements/batch
POST /api/todos/placements/triage-preview
POST /api/todos/placements/groups
POST /api/todos/placements/:change_set_id/undo
```

Placement moves the existing Task; it never creates a copy. Project-root drops,
parent drops, and sibling insertion are one atomic command guarded by the task
graph revision.

Batch placement accepts one to 100 unique Task IDs and uses their request order
at the destination:

```json
{
  "todo_ids": ["todo_variable_order", "todo_baseline", "todo_ablation"],
  "project_id": "project_paper",
  "parent_id": "todo_experiments",
  "before_id": null,
  "inbox_state": "none",
  "expected_graph_revision": 35
}
```

It returns `todos` rather than `todo` and one shared `change_set_id`. Overlapping
ancestor/descendant selections and any invalid member reject the whole command;
the existing Undo endpoint restores the entire batch.

AI triage preview is read-only and accepts selected Inbox Task IDs plus the
current graph revision. It returns only validated existing Project/parent
destinations, a confidence and explanation, and the IDs it could not place.
The server rejects unknown IDs, duplicate Task suggestions, cross-Project
parents, malformed model output, and revisions that change during generation.

Selected recommendations are grouped by destination and sent once to
`/placements/groups`. The server applies up to 20 destination groups in one
transaction and returns one aggregate change set, so a failure rolls back every
group and Undo restores the entire approved preview.

When the existing Tree has no suitable branch, the preview can include a
`proposed_workstreams` entry and Task suggestions can reference its preview-local
key through `proposed_parent_key`. The grouped apply translates each selected
proposal into a `create_parent` destination:

```json
{
  "todo_ids": ["todo_format", "todo_deadline"],
  "project_id": "project_paper",
  "parent_id": null,
  "create_parent": {
    "title": "Submission",
    "description": "Conference submission preparation",
    "parent_id": null
  },
  "inbox_state": "none"
}
```

The response exposes created containers in `created_todos`. The shared Undo
restores the selected Tasks and removes the created containers, while stale or
later-edited graphs fail closed.

```json
{
  "project_id": "project_paper",
  "parent_id": "todo_figures",
  "before_id": null,
  "inbox_state": "none",
  "expected_graph_revision": 32
}
```

```json
{
  "todo": { "id": "todo_figure3", "project_id": "project_paper" },
  "graph_revision": 35,
  "affected_task_ids": ["todo_figure3"],
  "insights_delta": {
    "ready_count": -1,
    "blocked_count": 1,
    "critical_path_minutes": 120
  },
  "change_set_id": "placement_123",
  "reverted": false
}
```

The server validates Project/parent consistency, prevents parent cycles, moves
the full subtree to the new Project, and renumbers affected sibling groups in
one transaction. A null parent in a Project is stored beneath that Project's
hidden compatibility root so scoped Graph traversal remains complete. Undo
fails closed after a later semantic Graph or placement-owned field change.

### Plan

```
POST   /api/todos/:id/plan/generate         # Generate and persist a validated proposal
GET    /api/todos/:id/plan/latest           # Get the latest proposal/history entry
POST   /api/todos/:id/plan/apply            # Atomically apply one exact proposal revision
POST   /api/todos/:id/plan/dismiss          # Reject one exact proposal
POST   /api/change-sets/:id/revert          # Conservatively undo an applied change set
```

Planning is a versioned change-set workflow, not a direct conversion of an LLM
response into Todos:

```text
capture graph revision
  -> strict schema + semantic validation
  -> preview proposal_id/base_graph_revision
  -> compare-and-swap apply
  -> change set + inverse operations + Vault outbox in one transaction
```

The generated response includes `proposal_id`, `base_graph_revision`, proposal
`status`, deterministic `validation`, a summarized `diff`, and editable
`subtasks`. Imported legacy proposals have a null base revision and cannot be
applied or reverted; clients must regenerate them.

Apply must echo the exact proposal identity and revision shown in the preview:

```json
{
  "proposal_id": "proposal_abc123",
  "base_graph_revision": 17,
  "selected_indices": [0, 1],
  "subtasks": [
    {
      "title": "Collect data",
      "estimated_minutes": 120,
      "priority": "high",
      "depends_on_indices": []
    },
    {
      "title": "Analyze results",
      "estimated_minutes": 180,
      "priority": "medium",
      "depends_on_indices": [0]
    }
  ]
}
```

Successful apply returns stable created IDs plus a `change_set_id` and
`applied_graph_revision`. Repeating the same canonical request replays that
response without creating duplicate tasks. Reusing the proposal with different
edits, applying after any semantic graph mutation, or undoing after subsequent
graph/user side effects returns `409`; there is no force-apply or destructive
force-undo path.

Generate, apply, dismiss, and revert fail closed on network errors. Both the
hand-written hooks and the OpenAPI-generated fetcher opt these revision-sensitive
commands out of the generic offline mutation queue, so they cannot replay later
against a different graph.

Selection is dependency-closed. The server also rejects malformed dates or
priorities, dangling/self dependencies, duplicate edges or titles, cycles,
unknown skills, unsafe Vault project names, and due-date inconsistencies.

Apply and revert never perform filesystem I/O inside their database transaction.
They return the Vault outbox state, normally `pending`; a durable worker then
reconciles managed `<!-- claw:id -->` markers while preserving user-authored
Markdown content.

### Delegate / Skills

```
POST   /api/todos/:id/delegate              # Assign a skill to a task
GET    /api/todos/skills/list               # List available skills
```

```json
// POST delegate — Request
{
  "skill_id": "research",         // preferred (any registered skill ID)
  "execution_provider": "builtin",
  "require_ready": true,           // enforce actionable Ready leaf semantics
  "approved": true,                // required when require_ready is true
  // "agent_type": "planner"      // legacy fallback, mapped to skill ID
}

// POST delegate — Response 200
{
  "status": "delegated",
  "task_id": "agent_task_abc123", // backward-compatible AgentTask ID
  "todo_id": "todo_abc123",
  "agent_task_id": "agent_task_abc123",
  "run_id": "run_abc123",
  "skill_id": "research",
  "skill_chain": ["research"],
  "agent_type": "research"
}

// GET skills/list — Response 200
{
  "skills": [
    { "id": "plan", "name": "Plan", "description": "...", "tags": ["planning"] },
    { "id": "research", "name": "Research", "description": "...", "tags": ["analysis"] }
  ]
}
```

`require_ready=true` is the approved execution path. The server recomputes the
Task's graph state, rejects Blocked Tasks and structural containers, verifies
there is no active Run, validates the provider, then atomically claims the Todo
by changing `pending` to `in_progress`. `plan` is rejected in this mode because
planning uses versioned proposal approval. Calls that omit `require_ready`
retain the legacy delegation behavior.

---

## Obsidian Vault Endpoints

All require JWT authentication.

```
GET    /api/obsidian/status                  # Availability (same fields as health) + export status
GET    /api/obsidian/health                  # Vault status, CLI availability, write queue
GET    /api/obsidian/projects                # Project folders, with has_todo per folder
PUT    /api/obsidian/project-root            # Set the folder whose subfolders are projects
POST   /api/obsidian/projects/todo           # Create TODO.md in a project-root folder lacking one
GET    /api/obsidian/index                   # Vault file index (cached)
POST   /api/obsidian/index/refresh           # Trigger re-index
GET    /api/obsidian/cli-commands            # List available Obsidian CLI commands
POST   /api/obsidian/cli-commands/:id        # Execute an Obsidian CLI command
GET    /api/obsidian/queue                   # Write queue status
POST   /api/obsidian/queue/flush             # Replay queued write operations
DELETE /api/obsidian/queue                   # Clear the write queue
```

#### `GET /api/obsidian/health`

`/status` and `/health` read availability from one place
(`services/vault/obsidian_status.py`), so `vault_available`, `cli_available`
(the CLI answered `version`; cached for a minute), `companion_online` and
`mode` always agree. `index_state` is `scanning` while the startup index build
runs in the background.

```json
// Response 200
{
  "vault_path": "/path/to/vault",
  "vault_available": true,
  "cli_available": true,
  "companion_online": false,
  "mode": "cli",
  "project_root": "01_Projects",
  "index_state": "ready",
  "sync_mode": "filesystem",
  "write_queue": {
    "pending": 0
  }
}
```

---

## AI Intent Classification

When a user message is sent via `POST /api/chat/send`, the backend classifies the intent before routing to the appropriate handler.

Relative dates and clock times are read in the optional `timezone` (an IANA name) the client sends, otherwise in the schedule settings' zone, and stored in UTC. A name that fits several tasks or events is answered with a question instead of an action.

### Supported Intents

| Intent             | Description                              | Module             |
| ------------------ | ---------------------------------------- | ------------------ |
| `general_chat`     | General conversation, no specific action | AI Chat            |
| `create_todo`      | Create a new task                        | Todo Service       |
| `query_todos`      | List or search tasks                     | Todo Service       |
| `update_todo`      | Modify an existing task                  | Todo Service       |
| `delete_todo`      | Remove a task                            | Todo Service       |
| `complete_todo`    | Mark a task as done                      | Todo Service       |
| `create_event`     | Create a calendar event                  | Calendar Service   |
| `query_events`     | List or search events                    | Calendar Service   |
| `update_event`     | Modify an existing event                 | Calendar Service   |
| `delete_event`     | Remove an event                          | Calendar Service   |
| `search`           | Full-text search across all data         | Search Service     |
| `delegate_task`    | Assign an async task to the AI agent     | Agent Service      |
| `daily_briefing`   | Request today's summary                  | Briefing Service   |
| `suggest_time`     | Suggest available time slots             | Scheduling Service |
| `check_conflicts`  | Check for scheduling conflicts           | Scheduling Service |
| `analyze_schedule` | Analyze schedule patterns                | Scheduling Service |

---

## Error Response Format

All errors follow a consistent format:

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "due_date must be in the future",
    "details": {
      "field": "due_date",
      "value": "2026-01-01T00:00:00Z"
    }
  }
}
```

### Error Codes

| HTTP Status | Code               | Description                              |
| ----------- | ------------------ | ---------------------------------------- |
| 400         | `VALIDATION_ERROR` | Invalid request body or parameters       |
| 401         | `UNAUTHORIZED`     | Missing or invalid JWT token             |
| 403         | `FORBIDDEN`        | Token valid but insufficient permissions |
| 404         | `NOT_FOUND`        | Resource does not exist                  |
| 409         | `CONFLICT`         | Resource conflict (e.g., duplicate)      |
| 422         | `UNPROCESSABLE`    | Semantically invalid request             |
| 429         | `RATE_LIMITED`     | Too many requests                        |
| 500         | `INTERNAL_ERROR`   | Unexpected server error                  |
| 503         | `AI_UNAVAILABLE`   | LLM provider is unreachable              |
