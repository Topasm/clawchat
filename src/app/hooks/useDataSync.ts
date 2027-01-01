import { useCallback } from 'react';
import { useTodosQuery, useConversationsQuery, useProjectsQuery } from './queries';
import { queryKeys } from './queries/queryKeys';
import { queryClient } from '../config/queryClient';
import { useSettingsStore } from '../stores/useSettingsStore';
import { useAuthStore } from '../stores/useAuthStore';

/**
 * Central data-sync hook.
 * Activates React Query hooks that fetch + validate data.
 * Queries are disabled when serverUrl is not set.
 */
function useDataSync() {
  const serverUrl = useAuthStore((s) => s.serverUrl);
  const todosQ = useTodosQuery();
  const convsQ = useConversationsQuery();
  const projsQ = useProjectsQuery();

  const syncing = todosQ.isLoading || convsQ.isLoading || projsQ.isLoading;

  const refresh = useCallback(() => {
    if (!serverUrl) return;
    todosQ.refetch();
    void queryClient.invalidateQueries({ queryKey: queryKeys.events });
    convsQ.refetch();
    projsQ.refetch();
    useSettingsStore.getState().fetchSettings();
  }, [serverUrl, todosQ, convsQ, projsQ]);

  return { syncing, refresh };
}

export default useDataSync;
