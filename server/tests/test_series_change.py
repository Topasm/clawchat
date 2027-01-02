"""Changing a repeating event from chat: every repeat, or those from a day on.

The user is in Seoul, where 08:00 is still the day before in UTC, so weekdays,
deleted days and the end of a series all shift when they are mixed up.
"""

import json
from datetime import date, datetime, timedelta, timezone
from zoneinfo import ZoneInfo

import pytest
from icalendar import Calendar
from sqlalchemy import select

from models.event import Event
from services.calendar import calendar_service
from services.chat.intent_handlers import IntentContext, get_intent_handler
from services.notifications import schedule_settings
from utils import make_id

SEOUL = ZoneInfo("Asia/Seoul")
#: 7 January 2030 is a Monday.
START = datetime(2030, 1, 7, 8, tzinfo=SEOUL)


@pytest.fixture(autouse=True)
def seoul(monkeypatch):
    monkeypatch.setattr(schedule_settings.settings, "schedule_timezone", "Asia/Seoul")


async def add_series(db, rule="FREQ=WEEKLY;BYDAY=MO", start=START, deleted=(), **fields):
    event = Event(
        id=make_id("evt_"),
        title="팀 미팅",
        start_time=start.astimezone(timezone.utc),
        end_time=(start + timedelta(hours=1)).astimezone(timezone.utc),
        recurrence_rule=rule,
        recurrence_exceptions=json.dumps(list(deleted)) if deleted else None,
        **fields,
    )
    db.add(event)
    await db.flush()
    db.expire(event)
    await db.refresh(event)
    return event


async def update(db, intent="update_event", **params):
    ctx = IntentContext(
        db=db, ai=None, ws=None, intent=intent, conversation_id=None, zone=SEOUL,
        params={"title": "팀 미팅", **params},
    )
    reply = await get_intent_handler(intent).handle(ctx)
    db.expire_all()
    return reply


async def days(db, until=date(2030, 2, 11)):
    """Every start before ``until`` on the user's clock, e.g. "0107 08"."""
    rows = await calendar_service.events_between(
        db, datetime(2029, 12, 1, tzinfo=timezone.utc),
        datetime.combine(until, datetime.min.time(), tzinfo=SEOUL).astimezone(timezone.utc),
    )
    starts = [row["start_time"] if isinstance(row, dict) else row.start_time for row in rows]
    return [f"{s.replace(tzinfo=timezone.utc).astimezone(SEOUL):%m%d %H}" for s in starts]


async def test_a_new_time_from_a_day_on_keeps_the_earlier_days(db_session):
    series = await add_series(db_session, location="연구실", deleted=["2030-01-27"])
    text, metadata = await update(
        db_session,
        event_day="2030-01-21",
        start_time="2030-01-21T10:00:00",
        repeat_scope="this_and_future",
    )
    assert "from 2030-01-21 10:00 on" in text
    # The 28th was deleted and stays deleted, though its UTC date is another one now.
    assert await days(db_session) == ["0107 08", "0114 08", "0121 10", "0204 10"]
    later = await db_session.get(Event, metadata["event_id"])
    assert later.id != series.id
    assert later.location == "연구실"
    assert later.end_time - later.start_time == timedelta(hours=1)


async def test_from_the_first_day_on_changes_the_series_itself(db_session):
    series_id = (await add_series(db_session)).id
    _, metadata = await update(
        db_session, event_day="2030-01-01", location="3호실", repeat_scope="this_and_future"
    )
    assert metadata["event_id"] == series_id
    assert len((await db_session.execute(select(Event))).scalars().all()) == 1


async def test_a_day_without_the_event_means_from_the_next_repeat(db_session):
    await add_series(db_session, rule="FREQ=DAILY;INTERVAL=3")
    await update(
        db_session,
        event_day="2030-01-14",
        start_time="2030-01-14T16:00:00",
        repeat_scope="this_and_future",
    )
    assert (await days(db_session, date(2030, 1, 20))) == [
        "0107 08", "0110 08", "0113 08", "0116 16", "0119 16",
    ]


@pytest.mark.parametrize(
    ("rule", "params", "expected"),
    [
        # Named as the new weekdays.
        (
            "FREQ=WEEKLY",
            {"event_day": "2030-01-21", "repeat_days": ["TU"]},
            ["0107 08", "0114 08", "0122 08", "0129 08", "0205 08"],
        ),
        # "From next week on" names a Monday; Thursdays become Tuesdays that week.
        (
            "FREQ=WEEKLY;BYDAY=TH",
            {"event_day": "2030-01-21", "repeat_days": ["TU"], "start_time": "2030-01-21T10:00:00"},
            ["0110 08", "0117 08", "0122 10", "0129 10", "0205 10"],
        ),
        # Nothing lands before the named day.
        (
            "FREQ=WEEKLY;BYDAY=FR",
            {"event_day": "2030-01-18", "start_time": "2030-01-21T08:00:00"},
            ["0111 08", "0121 08", "0128 08", "0204 08"],
        ),
        # Every other week keeps its weeks.
        (
            "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO",
            {"event_day": "2030-01-14", "repeat_days": ["WE"]},
            ["0107 08", "0123 08", "0206 08"],
        ),
        # One weekday of several moves, the others stay.
        (
            "FREQ=WEEKLY;BYDAY=MO,WE",
            {"event_day": "2030-01-23", "start_time": "2030-01-24"},
            ["0107 08", "0109 08", "0114 08", "0116 08", "0121 08", "0124 08",
             "0128 08", "0131 08", "0204 08", "0207 08"],
        ),
    ],
)
async def test_another_weekday_from_a_day_on(db_session, rule, params, expected):
    start = START + timedelta(days={"TH": 3, "FR": 4}.get(rule[-2:], 0))
    await add_series(db_session, rule=rule, start=start)
    await update(db_session, repeat_scope="this_and_future", **params)
    assert await days(db_session) == expected


async def test_another_weekday_for_every_repeat(db_session):
    series_id = (await add_series(db_session, deleted=["2030-01-13"])).id
    text, metadata = await update(db_session, repeat_days=["WE", "FR"], repeat_scope="all")
    assert "Wednesday, Friday" in text
    assert metadata["event_id"] == series_id
    assert (await days(db_session, date(2030, 1, 20))) == ["0109 08", "0111 08", "0116 08", "0118 08"]


async def test_a_deleted_week_stays_deleted_on_the_new_weekday(db_session):
    await add_series(db_session, deleted=["2030-01-13"])
    await update(db_session, repeat_days=["WE"], repeat_scope="all")
    assert (await days(db_session, date(2030, 1, 31))) == ["0109 08", "0123 08", "0130 08"]


@pytest.mark.parametrize(
    "fields",
    [
        {"rule": "FREQ=WEEKLY;BYDAY=MO;COUNT=4"},
        {"rule": "RRULE:FREQ=WEEKLY;BYDAY=MO;UNTIL=20300128T145959Z"},
        # Cancelled "from 4 February on".
        {
            "rule": "FREQ=WEEKLY;BYDAY=MO",
            "recurrence_end": datetime(2030, 2, 2, 23, 59, 59, 999999, tzinfo=timezone.utc),
        },
    ],
)
@pytest.mark.parametrize("new_day", [["WE"], ["MO"]])
async def test_a_series_that_ends_keeps_its_number_of_days(db_session, fields, new_day):
    await add_series(db_session, **fields)
    await update(
        db_session,
        event_day="2030-01-21",
        start_time="2030-01-21T10:00:00",
        repeat_days=new_day,
        repeat_scope="this_and_future",
    )
    later = ["0123 10", "0130 10"] if new_day == ["WE"] else ["0121 10", "0128 10"]
    assert await days(db_session, date(2030, 3, 1)) == ["0107 08", "0114 08", *later]


async def test_the_exported_first_part_of_a_counted_series_ends(db_session):
    await add_series(db_session, rule="FREQ=WEEKLY;BYDAY=MO;COUNT=4")
    await update(
        db_session,
        event_day="2030-01-21",
        start_time="2030-01-21T10:00:00",
        repeat_scope="this_and_future",
    )
    exported = Calendar.from_ical(await calendar_service.export_events_ical(db_session))
    first, later = (vevent["RRULE"] for vevent in exported.walk("VEVENT"))
    assert "COUNT" not in first and first["UNTIL"][0].date() == date(2030, 1, 19)
    assert later["COUNT"] == [2] and "UNTIL" not in later
    assert (first["BYDAY"], later["BYDAY"]) == (["SU"], ["MO"])


async def test_weekdays_are_the_users_when_the_rule_is_read_elsewhere(db_session, monkeypatch):
    # The rule is read in UTC, where Monday 08:00 in Seoul is a Sunday.
    monkeypatch.setattr(schedule_settings.settings, "schedule_timezone", "UTC")
    await add_series(db_session, rule="FREQ=WEEKLY;BYDAY=SU")
    await update(
        db_session, event_day="2030-01-21", repeat_days=["WE"], repeat_scope="this_and_future"
    )
    assert await days(db_session) == ["0107 08", "0114 08", "0123 08", "0130 08", "0206 08"]


async def test_an_all_day_series_moves_to_another_weekday(db_session):
    await add_series(
        db_session, start=datetime(2030, 1, 7, tzinfo=timezone.utc), is_all_day=True
    )
    text, _ = await update(
        db_session, event_day="2030-01-21", repeat_days=["TU"], repeat_scope="this_and_future"
    )
    assert "from 2030-01-22 on" in text
    # Midnight UTC reads 09:00 in Seoul here.
    assert await days(db_session) == ["0107 09", "0114 09", "0122 09", "0129 09", "0205 09"]


@pytest.mark.parametrize(
    ("rule", "params"),
    [
        ("FREQ=MONTHLY", {"event_day": "2030-02-07", "repeat_days": ["TU"]}),
        ("FREQ=WEEKLY;UNTIL=20300120", {"event_day": "2030-01-21", "location": "3호실"}),
        ("FREQ=WEEKLY", {"location": "3호실"}),
        # Which of the two weekdays moves is not clear.
        (
            "FREQ=WEEKLY;BYDAY=MO,WE",
            {"event_day": "2030-01-18", "start_time": "2030-01-24T08:00:00"},
        ),
    ],
)
async def test_what_cannot_be_read_changes_nothing(db_session, rule, params):
    await add_series(db_session, rule=rule)
    before = await days(db_session)
    text, metadata = await update(db_session, repeat_scope="this_and_future", **params)
    assert metadata is None
    assert "haven't changed anything" in text
    assert await days(db_session) == before
    assert len((await db_session.execute(select(Event))).scalars().all()) == 1


async def test_an_event_from_a_connected_calendar_is_left_alone(db_session):
    from exceptions import ConflictError

    await add_series(db_session, origin="remote")
    with pytest.raises(ConflictError):
        await update(
            db_session, event_day="2030-01-21", repeat_days=["TU"], repeat_scope="this_and_future"
        )
    assert len((await db_session.execute(select(Event))).scalars().all()) == 1


async def test_an_early_repeat_is_found_on_the_users_day(db_session):
    # The database returns UTC without a zone, and 08:00 in Seoul is the day before there.
    await add_series(db_session, rule="FREQ=DAILY")
    text, _ = await update(db_session, intent="delete_event", start_time="2030-01-09")
    assert "2030-01-09 08:00" in text
    assert await days(db_session, date(2030, 1, 12)) == ["0107 08", "0108 08", "0110 08", "0111 08"]
