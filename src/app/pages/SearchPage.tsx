import { useState, useMemo, useCallback, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { useQueryClient } from '@tanstack/react-query';
import { useAuthStore } from '../stores/useAuthStore';
import { useSearchQuery, useTodosQuery, useToggleTodoComplete } from '../hooks/queries';
import { cachedEvents } from '../hooks/queries/eventCache';
import TaskCard from '../components/shared/TaskCard';
import EmptyState from '../components/shared/EmptyState';
import { MagnifyingGlassIcon } from '../components/shared/Icons';
import type { TodoResponse } from '../types/api';
import { formatDate } from '../utils/formatters';
import { translateUi } from '../i18n';
type ResultType = 'all' | 'tasks' | 'events';
interface EventResult {
  id: string;
  title: string;
  startTime?: string | null;
  /** Its description and place, when it has any. */
  detail?: string;
}
interface SearchResults {
  tasks: TodoResponse[];
  events: EventResult[];
}
const SEARCH_TYPES: Record<ResultType, string> = {
  all: 'todos,events',
  tasks: 'todos',
  events: 'events',
};
export default function SearchPage() {
  const navigate = useNavigate();
  const serverUrl = useAuthStore((s) => s.serverUrl);
  const { data: todos = [] } = useTodosQuery();
  const queryClient = useQueryClient();
  const toggleMutation = useToggleTodoComplete();
  const [query, setQuery] = useState('');
  const [filter, setFilter] = useState<ResultType>('all');
  const q = query.toLowerCase().trim();
  // What the server is asked for: the query once typing pauses.
  const [settledQuery, setSettledQuery] = useState('');
  useEffect(() => {
    const timer = setTimeout(() => setSettledQuery(q), 300);
    return () => clearTimeout(timer);
  }, [q]);
  const search = useSearchQuery(settledQuery, SEARCH_TYPES[filter], Boolean(serverUrl));
  const searching = Boolean(serverUrl) && (settledQuery !== q || search.isLoading);
  const serverResults = useMemo<SearchResults | null>(() => {
    if (!serverUrl || !search.data) return null;
    const tasksById = new Map(todos.map((todo) => [todo.id, todo]));
    return {
      tasks: search.data.flatMap((hit) => {
        const task = hit.type === 'todo' ? tasksById.get(hit.id) : undefined;
        return task ? [task] : [];
      }),
      events: search.data
        .filter((hit) => hit.type === 'event')
        .map((hit) => ({
          id: hit.id,
          title: hit.title ?? '',
          startTime: hit.start_time,
          detail: hit.preview === hit.title ? undefined : hit.preview,
        })),
    };
  }, [serverUrl, search.data, todos]);
  // Client-side search (used in demo mode or as fallback)
  const clientResults = useMemo<SearchResults>(() => {
    if (!q) return { tasks: [], events: [] };
    const tasks =
      filter === 'all' || filter === 'tasks'
        ? todos.filter(
            (t) =>
              t.title.toLowerCase().includes(q) ||
              t.description?.toLowerCase().includes(q) ||
              t.tags?.some((tag) => tag.toLowerCase().includes(q)),
          )
        : [];
    const evts =
      filter === 'all' || filter === 'events'
        ? cachedEvents(queryClient).filter(
            (e) =>
              e.title.toLowerCase().includes(q) ||
              e.description?.toLowerCase().includes(q) ||
              e.location?.toLowerCase().includes(q),
          )
        : [];
    return {
      tasks,
      events: evts.map((e) => ({ id: e.id, title: e.title, startTime: e.start_time })),
    };
  }, [q, filter, todos, queryClient]);
  // Use server results when available, otherwise fall back to client-side
  const results = serverResults ?? clientResults;
  const totalCount = results.tasks.length + results.events.length;
  const handleToggle = useCallback(
    (id: string) => {
      const todo = todos.find((t) => t.id === id);
      if (todo) toggleMutation.mutate({ id, currentStatus: todo.status });
    },
    [todos, toggleMutation],
  );
  const filters: {
    value: ResultType;
    label: string;
  }[] = [
    { value: 'all', label: translateUi('All') },
    { value: 'tasks', label: translateUi('Tasks') },
    { value: 'events', label: translateUi('Events') },
  ];
  return (
    <div>
      <div className="cc-page-header">
        <div className="cc-page-header__title">{translateUi('Search')}</div>
        <div className="cc-page-header__subtitle">
          {translateUi('\n          Find across all modules\n        ')}
        </div>
      </div>

      <input
        className="cc-search__input"
        type="text"
        placeholder={translateUi('Search tasks and events...')}
        value={query}
        onChange={(e) => setQuery(e.target.value)}
        autoFocus
      />

      <div className="cc-search__filters">
        {filters.map((f) => (
          <button
            key={f.value}
            className={`cc-search__filter-btn${filter === f.value ? ' cc-search__filter-btn--active' : ''}`}
            onClick={() => setFilter(f.value)}
          >
            {f.label}
          </button>
        ))}
      </div>

      {!q ? (
        <EmptyState
          icon={<MagnifyingGlassIcon size={20} />}
          message={translateUi('Type to search across tasks and events')}
        />
      ) : searching ? (
        <div className="cc-empty__message" style={{ padding: 40, textAlign: 'center' }}>
          {translateUi('Searching...')}
        </div>
      ) : totalCount === 0 ? (
        <EmptyState
          icon={<MagnifyingGlassIcon size={20} />}
          message={translateUi('No results for "{{query}}"', { query })}
        />
      ) : (
        <div className="cc-search__results">
          <div className="cc-search__result-count">
            {totalCount}
            {translateUi(' result')}
            {totalCount !== 1 ? 's' : ''}
          </div>

          {results.tasks.length > 0 && (
            <div className="cc-search__section">
              <div className="cc-search__section-title">
                {translateUi('Tasks (')}
                {results.tasks.length})
              </div>
              {results.tasks.map((task) => (
                <TaskCard
                  key={task.id}
                  task={task}
                  onToggle={() => handleToggle(task.id)}
                  onClick={() => navigate(`/tasks/${task.id}`)}
                />
              ))}
            </div>
          )}

          {results.events.length > 0 && (
            <div className="cc-search__section">
              <div className="cc-search__section-title">
                {translateUi('Events (')}
                {results.events.length})
              </div>
              {results.events.map((event) => (
                <div
                  key={`${event.id}|${event.startTime ?? ''}`}
                  className="cc-card cc-card--event"
                  onClick={() => navigate(`/events/${event.id}`)}
                >
                  <div className="cc-card__accent-bar" style={{ background: 'var(--cc-error)' }} />
                  <div className="cc-card__body">
                    <div className="cc-card__title">{event.title}</div>
                    <div className="cc-card__time">
                      {[event.startTime && formatDate(event.startTime), event.detail]
                        .filter(Boolean)
                        .join(' · ')}
                    </div>
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
