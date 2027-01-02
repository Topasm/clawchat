import apiClient from './apiClient';

/**
 * Every row of a paginated list endpoint. The first page says how many rows
 * there are; the rest are fetched together. A row that shifts onto the next
 * page while the pages load is kept once, by `keyOf`.
 */
export async function fetchAllPages(
  path: string,
  params: Record<string, unknown> & { limit: number },
  keyOf: (item: unknown) => string,
): Promise<unknown[]> {
  const first = await apiClient.get(path, { params });
  const rows: unknown[] = [...(first.data?.items ?? first.data ?? [])];
  const pageCount = Math.ceil((first.data?.total ?? 0) / params.limit);
  if (pageCount <= 1) return rows;

  const rest = await Promise.all(
    Array.from({ length: pageCount - 1 }, (_, index) =>
      apiClient.get(path, { params: { ...params, page: index + 2 } }),
    ),
  );
  for (const page of rest) rows.push(...(page.data?.items ?? []));
  return [...new Map(rows.map((row) => [keyOf(row), row])).values()];
}

const TODO_PAGE = 1000;
const EVENT_PAGE = 200;
const CONVERSATION_PAGE = 100;
const CONVERSATIONS_AT_ONCE = 5;

export function fetchAllTodos(): Promise<unknown[]> {
  return fetchAllPages('/todos', { limit: TODO_PAGE }, (row) => (row as { id: string }).id);
}

/**
 * Events starting between two moments, with every repeat of a recurring event
 * in between; without a range, the stored events alone. Repeats share their
 * series' id, so a row is known by id and start.
 */
export function fetchEvents(range?: { from: Date; to: Date }): Promise<unknown[]> {
  return fetchAllPages(
    '/events',
    {
      limit: EVENT_PAGE,
      ...(range && {
        start_after: range.from.toISOString(),
        start_before: range.to.toISOString(),
      }),
    },
    (row) => {
      const event = row as { id: string; start_time: string };
      return `${event.id}|${event.start_time}`;
    },
  );
}

/** Every conversation that has not been deleted, each with all of its messages. */
export async function fetchAllConversations(): Promise<unknown[]> {
  const list = (await fetchAllPages(
    '/chat/conversations',
    { limit: CONVERSATION_PAGE },
    (row) => (row as { id: string }).id,
  )) as { id: string }[];
  const full: unknown[] = [];
  for (let start = 0; start < list.length; start += CONVERSATIONS_AT_ONCE) {
    const details = await Promise.all(
      list.slice(start, start + CONVERSATIONS_AT_ONCE).map(async (conversation) => {
        const { data } = await apiClient.get(`/chat/conversations/${conversation.id}`);
        return { ...conversation, messages: data.messages };
      }),
    );
    full.push(...details);
  }
  return full;
}
