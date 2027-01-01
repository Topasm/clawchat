import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { useAuthStore } from '../../../stores/useAuthStore';
import type { EventResponse } from '../../../types/api';
import { cachedEvents, removeCachedEvent, restoreEvents, snapshotEvents } from '../eventCache';
import { queryKeys } from '../queryKeys';
import { useEventsInRangeQuery, useTodosQuery, useUpdateEvent } from '../useModuleQueries';

const api = vi.hoisted(() => ({ get: vi.fn(), patch: vi.fn() }));
vi.mock('../../../services/apiClient', () => ({ default: api }));

const stamp = '2026-01-01T00:00:00Z';
const event = (id: string, start_time: string, extra = {}) =>
  ({ id, title: id, start_time, created_at: stamp, updated_at: stamp, ...extra }) as EventResponse;

/** Serves `rows` the way the list endpoints do. */
function servePages(rows: unknown[]) {
  api.get.mockImplementation((_url, { params }) => {
    const page = params.page ?? 1;
    const items = rows.slice((page - 1) * params.limit, page * params.limit);
    return Promise.resolve({ data: { items, total: rows.length, page, limit: params.limit } });
  });
}

function harness() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={client}>{children}</QueryClientProvider>
  );
  return { client, wrapper };
}

describe('event and task lists', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useAuthStore.setState({ serverUrl: 'http://localhost:8000' });
  });

  it('asks for the range shown and reads every page, keeping repeats apart', async () => {
    const rows = Array.from({ length: 450 }, (_, i) =>
      event('series', new Date(Date.UTC(2027, 0, 1, 0, i)).toISOString(), { is_occurrence: i > 0 }),
    );
    servePages(rows);
    const from = new Date('2027-01-01T00:00:00Z');
    const to = new Date('2027-01-31T23:59:59Z');
    const { result } = renderHook(() => useEventsInRangeQuery(from, to), harness());

    await waitFor(() => expect(result.current.data).toHaveLength(450));
    expect(api.get).toHaveBeenCalledTimes(3);
    expect(api.get).toHaveBeenCalledWith('/events', {
      params: { limit: 200, start_after: from.toISOString(), start_before: to.toISOString() },
    });
  });

  it('loads tasks past the first thousand', async () => {
    servePages(
      Array.from({ length: 1001 }, (_, i) => ({
        id: `t${i}`,
        title: `t${i}`,
        status: 'pending',
        created_at: stamp,
        updated_at: stamp,
      })),
    );
    const { result } = renderHook(() => useTodosQuery(), harness());

    await waitFor(() => expect(result.current.data).toHaveLength(1001));
  });

  it('edits every cached copy of an event and puts them back when the server refuses', async () => {
    const { client, wrapper } = harness();
    const range = queryKeys.eventRange('a', 'b');
    client.setQueryData(range, [event('e1', stamp), event('e2', stamp)]);
    client.setQueryData(queryKeys.event('e1'), event('e1', stamp));
    let refuse = (_error: Error) => {};
    api.patch.mockReturnValue(new Promise((_, reject) => (refuse = reject)));
    const { result } = renderHook(() => useUpdateEvent(), { wrapper });

    act(() => result.current.mutate({ id: 'e1', data: { title: 'New' } }));
    await waitFor(() =>
      expect(client.getQueryData<EventResponse>(queryKeys.event('e1'))?.title).toBe('New'),
    );
    expect(client.getQueryData<EventResponse[]>(range)?.map((e) => e.title)).toEqual(['New', 'e2']);

    act(() => refuse(new Error('no')));
    await waitFor(() => expect(client.getQueryData<EventResponse[]>(range)?.[0].title).toBe('e1'));
    expect(client.getQueryData<EventResponse>(queryKeys.event('e1'))?.title).toBe('e1');
  });

  it('removes a series from every range and can restore it', () => {
    const { client } = harness();
    client.setQueryData(queryKeys.eventRange('a', 'b'), [event('e1', stamp)]);
    client.setQueryData(queryKeys.eventRange('b', 'c'), [event('e1', stamp), event('e2', stamp)]);
    const before = snapshotEvents(client);

    removeCachedEvent(client, 'e1');
    expect(cachedEvents(client).map((e) => e.id)).toEqual(['e2']);

    restoreEvents(client, before);
    expect(cachedEvents(client).map((e) => e.id)).toEqual(['e1', 'e2']);
  });
});
