"""Calendar event recurrence is independent of retired task recurrence."""

from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo

from services.calendar.recurrence_service import generate_occurrences, parse_rrule


# --- event expansion -----------------------------------------------------


class FakeEvent:
    def __init__(self, **kwargs):
        self.id = "evt_1"
        self.project_id = None
        self.title = "Standup"
        self.description = None
        self.location = None
        self.is_all_day = False
        self.reminder_minutes = None
        self.recurrence_rule = "FREQ=DAILY"
        self.recurrence_end = None
        self.recurrence_exceptions = None
        self.start_time = datetime(2026, 8, 28, 9, 0, tzinfo=timezone.utc)
        self.end_time = datetime(2026, 8, 28, 9, 30, tzinfo=timezone.utc)
        self.tags = None
        self.created_at = self.start_time
        self.updated_at = self.start_time
        self.__dict__.update(kwargs)


def test_occurrences_exclude_the_base_event():
    event = FakeEvent()

    occurrences = generate_occurrences(
        event,
        datetime(2026, 8, 28, tzinfo=timezone.utc),
        datetime(2026, 8, 31, 23, 59, tzinfo=timezone.utc),
    )

    dates = [o["occurrence_date"] for o in occurrences]
    assert dates == ["2026-08-29", "2026-08-30", "2026-08-31"]


def test_occurrences_keep_the_series_duration():
    event = FakeEvent()

    occurrence = generate_occurrences(
        event,
        datetime(2026, 8, 28, tzinfo=timezone.utc),
        datetime(2026, 8, 29, 23, 59, tzinfo=timezone.utc),
    )[0]

    assert occurrence["end_time"] - occurrence["start_time"] == timedelta(minutes=30)


def test_occurrences_stop_at_recurrence_end():
    event = FakeEvent(recurrence_end=datetime(2026, 8, 30, 23, 59, tzinfo=timezone.utc))

    occurrences = generate_occurrences(
        event,
        datetime(2026, 8, 28, tzinfo=timezone.utc),
        datetime(2026, 9, 30, tzinfo=timezone.utc),
    )

    assert [o["occurrence_date"] for o in occurrences] == ["2026-08-29", "2026-08-30"]


def test_a_naive_range_still_expands_against_an_aware_series():
    """The API layer can hand in naive bounds read back from SQLite."""
    event = FakeEvent()

    occurrences = generate_occurrences(
        event, datetime(2026, 8, 28), datetime(2026, 8, 30, 23, 59)
    )

    assert [o["occurrence_date"] for o in occurrences] == ["2026-08-29", "2026-08-30"]


def test_exception_dates_are_omitted_from_expansion():
    event = FakeEvent(recurrence_exceptions='["2026-08-29"]')

    occurrences = generate_occurrences(
        event,
        datetime(2026, 8, 28, tzinfo=timezone.utc),
        datetime(2026, 8, 30, 23, 59, tzinfo=timezone.utc),
    )

    assert [o["occurrence_date"] for o in occurrences] == ["2026-08-30"]


def test_malformed_rule_expands_to_nothing():
    assert (
        parse_rrule(
            "NOPE",
            datetime(2026, 8, 28, tzinfo=timezone.utc),
            datetime(2026, 8, 28, tzinfo=timezone.utc),
            datetime(2026, 8, 30, tzinfo=timezone.utc),
        )
        == []
    )


def test_an_until_in_utc_ends_a_series_read_back_from_sqlite():
    """Clients write ``UNTIL=...Z``; SQLite hands the start back without a zone."""
    start = datetime(2026, 8, 28, 9, 0)
    window = (datetime(2026, 8, 28), datetime(2026, 9, 30))

    assert len(parse_rrule("RRULE:FREQ=DAILY;UNTIL=20260830T145959Z", start, *window)) == 3
    assert len(parse_rrule("RRULE:FREQ=DAILY;UNTIL=20260830", start, *window)) == 3


def test_an_until_without_a_time_works_for_an_aware_start():
    start = datetime(2026, 8, 28, 9, 0, tzinfo=timezone.utc)
    dates = parse_rrule("FREQ=DAILY;UNTIL=20260830", start, start, start + timedelta(days=30))

    assert len(dates) == 3


SEOUL = ZoneInfo("Asia/Seoul")


def test_weekdays_are_the_users_own():
    """Monday 08:00 in Seoul is still Sunday in UTC; its repeats are Mondays too."""
    event = FakeEvent(
        recurrence_rule="RRULE:FREQ=WEEKLY;BYDAY=MO",
        start_time=datetime(2027, 1, 3, 23, 0),
        end_time=datetime(2027, 1, 4, 0, 0),
    )

    occurrences = generate_occurrences(
        event, datetime(2027, 1, 1), datetime(2027, 1, 31), SEOUL
    )

    assert [o["start_time"] for o in occurrences] == [
        datetime(2027, 1, 10, 23), datetime(2027, 1, 17, 23), datetime(2027, 1, 24, 23)
    ]
    assert occurrences[0]["occurrence_date"] == "2027-01-10"


def test_an_all_day_series_keeps_its_own_days():
    event = FakeEvent(
        recurrence_rule="FREQ=WEEKLY;BYDAY=MO",
        is_all_day=True,
        start_time=datetime(2027, 1, 4),
        end_time=None,
    )

    occurrences = generate_occurrences(
        event, datetime(2027, 1, 1), datetime(2027, 1, 12), ZoneInfo("America/New_York")
    )

    assert [o["occurrence_date"] for o in occurrences] == ["2027-01-11"]


def test_a_repeat_keeps_its_clock_time_across_dst():
    event = FakeEvent(
        recurrence_rule="FREQ=WEEKLY",
        start_time=datetime(2027, 3, 8, 14, 0),  # 09:00 in New York, before DST
        end_time=None,
    )

    occurrences = generate_occurrences(
        event, datetime(2027, 3, 9), datetime(2027, 3, 16), ZoneInfo("America/New_York")
    )

    assert [o["start_time"] for o in occurrences] == [datetime(2027, 3, 15, 13, 0)]
