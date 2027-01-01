"""Snapshots of the SQLite database, taken by hand and by the server itself.

The server makes two kinds on its own, in ``backups/`` beside the database:

* ``clawchat_daily_<time>.db`` -- one per local calendar day while it runs.
* ``clawchat_before_update_<revision>_<time>.db`` -- right before a startup
  changes the schema, named after the revision the data was on.

Each kind has its own retention, so a run of daily copies never pushes out the
copy from before an update. Anything else in the folder, the admin screen's
``clawchat_backup_<time>.db`` included, belongs to the user and is never
deleted here.
"""

from __future__ import annotations

import asyncio
import logging
import os
import shutil
import sqlite3
from datetime import datetime
from pathlib import Path

from config import settings
from services.database_lock import database_file

logger = logging.getLogger(__name__)

DAILY_PREFIX = "clawchat_daily_"
BEFORE_UPDATE_PREFIX = "clawchat_before_update_"
MANUAL_PREFIX = "clawchat_backup_"

#: Copies from before an update. At least two: see ``backup_before_update``.
BEFORE_UPDATE_KEEP = 3

#: How often the loop looks at the calendar. A laptop may sleep through any
#: computed "next midnight", so it checks the date instead of waiting for one.
CHECK_INTERVAL_SECONDS = 30 * 60

_PARTIAL_SUFFIX = ".partial"
_TIME_FORMAT = "%Y%m%d_%H%M%S"


def backup_dir(database: Path) -> Path:
    return database.parent / "backups"


def copy_sqlite_database(source_path: str | Path, backup_path: str | Path) -> None:
    """Snapshot a live database with SQLite's online backup API.

    Under WAL the recent commits live in ``-wal`` until a checkpoint, so a
    plain file copy can miss them or catch a page mid-write. The backup API
    copies one consistent read snapshot without blocking writers. The copy is
    switched back to a rollback journal so it is a single self-contained file,
    and only renamed into place once complete.
    """
    partial = Path(f"{backup_path}{_PARTIAL_SUFFIX}")
    source = sqlite3.connect(source_path, timeout=30)
    try:
        # Never more readable than the database itself, not even mid-copy.
        partial.touch(mode=0o600)
        destination = sqlite3.connect(partial)
        try:
            source.backup(destination)
            destination.execute("PRAGMA journal_mode=DELETE")
        finally:
            destination.close()
        shutil.copymode(source_path, partial)
        os.replace(partial, backup_path)
    except BaseException:
        partial.unlink(missing_ok=True)
        raise
    finally:
        source.close()


def create_backup(database: Path, prefix: str, *, now: datetime | None = None) -> Path:
    folder = backup_dir(database)
    folder.mkdir(parents=True, exist_ok=True)
    timestamp = (now or datetime.now()).strftime(_TIME_FORMAT)
    path = folder / f"{prefix}{timestamp}.db"
    copy_sqlite_database(database, path)
    return path


def _list_backups(database: Path, prefix: str) -> list[Path]:
    """Backups of one kind, oldest first by the time in their name."""
    time_length = len(datetime.min.strftime(_TIME_FORMAT))
    return sorted(
        backup_dir(database).glob(f"{prefix}*.db"),
        key=lambda path: path.stem[-time_length:],
    )


def _prune(database: Path, prefix: str, keep: int, protected: set[Path]) -> None:
    """Delete the oldest backups of one kind; failing to is not an error."""
    backups = _list_backups(database, prefix)
    removable = [path for path in backups if path not in protected]
    excess = removable[: max(len(backups) - keep, 0)]
    # A copy cut short by a crash or power loss. Only this server writes these
    # names, one at a time, so nothing is still working on them.
    leftovers = list(backup_dir(database).glob(f"{prefix}*{_PARTIAL_SUFFIX}"))
    for path in [*excess, *leftovers]:
        try:
            path.unlink(missing_ok=True)
        except OSError as error:
            logger.warning("Could not delete the old backup %s: %s", path, error)


def backup_if_due(database: Path, *, now: datetime | None = None) -> Path | None:
    """Take today's backup unless it exists, then drop the oldest ones."""
    now = now or datetime.now()
    today = backup_dir(database).glob(f"{DAILY_PREFIX}{now:%Y%m%d}_*.db")
    if not database.exists() or any(today):
        return None
    path = create_backup(database, DAILY_PREFIX, now=now)
    _prune(database, DAILY_PREFIX, settings.auto_backup_keep, {path})
    return path


def backup_before_update(
    database: Path, revision: str | None, *, now: datetime | None = None
) -> Path:
    """Copy the database as it is before its schema changes.

    An update that fails half way is retried on every start, and each retry
    copies what the failed one left behind. The oldest copy from the same
    revision is therefore kept whatever the limit: it is the untouched one.
    """
    prefix = f"{BEFORE_UPDATE_PREFIX}{revision or 'legacy'}_"
    path = create_backup(database, prefix, now=now)
    untouched = _list_backups(database, prefix)[0]
    _prune(database, BEFORE_UPDATE_PREFIX, BEFORE_UPDATE_KEEP, {path, untouched})
    return path


async def daily_backup_loop() -> None:
    """Keep one backup per day for as long as the server runs."""
    database = database_file(settings.database_url)
    if database is None or not settings.auto_backup_enabled:
        logger.info("Automatic database backups are off")
        return
    while True:
        try:
            path = await asyncio.to_thread(backup_if_due, database)
            if path is not None:
                logger.info("Daily database backup written to %s", path)
        except Exception:
            # Tried again at the next check; the server itself is fine.
            logger.exception("The daily database backup failed")
        await asyncio.sleep(CHECK_INTERVAL_SECONDS)
