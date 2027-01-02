import re
import unicodedata
from dataclasses import dataclass
from datetime import datetime

from sqlalchemy import text
from sqlalchemy.ext.asyncio import AsyncSession

from schemas.search import SearchHit

ALL_TYPES = ["messages", "todos", "events"]

# Word-start hits carry their bm25 score, which is always negative; the looser
# matches rank after all of them.
_INSIDE_WORD_RANK = 1.0
_WITHOUT_PARTICLE_RANK = 2.0

_HANGUL_WORD_START = re.compile(r"[가-힣]{2}")

# A Korean particle closing a word. The stem keeps at least two characters, so
# 회의 or 휴가 is not cut down to one syllable, and matches as little as it can,
# so the longest particle wins (연구실에서는, not 연구실에서 + 는).
_PARTICLE = re.compile(
    r"(?P<stem>\w{2,}?)"
    r"(?:"
    r"(?:에게서|한테서|에서|에게|께서|한테|으로|까지|부터|처럼|보다|하고|이랑|랑|에|께|로|과|와|만)"
    r"(?:는|도|만|의)?"
    r"|이나|마다|밖에|은|는|이|가|을|를|의|도"
    r")"
)


@dataclass(frozen=True)
class _Source:
    """Where one kind of hit is read from."""

    kind: str
    table: str
    columns: tuple[str, ...]
    #: Source-table expressions for the optional fields of a hit.
    conversation_id: str = "NULL"
    start_time: str = "NULL"


_SOURCES = {
    "messages": _Source(
        "message", "messages", ("content",), conversation_id="s.conversation_id"
    ),
    "todos": _Source("todo", "todos", ("title", "description")),
    "events": _Source(
        "event", "events", ("title", "description", "location"), start_time="s.start_time"
    ),
}


def _to_fts_expression(query: str) -> str:
    """Quote each token as a literal and match it as the start of a word.

    Korean attaches particles to the word, and the index splits on spaces
    only, so an exact match for "교수님" misses "교수님과". The ``*`` after the
    closing quote is FTS5's prefix operator; one typed by the user stays inside
    the quotes as a literal.

    A double quote inside a token has to be doubled: leaving it raw closed the
    quoted string early and made SQLite reject the whole expression, so any
    search containing a quote character failed outright.
    """
    tokens = [token.replace('"', '""') for token in query.split() if token]
    return " ".join(f'"{token}"*' for token in tokens)


def _without_particle(word: str) -> str | None:
    """The word with its closing particle taken off, or None if it has none."""
    match = _PARTICLE.fullmatch(word)
    return match["stem"] if match else None


def _can_match_inside(word: str) -> bool:
    """Whether the word is looked for in the middle of other words as well.

    Only for Korean, which joins nouns without a space. A single syllable turns
    up in unrelated words, and a leading digit would find 11월 for 1월.
    """
    return _HANGUL_WORD_START.match(word) is not None


def _loose_words(query: str) -> list[list[str]]:
    """For each word, the forms to look for: as typed, then without its particle.

    Empty when looking inside words or dropping a particle adds nothing.
    """
    stripped = (re.sub(r"^\W+|\W+$", "", token) for token in query.split())
    words = []
    for word in filter(None, stripped):
        stem = _without_particle(word)
        words.append([word, stem] if stem else [word])
    if any(len(forms) > 1 or _can_match_inside(forms[0]) for forms in words):
        return words
    return []


async def _word_start_rows(db: AsyncSession, source: _Source, fts_query: str):
    fts = f"{source.table}_fts"
    columns = ", ".join(f"s.{column}" for column in source.columns)
    return (await db.execute(
        text(f"""
            SELECT s.id, {columns}, s.created_at, bm25({fts}) AS rank,
                   {source.conversation_id} AS conversation_id,
                   {source.start_time} AS start_time
            FROM {fts} f
            JOIN {source.table} s ON s.id = f.id
            WHERE {fts} MATCH :q
            ORDER BY rank
        """),
        {"q": fts_query},
    )).fetchall()


async def _loose_rows(db: AsyncSession, source: _Source, words: list[list[str]]):
    """Rows holding every word at a word start, inside a word or as its stem.

    The index only knows word starts, so this reads the whole table. That is
    fine for one person's data, and only Korean queries come here.
    """
    fts = f"{source.table}_fts"
    params: dict[str, object] = {
        "inside_rank": _INSIDE_WORD_RANK,
        "stem_rank": _WITHOUT_PARTICLE_RANK,
    }

    def holds(form: str) -> str:
        name = f"w{len(params)}"
        params[name] = _to_fts_expression(form)
        found = [f"s.id IN (SELECT id FROM {fts} WHERE {fts} MATCH :{name})"]
        if _can_match_inside(form):
            params[f"{name}_text"] = form
            found += [f"instr(s.{column}, :{name}_text) > 0" for column in source.columns]
        return f"({' OR '.join(found)})"

    as_typed = []
    in_any_form = []
    for forms in words:
        conditions = [holds(form) for form in forms]
        as_typed.append(conditions[0])
        in_any_form.append(f"({' OR '.join(conditions)})")

    columns = ", ".join(f"s.{column}" for column in source.columns)
    return (await db.execute(
        text(f"""
            SELECT s.id, {columns}, s.created_at,
                   CASE WHEN {" AND ".join(as_typed)}
                        THEN :inside_rank ELSE :stem_rank END AS rank,
                   {source.conversation_id} AS conversation_id,
                   {source.start_time} AS start_time
            FROM {source.table} s
            WHERE {" AND ".join(in_any_form)}
            ORDER BY rank, s.created_at DESC
        """),
        params,
    )).fetchall()


def _to_hit(source: _Source, row) -> SearchHit:
    title = None if source.kind == "message" else row.title
    details = [getattr(row, column) for column in source.columns if column != "title"]
    preview = " | ".join(part for part in details if part)[:200] or title or ""
    return SearchHit(
        type=source.kind,
        id=row.id,
        title=title,
        preview=preview,
        rank=row.rank,
        created_at=_parse_dt(row.created_at),
        conversation_id=row.conversation_id,
        start_time=_parse_dt(row.start_time) if row.start_time else None,
    )


async def search(
    db: AsyncSession,
    query: str,
    types: list[str] | None = None,
    page: int = 1,
    limit: int = 20,
) -> tuple[list[SearchHit], int]:
    """Full-text search across messages, todos, and events.

    Words that start with the query come first, then Korean text holding it in
    the middle of a word (회의 in 연구실회의), then text that matches once the
    particle is dropped (교수님 for 교수님과).
    """
    # Some input methods and macOS file names send Hangul as separate letters.
    query = unicodedata.normalize("NFC", query)
    fts_query = _to_fts_expression(query)
    if not fts_query:
        return [], 0
    loose_words = _loose_words(query)

    hits: list[SearchHit] = []
    enabled = types or ALL_TYPES
    for name, source in _SOURCES.items():
        if name not in enabled:
            continue
        rows = list(await _word_start_rows(db, source, fts_query))
        if loose_words:
            found = {row.id for row in rows}
            rows += [
                row for row in await _loose_rows(db, source, loose_words)
                if row.id not in found
            ]
        hits += [_to_hit(source, row) for row in rows]

    # Lower is more relevant, across all types.
    hits.sort(key=lambda h: h.rank)
    total = len(hits)

    # Paginate
    start = (page - 1) * limit
    return hits[start : start + limit], total


def _parse_dt(val) -> datetime:
    """Parse a datetime value that may come back as string from raw SQL."""
    if isinstance(val, datetime):
        return val
    if isinstance(val, str):
        return datetime.fromisoformat(val)
    return datetime.min
