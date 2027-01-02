"""Chat commands act on the right thing, at the time the user meant.

The user is in Seoul (UTC+9) throughout, so a wall-clock time stored or shown
as UTC is nine hours off and fails here.
"""

from datetime import datetime, timedelta, timezone
from types import SimpleNamespace
from zoneinfo import ZoneInfo

import pytest

from domain.task import TaskStatus
from models.conversation import Conversation
from models.event import Event
from models.todo import Todo
from services.calendar import calendar_service, scheduling_service
from services.chat.intent_classifier import classify_intent
from services.chat.intent_handlers import IntentContext, get_intent_handler
from services.chat.user_time import describe_now, resolve_user_zone
from services.notifications import schedule_settings
from utils import make_id

SEOUL = ZoneInfo("Asia/Seoul")


async def run(db, intent, conversation_id=None, **params):
    ctx = IntentContext(
        db=db,
        ai=None,
        ws=None,
        intent=intent,
        params=params,
        conversation_id=conversation_id,
        zone=SEOUL,
    )
    return await get_intent_handler(intent).handle(ctx)


async def add_todo(db, title, status=TaskStatus.PENDING, **fields):
    todo = Todo(
        id=make_id("todo_"), title=title, status=status, priority="medium", **fields
    )
    db.add(todo)
    await db.flush()
    return todo


async def add_event(db, title, start, **fields):
    event = Event(
        id=make_id("evt_"), title=title, start_time=start.astimezone(timezone.utc), **fields
    )
    db.add(event)
    await db.flush()
    return event


async def stored(db, model, item_id, field):
    """The column as the database returns it: naive UTC."""
    item = await db.get(model, item_id)
    await db.refresh(item)
    return getattr(item, field).replace(tzinfo=None)


def in_days(days, hour=15):
    return datetime.now(SEOUL).replace(
        hour=hour, minute=0, second=0, microsecond=0
    ) + timedelta(days=days)


# --- the user's clock -----------------------------------------------------


def test_now_is_described_on_the_users_clock():
    now = datetime(2027, 1, 1, 16, 30, tzinfo=timezone.utc)
    assert describe_now(SEOUL, now) == "Saturday 2027-01-02 01:30 (UTC+09:00)"


async def test_the_classifier_is_told_the_users_date():
    seen = {}

    async def function_call(**kwargs):
        seen.update(kwargs)
        return {}

    await classify_intent(
        "내일 3시 미팅", SimpleNamespace(function_call=function_call), zone=SEOUL
    )
    assert f"{datetime.now(SEOUL):%Y-%m-%d}" in seen["system_prompt"]
    assert "UTC+09:00" in seen["system_prompt"]


async def test_the_clients_zone_wins_and_an_unknown_one_falls_back(db_session):
    fallback = (await schedule_settings.load(db_session)).zone
    assert await resolve_user_zone(db_session, "Asia/Seoul") == SEOUL
    for name in (None, "", "Mars/Olympus", "../etc/passwd"):
        assert await resolve_user_zone(db_session, name) == fallback


async def test_an_event_is_stored_in_utc_and_reported_in_local_time(db_session):
    text, metadata = await run(
        db_session,
        "create_event",
        title="교수님 미팅",
        start_time="2027-01-02T15:00:00",
        end_time="2027-01-02T16:00:00",
    )
    assert text == "Created event: '교수님 미팅' starting at 2027-01-02 15:00."
    assert metadata["event_start_time"] == "2027-01-02T06:00:00+00:00"
    assert await stored(
        db_session, Event, metadata["event_id"], "start_time"
    ) == datetime(2027, 1, 2, 6)
    assert await stored(
        db_session, Event, metadata["event_id"], "end_time"
    ) == datetime(2027, 1, 2, 7)


@pytest.mark.parametrize(
    ("raw", "utc"),
    [
        ("2027-01-02", datetime(2027, 1, 2, 14, 59, 59)),
        ("2027-01-02T00:00:00", datetime(2027, 1, 2, 14, 59, 59)),
        ("2027-01-02T18:00:00", datetime(2027, 1, 2, 9)),
        ("2027-01-02T18:00:00+00:00", datetime(2027, 1, 2, 18)),
    ],
)
async def test_a_due_date_is_read_in_the_users_zone(db_session, raw, utc):
    _, created = await run(db_session, "create_todo", title="보고서", due_date=raw)
    assert await stored(db_session, Todo, created["todo_id"], "due_date") == utc

    other = await add_todo(db_session, "발표")
    await run(db_session, "update_todo", title="발표", due_date=raw)
    assert await stored(db_session, Todo, other.id, "due_date") == utc


async def test_a_day_without_a_time_becomes_a_local_deadline(db_session):
    text, metadata = await run(
        db_session, "create_event", title="초록 제출", start_time="2027-01-02"
    )
    assert text == "Created task: '초록 제출', due 2027-01-02."
    assert await stored(
        db_session, Todo, metadata["todo_id"], "due_date"
    ) == datetime(2027, 1, 2, 14, 59, 59)


async def test_a_step_proposed_from_chat_keeps_the_local_day(db_session):
    from models.plan_proposal import PlanProposal
    from schemas.task import PlanPayload

    parent = await add_todo(db_session, "논문")
    conversation = Conversation(id=make_id("conv_"), project_todo_id=parent.id)
    db_session.add(conversation)
    await db_session.flush()

    _, metadata = await run(
        db_session,
        "create_todo",
        conversation.id,
        title="초안",
        due_date="2027-01-02T08:00:00",
    )
    proposal = await db_session.get(PlanProposal, metadata["plan_proposal_id"])
    payload = PlanPayload.model_validate_json(proposal.payload_json)
    assert str(payload.subtasks[0].due_date) == "2027-01-02"


async def test_moving_and_checking_an_event_use_local_time(db_session):
    event = await add_event(db_session, "미팅", in_days(1))
    day = f"{in_days(2):%Y-%m-%d}"
    await run(db_session, "update_event", title="미팅", start_time=f"{day}T10:00:00")
    await db_session.refresh(event)

    text, _ = await run(db_session, "check_conflicts", start_time=f"{day}T10:00:00")
    assert text == f"You have 1 conflict(s):\n- 미팅 ({day} 10:00)"
    text, _ = await run(db_session, "check_conflicts", start_time=f"{day}T19:00:00")
    assert text.startswith("You're free")


async def test_suggested_times_are_working_hours_where_the_user_is(db_session):
    async def unavailable(**_kwargs):
        raise RuntimeError("no AI")

    monday = datetime(2027, 1, 4, tzinfo=SEOUL)
    # Ends at 10:00, so the day's first slot starts where a stored UTC time does.
    await add_event(
        db_session,
        "아침 회의",
        monday.replace(hour=9),
        end_time=monday.replace(hour=10).astimezone(timezone.utc),
    )
    suggestions = await scheduling_service.suggest_best_time(
        db_session,
        SimpleNamespace(generate_completion=unavailable),
        "면담",
        60,
        monday.astimezone(timezone.utc),
        zone=SEOUL,
    )
    assert [s["start"] for s in suggestions[:2]] == [
        "2027-01-04T10:00:00+09:00",
        "2027-01-05T09:00:00+09:00",
    ]


# --- which task, which event ----------------------------------------------


@pytest.mark.parametrize("intent", ["delete_todo", "complete_todo", "update_todo"])
async def test_several_partial_matches_are_asked_about_not_guessed(db_session, intent):
    draft = await add_todo(db_session, "논문 초안 쓰기")
    reply = await add_todo(db_session, "논문 리뷰 답변")

    text, metadata = await run(db_session, intent, title="논문", description="x")

    assert metadata is None
    assert "논문 초안 쓰기" in text and "논문 리뷰 답변" in text
    assert "full name" in text
    for todo in (draft, reply):
        await db_session.refresh(todo)
        assert todo.status == TaskStatus.PENDING
        assert todo.description is None


async def test_a_full_name_settles_it(db_session):
    await add_todo(db_session, "논문")
    keep = await add_todo(db_session, "논문 리뷰")
    _, metadata = await run(db_session, "delete_todo", title="논문")
    assert metadata["todo_title"] == "논문"
    assert await db_session.get(Todo, keep.id) is not None


async def test_completing_picks_the_open_task_over_a_finished_namesake(db_session):
    now = datetime.now(timezone.utc)
    still_open = await add_todo(db_session, "주간 보고", created_at=now - timedelta(days=7))
    await add_todo(db_session, "주간 보고", TaskStatus.COMPLETED, created_at=now)
    _, metadata = await run(db_session, "complete_todo", title="주간 보고")
    assert metadata["todo_id"] == still_open.id


async def test_deleting_one_of_two_namesakes_points_to_the_list(db_session):
    """Repeating the same name could never tell them apart."""
    await add_todo(db_session, "주간 보고")
    await add_todo(db_session, "주간 보고", TaskStatus.COMPLETED)
    text, metadata = await run(db_session, "delete_todo", title="주간 보고")
    assert metadata is None
    assert "(completed)" in text
    assert "share a name" in text


async def test_the_whole_task_list_is_searched(db_session):
    now = datetime.now(timezone.utc)
    old = await add_todo(db_session, "오래된 과제", created_at=now - timedelta(days=90))
    for index in range(100):
        await add_todo(db_session, f"할 일 {index}", created_at=now)
    _, metadata = await run(db_session, "complete_todo", title="오래된 과제")
    assert metadata["todo_id"] == old.id


async def test_the_list_counts_open_tasks_only(db_session):
    await add_todo(db_session, "끝난 일", TaskStatus.COMPLETED)
    await add_todo(db_session, "취소한 일", TaskStatus.CANCELLED)
    await add_todo(db_session, "할 일")
    text, _ = await run(db_session, "query_todos")
    assert text == "You have 1 open task(s):\n- [pending] 할 일"


async def test_upcoming_events_leave_out_the_past_and_expand_repeats(db_session):
    for days in range(1, 102):
        await add_event(db_session, "지난 일정", in_days(-days))
    weekly = in_days(-14, hour=9)
    await add_event(db_session, "주간 회의", weekly, recurrence_rule="FREQ=WEEKLY")
    await add_event(db_session, "교수님 미팅", in_days(1))

    text, _ = await run(db_session, "query_events")

    assert "지난 일정" not in text
    assert f"- 교수님 미팅 at {in_days(1):%Y-%m-%d} 15:00" in text
    assert f"- 주간 회의 at {in_days(7):%Y-%m-%d} 09:00" in text


async def test_an_upcoming_event_is_found_behind_a_long_history(db_session):
    for days in range(1, 102):
        await add_event(db_session, "팀 미팅", in_days(-days))
    upcoming = await add_event(db_session, "팀 미팅", in_days(1))
    _, metadata = await run(db_session, "delete_event", title="팀 미팅")
    assert metadata["event_id"] == upcoming.id


async def test_the_day_tells_same_named_events_apart(db_session):
    await add_event(db_session, "팀 미팅", in_days(1, hour=8))
    second = await add_event(db_session, "팀 미팅", in_days(2, hour=8))

    text, metadata = await run(db_session, "delete_event", title="팀 미팅")
    assert metadata is None
    assert f"{in_days(1):%Y-%m-%d} 08:00" in text

    _, metadata = await run(
        db_session, "delete_event", title="팀 미팅", start_time=f"{in_days(2):%Y-%m-%d}"
    )
    assert metadata["event_id"] == second.id


async def cancelled_days(db, event):
    """``event``'s days over the next four weeks that are gone, as offsets from today."""
    starts = await calendar_service.occurrence_starts(
        db, event, in_days(0, hour=0).astimezone(timezone.utc), in_days(28).astimezone(timezone.utc)
    )
    left = {(start.astimezone(SEOUL).date() - in_days(0).date()).days for start in starts}
    return [day for day in (1, 8, 15, 22) if day not in left]


async def add_weekly(db):
    # 08:00 in Seoul is still the day before in UTC, where deleted days are kept.
    return await add_event(
        db, "팀 미팅", in_days(-6, hour=8), recurrence_rule="FREQ=WEEKLY"
    )


@pytest.mark.parametrize(
    ("scope", "gone"),
    [(None, [8]), ("this_only", [8]), ("this_and_future", [8, 15, 22])],
)
async def test_cancelling_a_named_day_keeps_the_rest_of_a_series(db_session, scope, gone):
    series = await add_weekly(db_session)
    params = {"repeat_scope": scope} if scope else {}
    text, metadata = await run(
        db_session, "delete_event", title="팀 미팅", start_time=f"{in_days(8):%Y-%m-%d}", **params
    )
    assert f"{in_days(8):%Y-%m-%d} 08:00" in text
    assert metadata["event_id"] == series.id
    assert await cancelled_days(db_session, series) == gone


@pytest.mark.parametrize(
    "params",
    [
        {},
        {"repeat_scope": "this_only"},
        {"repeat_scope": "this_and_future"},
        {"start_time": f"{in_days(9):%Y-%m-%d}"},
        {"repeat_scope": "all", "start_time": f"{in_days(8):%Y-%m-%d}"},
    ],
)
async def test_an_unclear_cancellation_of_a_series_deletes_nothing(db_session, params):
    series = await add_weekly(db_session)
    text, metadata = await run(db_session, "delete_event", title="팀 미팅", **params)
    assert metadata is None
    assert f"next on {in_days(1):%Y-%m-%d} 08:00" in text
    assert await cancelled_days(db_session, series) == []


async def test_the_whole_series_goes_only_when_asked_for(db_session):
    series = await add_weekly(db_session)
    _, metadata = await run(db_session, "delete_event", title="팀 미팅", repeat_scope="all")
    assert metadata["action_type"] == "event_deleted"
    assert await db_session.get(Event, series.id) is None


async def test_a_day_finds_the_repeat_among_namesakes(db_session):
    series = await add_weekly(db_session)
    once = await add_event(db_session, "팀 미팅", in_days(3))
    _, metadata = await run(
        db_session, "delete_event", title="팀 미팅", start_time=f"{in_days(8):%Y-%m-%d}"
    )
    assert metadata["event_id"] == series.id
    assert await cancelled_days(db_session, series) == [8]
    assert await db_session.get(Event, once.id) is not None


async def test_an_all_day_repeat_is_cancelled_on_its_own_day(db_session):
    day = datetime.combine(in_days(1).date(), datetime.min.time(), tzinfo=timezone.utc)
    series = await add_event(
        db_session, "휴가", day, is_all_day=True, recurrence_rule="FREQ=DAILY"
    )
    _, metadata = await run(
        db_session, "delete_event", title="휴가", start_time=f"{in_days(8):%Y-%m-%d}"
    )
    assert metadata["occurrence_date"] == f"{in_days(8):%Y-%m-%d}"
    assert await cancelled_days(db_session, series) == [8]


def local(moment):
    return moment.replace(tzinfo=timezone.utc).astimezone(SEOUL).strftime("%Y-%m-%d %H:%M")


def at(days, clock=""):
    return f"{in_days(days):%Y-%m-%d}{clock}"


@pytest.mark.parametrize(
    ("start", "moved_to", "ends"),
    [
        (at(9, "T16:00:00"), at(9, " 16:00"), at(9, " 17:00")),
        # A day alone keeps the clock time.
        (at(9), at(9, " 08:00"), at(9, " 09:00")),
    ],
)
async def test_moving_a_named_day_leaves_the_rest_of_a_series(db_session, start, moved_to, ends):
    series = await add_event(
        db_session,
        "팀 미팅",
        in_days(-6, hour=8),
        end_time=in_days(-6, hour=9).astimezone(timezone.utc),
        location="연구실",
        recurrence_rule="FREQ=WEEKLY",
    )
    text, metadata = await run(
        db_session, "update_event", title="팀 미팅", event_day=at(8), start_time=start
    )
    assert moved_to in text
    moved = await db_session.get(Event, metadata["event_id"])
    await db_session.refresh(moved)
    assert moved.id != series.id
    assert (local(moved.start_time), local(moved.end_time)) == (moved_to, ends)
    assert (moved.location, moved.recurrence_rule) == ("연구실", None)
    assert await cancelled_days(db_session, series) == [8]
    await db_session.refresh(series)
    assert local(series.start_time) == at(-6, " 08:00")


@pytest.mark.parametrize(
    "params",
    [
        {"start_time": at(0, "T16:00:00")},
        {"event_day": at(9), "start_time": at(9, "T16:00:00")},
        # No day to start from, and no word on how much of the series is meant.
        {"repeat_days": ["TU"], "repeat_scope": "this_and_future"},
        {"repeat_days": ["TU"]},
        {"event_day": at(8), "repeat_days": ["TU"]},
        {"start_time": at(3, "T16:00:00"), "repeat_scope": "all"},
    ],
)
async def test_an_unclear_move_of_a_series_changes_nothing(db_session, params):
    series = await add_weekly(db_session)
    _, metadata = await run(db_session, "update_event", title="팀 미팅", **params)
    assert metadata is None
    assert await cancelled_days(db_session, series) == []
    await db_session.refresh(series)
    assert local(series.start_time) == at(-6, " 08:00")


async def test_a_new_time_for_every_repeat_keeps_the_days_and_the_deleted_one(
    db_session, monkeypatch
):
    monkeypatch.setattr(schedule_settings.settings, "schedule_timezone", "Asia/Seoul")
    series = await add_weekly(db_session)
    await run(db_session, "delete_event", title="팀 미팅", start_time=at(8))
    text, _ = await run(
        db_session,
        "update_event",
        title="팀 미팅",
        start_time=at(0, "T10:00:00"),
        repeat_scope="all",
    )
    assert "10:00" in text
    await db_session.refresh(series)
    assert local(series.start_time) == at(-6, " 10:00")
    # 10:00 in Seoul is the same UTC day, 08:00 was the day before.
    assert await cancelled_days(db_session, series) == [8]


async def test_a_new_place_without_a_day_describes_the_series(db_session):
    series = await add_weekly(db_session)
    await run(db_session, "update_event", title="팀 미팅", location="3호실")
    await db_session.refresh(series)
    assert series.location == "3호실"
    assert await cancelled_days(db_session, series) == []


async def test_moving_a_single_event_keeps_its_length(db_session):
    event = await add_event(
        db_session, "발표", in_days(1), end_time=in_days(1, hour=17).astimezone(timezone.utc)
    )
    await run(db_session, "update_event", title="발표", start_time=at(2))
    assert local(await stored(db_session, Event, event.id, "start_time")) == at(2, " 15:00")
    assert local(await stored(db_session, Event, event.id, "end_time")) == at(2, " 17:00")


async def test_a_new_time_keeps_the_last_day_of_a_shortened_series(db_session, monkeypatch):
    monkeypatch.setattr(schedule_settings.settings, "schedule_timezone", "Asia/Seoul")
    series = await add_event(db_session, "운동", in_days(1, hour=8), recurrence_rule="FREQ=DAILY")
    await run(
        db_session, "delete_event", title="운동", start_time=at(9), repeat_scope="this_and_future"
    )
    assert await cancelled_days(db_session, series) == [15, 22]
    await run(
        db_session, "update_event", title="운동", start_time=at(0, "T10:00:00"), repeat_scope="all"
    )
    await db_session.refresh(series)
    window = (in_days(0, hour=0).astimezone(timezone.utc), in_days(28).astimezone(timezone.utc))
    starts = await calendar_service.occurrence_starts(db_session, series, *window)
    assert local(starts[-1]) == at(8, " 10:00")
