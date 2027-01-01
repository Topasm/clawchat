"""Automatic database backups: when they are taken and which ones stay."""

import asyncio
import os
import sqlite3
import subprocess
import sys
from datetime import datetime, timedelta
from pathlib import Path

import pytest

from services import database_backup

_SERVER_ROOT = Path(__file__).resolve().parents[1]
_DAY = datetime(2027, 1, 1, 9, 0)


@pytest.fixture
def database(tmp_path: Path) -> Path:
    path = tmp_path / "clawchat.db"
    _write(path, "original")
    return path


def _write(path: Path, body: str) -> None:
    connection = sqlite3.connect(path)
    with connection:
        connection.execute("CREATE TABLE IF NOT EXISTS notes (body TEXT)")
        connection.execute("DELETE FROM notes")
        connection.execute("INSERT INTO notes VALUES (?)", (body,))
    connection.close()


def _read(path: Path) -> str:
    connection = sqlite3.connect(path)
    try:
        return connection.execute("SELECT body FROM notes").fetchone()[0]
    finally:
        connection.close()


def _names(database: Path) -> list[str]:
    return sorted(path.name for path in database_backup.backup_dir(database).iterdir())


def test_one_daily_backup_per_calendar_day(database: Path):
    assert database_backup.backup_if_due(database, now=_DAY) is not None
    assert database_backup.backup_if_due(database, now=_DAY.replace(hour=23)) is None
    # The next day counts even when fewer than 24 hours have passed.
    early = _DAY + timedelta(hours=16)
    assert database_backup.backup_if_due(database, now=early) is not None
    assert len(_names(database)) == 2


def test_daily_retention_spares_every_other_backup(database: Path, monkeypatch):
    monkeypatch.setattr(database_backup.settings, "auto_backup_keep", 2)
    manual = database_backup.create_backup(
        database, database_backup.MANUAL_PREFIX, now=_DAY - timedelta(days=90)
    )
    update = database_backup.backup_before_update(
        database, "abc", now=_DAY - timedelta(days=90)
    )
    interrupted = manual.with_name("clawchat_daily_20261231_090000.db.partial")
    interrupted.touch()

    for day in range(4):
        database_backup.backup_if_due(database, now=_DAY + timedelta(days=day))

    assert _names(database) == sorted([
        manual.name,
        update.name,
        "clawchat_daily_20270103_090000.db",
        "clawchat_daily_20270104_090000.db",
    ])


def test_retried_update_keeps_the_untouched_copy(database: Path):
    older = database_backup.backup_before_update(
        database, "zzz", now=_DAY - timedelta(days=30)
    )
    first = database_backup.backup_before_update(database, "abc", now=_DAY)
    _write(database, "half migrated")
    for minute in range(1, 6):
        latest = database_backup.backup_before_update(
            database, "abc", now=_DAY + timedelta(minutes=minute)
        )

    assert _read(first) == "original"
    assert latest.exists()
    assert not older.exists()
    assert len(_names(database)) == database_backup.BEFORE_UPDATE_KEEP


@pytest.mark.skipif(os.name != "posix", reason="POSIX file modes")
def test_backup_is_no_more_readable_than_the_database(database: Path):
    database.chmod(0o600)
    path = database_backup.backup_if_due(database, now=_DAY)
    assert path.stat().st_mode & 0o777 == 0o600


async def test_loop_survives_a_failed_backup(database: Path, monkeypatch):
    monkeypatch.setattr(
        database_backup.settings, "database_url", f"sqlite+aiosqlite:///{database}"
    )
    monkeypatch.setattr(database_backup, "CHECK_INTERVAL_SECONDS", 0)
    retried = asyncio.Event()
    loop = asyncio.get_running_loop()
    calls = []

    def flaky(_database):
        calls.append(1)
        if len(calls) == 1:
            raise OSError("disk full")
        loop.call_soon_threadsafe(retried.set)

    monkeypatch.setattr(database_backup, "backup_if_due", flaky)
    task = asyncio.create_task(database_backup.daily_backup_loop())
    await asyncio.wait_for(retried.wait(), timeout=5)
    task.cancel()
    with pytest.raises(asyncio.CancelledError):
        await task


def _run(database: Path, *args: str, **env: str) -> subprocess.CompletedProcess:
    return subprocess.run(
        [sys.executable, *args],
        cwd=_SERVER_ROOT,
        env={
            **os.environ,
            "DATABASE_URL": f"sqlite+aiosqlite:///{database}",
            "UPLOAD_DIR": str(database.parent / "uploads"),
            **env,
        },
        capture_output=True,
        text=True,
    )


def _init_db(database: Path, **env: str) -> subprocess.CompletedProcess:
    script = "import asyncio; from database import init_db; asyncio.run(init_db())"
    return _run(database, "-c", script, **env)


def _revision(path: Path) -> str:
    connection = sqlite3.connect(path)
    try:
        return connection.execute("SELECT version_num FROM alembic_version").fetchone()[0]
    finally:
        connection.close()


def test_startup_backs_up_only_when_the_schema_will_change(tmp_path: Path):
    database = tmp_path / "clawchat.db"
    folder = database_backup.backup_dir(database)

    created = _init_db(database)
    assert created.returncode == 0, created.stderr
    unchanged = _init_db(database)
    assert unchanged.returncode == 0, unchanged.stderr
    assert not folder.exists()

    head = _revision(database)
    downgraded = _run(database, "-m", "alembic", "downgrade", "-1")
    assert downgraded.returncode == 0, downgraded.stderr
    previous = _revision(database)
    assert previous != head

    # A file where the folder belongs: the copy fails, so the update must not run.
    folder.touch()
    refused = _init_db(database)
    assert refused.returncode != 0
    assert "Could not back up the database before updating it" in refused.stderr
    assert _revision(database) == previous
    folder.unlink()

    updated = _init_db(database)
    assert updated.returncode == 0, updated.stderr
    assert _revision(database) == head
    (backup,) = folder.iterdir()
    assert backup.name.startswith(f"clawchat_before_update_{previous}_")
    assert _revision(backup) == previous
