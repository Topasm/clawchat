import type { QueryClient, QueryKey } from '@tanstack/react-query';
import type { EventResponse } from '../../types/api';
import { queryKeys } from './queryKeys';

// Events are cached per calendar range and per event, all under
// `queryKeys.events`, so one change has to reach each copy.
type CachedEvents = EventResponse[] | EventResponse;
export type EventCacheSnapshot = [QueryKey, CachedEvents | undefined][];

export function snapshotEvents(queryClient: QueryClient): EventCacheSnapshot {
  return queryClient.getQueriesData<CachedEvents>({ queryKey: queryKeys.events });
}

export function restoreEvents(queryClient: QueryClient, snapshot: EventCacheSnapshot): void {
  for (const [key, data] of snapshot) queryClient.setQueryData(key, data);
}

/** Apply an edit to every cached copy of an event, repeats included. */
export function patchCachedEvent(
  queryClient: QueryClient,
  id: string,
  updates: Partial<EventResponse>,
): void {
  const patch = (event: EventResponse) => (event.id === id ? { ...event, ...updates } : event);
  queryClient.setQueriesData<CachedEvents>({ queryKey: queryKeys.events }, (old) =>
    Array.isArray(old) ? old.map(patch) : old && patch(old),
  );
}

/** Take an event out of every cached range. */
export function removeCachedEvent(queryClient: QueryClient, id: string): void {
  queryClient.setQueriesData<CachedEvents>({ queryKey: queryKeys.events }, (old) =>
    Array.isArray(old) ? old.filter((event) => event.id !== id) : old,
  );
}

/** Events from every range loaded so far: what to show when the server can't be asked. */
export function cachedEvents(queryClient: QueryClient): EventResponse[] {
  const byOccurrence = new Map<string, EventResponse>();
  for (const [, data] of snapshotEvents(queryClient)) {
    if (!Array.isArray(data)) continue;
    for (const event of data) byOccurrence.set(`${event.id}|${event.start_time}`, event);
  }
  return [...byOccurrence.values()];
}
