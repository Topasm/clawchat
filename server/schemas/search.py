
from pydantic import BaseModel
from schemas._utc import UtcDatetime


class SearchHit(BaseModel):
    type: str  # "message" | "todo" | "event"
    id: str
    title: str | None = None
    preview: str
    rank: float
    created_at: UtcDatetime
    # For a message hit, the conversation to open it in.
    conversation_id: str | None = None
    # For an event hit, when it starts (the first time, for a repeating one).
    start_time: UtcDatetime | None = None
