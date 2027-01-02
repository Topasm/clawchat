import { useQuery } from '@tanstack/react-query';
import apiClient from '../../services/apiClient';
import { SearchResponseSchema } from '../../types/schemas';
import { queryKeys } from './queryKeys';

/** The most the server returns in one page; more hits than this are not useful to scroll. */
const SEARCH_LIMIT = 100;

/** Ask the server, best match first. An empty query asks nothing. */
export function useSearchQuery(query: string, types: string, enabled: boolean) {
  return useQuery({
    queryKey: queryKeys.search(query, types),
    queryFn: async ({ signal }) => {
      const params = { q: query, types, limit: SEARCH_LIMIT };
      const response = await apiClient.get('/search', { params, signal });
      return SearchResponseSchema.parse(response.data).items;
    },
    enabled: enabled && query !== '',
    // Tasks and events change under a search, so a repeated one asks again.
    staleTime: 0,
    gcTime: 60_000,
    retry: false,
  });
}
