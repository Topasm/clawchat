"""Reading and writing clock times the way the person chatting means them.

The model answers "tomorrow at 3pm" with a wall-clock time, and the database
stores UTC. Everything between the two goes through here, so no handler stores
a local 15:00 as 15:00 UTC or prints a UTC time back as if it were local.
"""

from __future__ import annotations

from datetime import datetime, time, timezone, tzinfo

from sqlalchemy.ext.asyncio import AsyncSession

from services.notifications import schedule_settings

#: A day with no clock time, as every client writes and reads one.
END_OF_DAY = time(23, 59, 59)


async def resolve_user_zone(db: AsyncSession, name: str | None) -> tzinfo:
    """The client's own zone, or the schedule settings' zone when it sent none."""
    cleaned = (name or "").strip()
    if cleaned and schedule_settings.is_zone(cleaned):
        return schedule_settings.resolve_zone(cleaned)
    return (await schedule_settings.load(db)).zone


def as_local(value: datetime, zone: tzinfo) -> datetime:
    """A stored value (naive means UTC) on the wall clock of ``zone``."""
    aware = value if value.tzinfo is not None else value.replace(tzinfo=timezone.utc)
    return aware.astimezone(zone)


def parse_local(raw: object, zone: tzinfo) -> datetime:
    """A classifier-supplied time; one without an offset is on the user's clock.

    A malformed value raises: the orchestrator then tells the user the action
    failed, which beats acting on a time nobody asked for.
    """
    value = raw if isinstance(raw, datetime) else datetime.fromisoformat(str(raw))
    return value.replace(tzinfo=zone) if value.tzinfo is None else value.astimezone(zone)


def parse_due(raw: object, zone: tzinfo) -> datetime | None:
    """A due date in the user's zone; a bare day is due at the end of that day."""
    if raw is None or raw == "":
        return None
    due = parse_local(raw, zone)
    return end_of_day(due) if due.time() == time.min else due


def end_of_day(day: datetime) -> datetime:
    return day.replace(
        hour=END_OF_DAY.hour,
        minute=END_OF_DAY.minute,
        second=END_OF_DAY.second,
        microsecond=0,
    )


def to_utc(value: datetime | None) -> datetime | None:
    """For storage: SQLite drops the offset, so only UTC may reach it."""
    return value.astimezone(timezone.utc) if value is not None else None


def format_local(value: datetime, zone: tzinfo) -> str:
    return as_local(value, zone).strftime("%Y-%m-%d %H:%M")


def describe_now(zone: tzinfo, now: datetime | None = None) -> str:
    """The classifier's reference point for "tomorrow" and "at 3pm"."""
    local = (now or datetime.now(timezone.utc)).astimezone(zone)
    offset = local.strftime("%z")
    return f"{local:%A} {local:%Y-%m-%d %H:%M} (UTC{offset[:3]}:{offset[3:5]})"
