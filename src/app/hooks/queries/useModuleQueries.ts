import { keepPreviousData, useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { z } from 'zod';
import apiClient from '../../services/apiClient';
import { fetchAllTodos, fetchEvents } from '../../services/fetchAllPages';
import { isOfflineQueuedResponse } from '../../services/offlineQueuedResponse';
import { useWorkspaceStore } from '../../stores/useWorkspaceStore';
import { useAuthStore } from '../../stores/useAuthStore';
import { useToastStore } from '../../stores/useToastStore';
import {
  TodoResponseSchema,
  EventResponseSchema,
  AttachmentResponseSchema,
  TaskBatchPlacementResponseSchema,
  InboxTriagePreviewResponseSchema,
  TaskPlacementResponseSchema,
} from '../../types/schemas';
import type {
  TodoResponse,
  TodoCreate,
  TodoUpdate,
  EventResponse,
  EventCreate,
  EventUpdate,
  TaskStatus,
  BulkTodoUpdate,
  TaskBatchPlacementRequest,
  TaskBatchPlacementResponse,
  TaskGroupedPlacementRequest,
  InboxTriagePreviewRequest,
  InboxTriagePreviewResponse,
  TaskPlacementRequest,
  TaskPlacementResponse,
  ProjectResponse,
} from '../../types/api';
import { queryKeys } from './queryKeys';
import {
  cachedEvents,
  patchCachedEvent,
  removeCachedEvent,
  restoreEvents,
  snapshotEvents,
} from './eventCache';
import { getTaskStatusLabel } from '../../utils/taskStatus';
import { invalidateTaskDerivedQueries } from './invalidateTaskDerivedQueries';
import { translateUi } from '../../i18n';
import { activeWorkspaceName } from '../../utils/workspaceLocation';
import { deferredDeleteQueue } from '../../services/deferredDeleteQueue';
import { getOfflineQueueScope } from '../../services/offlineQueue';

function timestampTodoUpdate(data: TodoUpdate): TodoUpdate {
  return {
    ...data,
    client_updated_at: data.client_updated_at ?? new Date().toISOString(),
  };
}
// ---------------------------------------------------------------------------
// Query hooks — fetch + validate, data lives in TanStack Query cache
// ---------------------------------------------------------------------------
/**
 * Pass a stable `select` to subscribe to something derived from the list (a
 * count, one task); the component then re-renders only when that changes.
 */
export function useTodosQuery<TData = TodoResponse[]>(
  enabled = true,
  select?: (todos: TodoResponse[]) => TData,
) {
  const serverUrl = useAuthStore((s) => s.serverUrl);
  return useQuery({
    queryKey: queryKeys.todos,
    queryFn: async () => z.array(TodoResponseSchema).parse(await fetchAllTodos()),
    enabled: !!serverUrl && enabled,
    select,
  });
}
/** Everything on the calendar between two moments, repeats of recurring events included. */
export function useEventsInRangeQuery(from: Date, to: Date) {
  const serverUrl = useAuthStore((s) => s.serverUrl);
  return useQuery({
    queryKey: queryKeys.eventRange(from.toISOString(), to.toISOString()),
    queryFn: async () => z.array(EventResponseSchema).parse(await fetchEvents({ from, to })),
    enabled: !!serverUrl,
    // The next month overlaps this one's grid; keep it drawn while loading.
    placeholderData: keepPreviousData,
  });
}
/** One stored event. For a recurring event this is the series, as it first starts. */
export function useEventQuery(id: string | undefined) {
  const serverUrl = useAuthStore((s) => s.serverUrl);
  const queryClient = useQueryClient();
  return useQuery({
    queryKey: queryKeys.event(id ?? ''),
    queryFn: async () => EventResponseSchema.parse((await apiClient.get(`/events/${id}`)).data),
    enabled: !!serverUrl && !!id,
    placeholderData: () =>
      cachedEvents(queryClient).find((event) => event.id === id && !event.is_occurrence),
  });
}
// ---------------------------------------------------------------------------
// Mutation hooks — optimistic updates in query cache
// ---------------------------------------------------------------------------
// Results of creates that were queued offline instead of reaching the server.
const queuedCreateResults = new WeakSet<object>();
function currentWorkspaceName(): string {
  return activeWorkspaceName(useWorkspaceStore.getState());
}
export function useCreateTodo() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (data: TodoCreate) => {
      const payload = {
        ...data,
        idempotency_key: data.idempotency_key ?? crypto.randomUUID(),
      };
      const response = await apiClient.post('/todos', payload, { queueOfflineMutation: true });
      if (isOfflineQueuedResponse(response)) {
        const placeholder = {} as TodoResponse;
        queuedCreateResults.add(placeholder);
        return placeholder;
      }
      return response.data as TodoResponse;
    },
    onMutate: async (newTodo) => {
      await queryClient.cancelQueries({ queryKey: queryKeys.todos });
      const previous = queryClient.getQueryData<TodoResponse[]>(queryKeys.todos);
      // Optimistic insert with temporary ID
      const optimistic: TodoResponse = {
        id: `temp-${Date.now()}`,
        title: newTodo.title,
        status: newTodo.status ?? 'pending',
        due_date: newTodo.due_date,
        tags: newTodo.tags ?? [],
        parent_id: newTodo.parent_id ?? null,
        project_id: newTodo.project_id ?? null,
        description: newTodo.description,
        source: newTodo.source,
        inbox_state: newTodo.inbox_state,
        sort_order: 0,
        created_at: new Date().toISOString(),
        updated_at: new Date().toISOString(),
      };
      queryClient.setQueryData<TodoResponse[]>(queryKeys.todos, (old) => [
        optimistic,
        ...(old ?? []),
      ]);
      return { previous };
    },
    onError: (_err, _newTodo, context) => {
      if (context?.previous) {
        queryClient.setQueryData(queryKeys.todos, context.previous);
      }
      useToastStore.getState().addToast('error', translateUi('Failed to create task'));
    },
    onSuccess: (created, variables) => {
      // A capture says what the Inbox did with it (useInboxCapture); a
      // second "Task created" here would be the same news twice.
      if (variables.inbox_state === 'classifying') return;
      if (queuedCreateResults.has(created)) {
        // Say where the task is: only here until the workspace is reachable.
        useToastStore.getState().addToast(
          'info',
          translateUi(
            'Saved on this device. It will sync to {{workspace}} when you are back online.',
            {
              workspace: currentWorkspaceName(),
            },
          ),
        );
        return;
      }
      useToastStore.getState().addToast('success', translateUi('Task created'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.todos });
      queryClient.invalidateQueries({ queryKey: queryKeys.today });
      void invalidateTaskDerivedQueries(queryClient);
    },
  });
}
export function useUpdateTodo() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ id, data }: { id: string; data: TodoUpdate }) => {
      await apiClient.patch(`/todos/${id}`, timestampTodoUpdate(data), {
        queueOfflineMutation: true,
      });
    },
    onMutate: async ({ id, data }) => {
      await queryClient.cancelQueries({ queryKey: queryKeys.todos });
      const previous = queryClient.getQueryData<TodoResponse[]>(queryKeys.todos);
      queryClient.setQueryData<TodoResponse[]>(queryKeys.todos, (old) =>
        (old ?? []).map((t) =>
          t.id === id
            ? ({ ...t, ...data, updated_at: new Date().toISOString() } as TodoResponse)
            : t,
        ),
      );
      return { previous };
    },
    onError: (_err, _vars, context) => {
      if (context?.previous) {
        queryClient.setQueryData(queryKeys.todos, context.previous);
      }
      useToastStore
        .getState()
        .addToast('error', translateUi('Failed to update task on server, changes reverted'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.todos });
      queryClient.invalidateQueries({ queryKey: queryKeys.today });
      void invalidateTaskDerivedQueries(queryClient);
    },
  });
}
export function usePlaceTodo() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({
      id,
      placement,
    }: {
      id: string;
      placement: TaskPlacementRequest;
    }): Promise<TaskPlacementResponse> => {
      const response = await apiClient.post(`/todos/${id}/placement`, placement);
      return TaskPlacementResponseSchema.parse(response.data);
    },
    onMutate: async ({ id, placement }) => {
      await queryClient.cancelQueries({ queryKey: queryKeys.todos });
      const previous = queryClient.getQueryData<TodoResponse[]>(queryKeys.todos);
      const projects = queryClient.getQueryData<ProjectResponse[]>(queryKeys.projects);
      const effectiveParentId =
        placement.project_id && placement.parent_id === null
          ? (projects?.find((project) => project.id === placement.project_id)?.root_task_id ?? null)
          : placement.parent_id;
      const descendants = new Set<string>([id]);
      let changed = true;
      while (changed) {
        changed = false;
        (previous ?? []).forEach((todo) => {
          if (todo.parent_id && descendants.has(todo.parent_id) && !descendants.has(todo.id)) {
            descendants.add(todo.id);
            changed = true;
          }
        });
      }
      const moved = previous?.find((todo) => todo.id === id);
      const orderUpdates = new Map<string, number>();
      const inScope = (todo: TodoResponse, projectId: string | null, parentId: string | null) =>
        todo.source !== 'project_root' &&
        (todo.project_id ?? null) === projectId &&
        (todo.parent_id ?? null) === parentId;
      const byOrder = (left: TodoResponse, right: TodoResponse) =>
        (left.sort_order ?? 0) - (right.sort_order ?? 0) || left.id.localeCompare(right.id);
      const renumber = (items: TodoResponse[]) =>
        items.forEach((todo, index) => orderUpdates.set(todo.id, index * 10));
      if (moved && previous) {
        const oldScope = [moved.project_id ?? null, moved.parent_id ?? null] as const;
        const newScope = [placement.project_id, effectiveParentId ?? null] as const;
        const sameScope = oldScope[0] === newScope[0] && oldScope[1] === newScope[1];
        if (!sameScope) {
          renumber(
            previous
              .filter((todo) => todo.id !== id && inScope(todo, oldScope[0], oldScope[1]))
              .sort(byOrder),
          );
        }
        const target = previous
          .filter((todo) => todo.id !== id && inScope(todo, newScope[0], newScope[1]))
          .sort(byOrder);
        const beforeIndex = placement.before_id
          ? target.findIndex((todo) => todo.id === placement.before_id)
          : -1;
        target.splice(beforeIndex >= 0 ? beforeIndex : target.length, 0, moved);
        renumber(target);
      }
      queryClient.setQueryData<TodoResponse[]>(queryKeys.todos, (current) =>
        (current ?? []).map((todo) => {
          if (!descendants.has(todo.id) && !orderUpdates.has(todo.id)) return todo;
          return {
            ...todo,
            ...(descendants.has(todo.id) ? { project_id: placement.project_id } : {}),
            ...(orderUpdates.has(todo.id) ? { sort_order: orderUpdates.get(todo.id) } : {}),
            ...(todo.id === id
              ? {
                  parent_id: effectiveParentId,
                  inbox_state:
                    placement.inbox_state ?? (placement.project_id ? 'none' : 'captured'),
                }
              : {}),
          };
        }),
      );
      return { previous };
    },
    onError: (_error, _variables, context) => {
      if (context?.previous) queryClient.setQueryData(queryKeys.todos, context.previous);
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.todos });
      queryClient.invalidateQueries({ queryKey: queryKeys.projects });
      void invalidateTaskDerivedQueries(queryClient);
    },
  });
}
export function useUndoTodoPlacement() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (changeSetId: string): Promise<TaskPlacementResponse> => {
      const response = await apiClient.post(`/todos/placements/${changeSetId}/undo`);
      return TaskPlacementResponseSchema.parse(response.data);
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.todos });
      queryClient.invalidateQueries({ queryKey: queryKeys.projects });
      void invalidateTaskDerivedQueries(queryClient);
    },
  });
}
export function usePlaceTodosBatch() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (
      placement: TaskBatchPlacementRequest,
    ): Promise<TaskBatchPlacementResponse> => {
      const response = await apiClient.post('/todos/placements/batch', placement);
      return TaskBatchPlacementResponseSchema.parse(response.data);
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.todos });
      queryClient.invalidateQueries({ queryKey: queryKeys.projects });
      void invalidateTaskDerivedQueries(queryClient);
    },
  });
}
export function usePlaceTodoGroups() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (
      placement: TaskGroupedPlacementRequest,
    ): Promise<TaskBatchPlacementResponse> => {
      const response = await apiClient.post('/todos/placements/groups', placement);
      return TaskBatchPlacementResponseSchema.parse(response.data);
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.todos });
      queryClient.invalidateQueries({ queryKey: queryKeys.projects });
      void invalidateTaskDerivedQueries(queryClient);
    },
  });
}
export function usePreviewInboxTriage() {
  return useMutation({
    mutationFn: async (request: InboxTriagePreviewRequest): Promise<InboxTriagePreviewResponse> => {
      const response = await apiClient.post('/todos/placements/triage-preview', request);
      return InboxTriagePreviewResponseSchema.parse(response.data);
    },
  });
}
export function useDeleteTodo() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (id: string) => {
      const scope = getOfflineQueueScope(useAuthStore.getState());
      if (!deferredDeleteQueue.enqueue(scope, 'todo', id)) {
        throw new Error('Unable to persist pending task deletion');
      }
    },
    onMutate: async (id) => {
      await queryClient.cancelQueries({ queryKey: queryKeys.todos });
      const previous = queryClient.getQueryData<TodoResponse[]>(queryKeys.todos);
      const deleted = previous?.find((t) => t.id === id);
      queryClient.setQueryData<TodoResponse[]>(queryKeys.todos, (old) =>
        (old ?? []).filter((t) => t.id !== id),
      );
      return { previous, deleted };
    },
    onSuccess: (_data, id, context) => {
      useToastStore.getState().addToast('success', translateUi('Task deleted'), {
        duration: 5000,
        action: {
          label: translateUi('Undo'),
          onClick: () => {
            deferredDeleteQueue.cancel(getOfflineQueueScope(useAuthStore.getState()), 'todo', id);
            // Restore the todo in the cache
            if (context?.deleted) {
              queryClient.setQueryData<TodoResponse[]>(queryKeys.todos, (old) => [
                context.deleted!,
                ...(old ?? []),
              ]);
            }
          },
        },
      });
    },
    onError: (_error, _id, context) => {
      if (context?.previous) queryClient.setQueryData(queryKeys.todos, context.previous);
      useToastStore.getState().addToast('error', translateUi('Failed to delete task on server'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.today });
    },
  });
}
/** The part of the Today query a tick changes. */
interface TodayTaskLists {
  todayTasks?: TodoResponse[];
  overdueTasks?: TodoResponse[];
}

export function useToggleTodoComplete() {
  const queryClient = useQueryClient();
  // Referenced from its own onSuccess below, for the toast's Undo action.
  // Safe because that callback only ever runs after this assignment
  // completes — a mutation can't succeed before useMutation returns.
  const mutation = useMutation({
    mutationFn: async ({ id, currentStatus }: { id: string; currentStatus: TaskStatus }) => {
      const newStatus = currentStatus === 'completed' ? 'pending' : 'completed';
      await apiClient.patch(`/todos/${id}`, timestampTodoUpdate({ status: newStatus }), {
        queueOfflineMutation: true,
      });
      return newStatus;
    },
    onMutate: async ({ id, currentStatus }) => {
      await queryClient.cancelQueries({ queryKey: queryKeys.todos });
      const previous = queryClient.getQueryData<TodoResponse[]>(queryKeys.todos);
      const newStatus = currentStatus === 'completed' ? 'pending' : 'completed';
      queryClient.setQueryData<TodoResponse[]>(queryKeys.todos, (old) =>
        (old ?? []).map((t) => (t.id === id ? { ...t, status: newStatus } : t)),
      );
      // Today reads its own query, and ticks the task at once too.
      await queryClient.cancelQueries({ queryKey: queryKeys.today });
      const previousToday = queryClient.getQueryData<TodayTaskLists>(queryKeys.today);
      if (previousToday) {
        const withStatus = (tasks: TodoResponse[] = []) =>
          tasks.map((t) => (t.id === id ? { ...t, status: newStatus as TaskStatus } : t));
        queryClient.setQueryData<TodayTaskLists>(queryKeys.today, {
          ...previousToday,
          todayTasks: withStatus(previousToday.todayTasks),
          overdueTasks: withStatus(previousToday.overdueTasks),
        });
      }
      return { previous, previousToday };
    },
    onSuccess: (newStatus, { id }) => {
      useToastStore
        .getState()
        .addToast(
          'success',
          translateUi(newStatus === 'completed' ? 'Task completed' : 'Task reopened'),
          {
            duration: 5000,
            action: {
              label: translateUi('Undo'),
              // Toggling again is the undo: it re-runs this same mutation in
              // reverse, with the same optimistic update and rollback.
              onClick: () => mutation.mutate({ id, currentStatus: newStatus }),
            },
          },
        );
    },
    onError: (_err, _variables, context) => {
      if (context?.previous) {
        queryClient.setQueryData(queryKeys.todos, context.previous);
      }
      if (context?.previousToday) {
        queryClient.setQueryData(queryKeys.today, context.previousToday);
      }
      useToastStore
        .getState()
        .addToast('error', translateUi('Failed to update task on server, change reverted'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.todos });
      queryClient.invalidateQueries({ queryKey: queryKeys.today });
      void invalidateTaskDerivedQueries(queryClient);
    },
  });
  return mutation;
}
export function useSetTaskStatus() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ id, status }: { id: string; status: TaskStatus }) => {
      await apiClient.patch(`/todos/${id}`, timestampTodoUpdate({ status }), {
        queueOfflineMutation: true,
      });
    },
    onMutate: async ({ id, status }) => {
      await queryClient.cancelQueries({ queryKey: queryKeys.todos });
      const prevTodos = queryClient.getQueryData<TodoResponse[]>(queryKeys.todos);
      queryClient.setQueryData<TodoResponse[]>(queryKeys.todos, (old) =>
        (old ?? []).map((t) => (t.id === id ? { ...t, status } : t)),
      );
      useToastStore
        .getState()
        .addToast(
          'success',
          translateUi('Task moved to {{status}}', { status: getTaskStatusLabel(status) }),
        );
      return { prevTodos };
    },
    onError: (_err, _variables, context) => {
      if (context?.prevTodos) {
        queryClient.setQueryData(queryKeys.todos, context.prevTodos);
      }
      useToastStore
        .getState()
        .addToast('error', translateUi('Failed to move task on server, change reverted'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.todos });
      queryClient.invalidateQueries({ queryKey: queryKeys.today });
      void invalidateTaskDerivedQueries(queryClient);
    },
  });
}
export function useReorderTodos() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ updates }: { updates: Record<string, number> }) => {
      await Promise.all(
        Object.entries(updates).map(([id, order]) =>
          apiClient.patch(`/todos/${id}`, timestampTodoUpdate({ sort_order: order }), {
            queueOfflineMutation: true,
          }),
        ),
      );
    },
    onMutate: async ({ updates }) => {
      await queryClient.cancelQueries({ queryKey: queryKeys.todos });
      const previous = queryClient.getQueryData<TodoResponse[]>(queryKeys.todos);
      queryClient.setQueryData<TodoResponse[]>(queryKeys.todos, (old) =>
        (old ?? []).map((t) =>
          updates[t.id] !== undefined ? { ...t, sort_order: updates[t.id] } : t,
        ),
      );
      return { previous };
    },
    onError: (_err, _vars, context) => {
      if (context?.previous) {
        queryClient.setQueryData(queryKeys.todos, context.previous);
      }
      useToastStore.getState().addToast('error', translateUi('Failed to save reorder on server'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.todos });
      void invalidateTaskDerivedQueries(queryClient);
    },
  });
}
export function useCreateEvent() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (data: EventCreate) => {
      const response = await apiClient.post('/events', data);
      return response.data as EventResponse;
    },
    onSuccess: () => {
      useToastStore.getState().addToast('success', translateUi('Event created'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.events });
      queryClient.invalidateQueries({ queryKey: queryKeys.today });
    },
  });
}
export function useUpdateEvent() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ id, data }: { id: string; data: EventUpdate }) => {
      await apiClient.patch(`/events/${id}`, data);
    },
    onMutate: async ({ id, data }) => {
      await queryClient.cancelQueries({ queryKey: queryKeys.events });
      const previous = snapshotEvents(queryClient);
      patchCachedEvent(queryClient, id, {
        ...data,
        updated_at: new Date().toISOString(),
      } as Partial<EventResponse>);
      return { previous };
    },
    onError: (_err, _vars, context) => {
      if (context?.previous) restoreEvents(queryClient, context.previous);
      useToastStore
        .getState()
        .addToast('error', translateUi('Failed to update event on server, changes reverted'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.events });
      queryClient.invalidateQueries({ queryKey: queryKeys.today });
    },
  });
}
export function useDeleteEvent() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (id: string) => {
      const scope = getOfflineQueueScope(useAuthStore.getState());
      if (!deferredDeleteQueue.enqueue(scope, 'event', id)) {
        throw new Error('Unable to persist pending event deletion');
      }
    },
    onMutate: async (id) => {
      await queryClient.cancelQueries({ queryKey: queryKeys.events });
      const previous = snapshotEvents(queryClient);
      removeCachedEvent(queryClient, id);
      return { previous };
    },
    onSuccess: (_data, id, context) => {
      useToastStore.getState().addToast('success', translateUi('Event deleted'), {
        duration: 5000,
        action: {
          label: translateUi('Undo'),
          onClick: () => {
            deferredDeleteQueue.cancel(getOfflineQueueScope(useAuthStore.getState()), 'event', id);
            restoreEvents(queryClient, context.previous);
            void queryClient.invalidateQueries({ queryKey: queryKeys.events });
          },
        },
      });
    },
    onError: (_error, _id, context) => {
      if (context?.previous) restoreEvents(queryClient, context.previous);
      useToastStore.getState().addToast('error', translateUi('Failed to delete event on server'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.today });
    },
  });
}
export function useDeleteEventOccurrence() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({
      eventId,
      date,
      mode,
    }: {
      eventId: string;
      date: string;
      mode: string;
    }) => {
      await apiClient.delete(`/events/${eventId}/occurrences/${date}`, { params: { mode } });
    },
    onSuccess: () => {
      useToastStore.getState().addToast('success', translateUi('Occurrence deleted'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.events });
      queryClient.invalidateQueries({ queryKey: queryKeys.today });
    },
  });
}
// ---------------------------------------------------------------------------
// Attachments
// ---------------------------------------------------------------------------
export function useAttachmentsQuery(ownerId: string) {
  const serverUrl = useAuthStore((s) => s.serverUrl);
  return useQuery({
    queryKey: queryKeys.attachments(ownerId),
    queryFn: async () => {
      const params = { todo_id: ownerId };
      const res = await apiClient.get('/attachments', { params });
      return z.array(AttachmentResponseSchema).parse(res.data);
    },
    enabled: !!serverUrl && !!ownerId,
  });
}
export function useUploadAttachment() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ file, todoId }: { file: File; todoId?: string }) => {
      const formData = new FormData();
      formData.append('file', file);
      const params = new URLSearchParams();
      if (todoId) params.set('todo_id', todoId);
      const res = await apiClient.post(`/attachments?${params.toString()}`, formData);
      return res.data;
    },
    onSuccess: (_data, variables) => {
      if (variables.todoId)
        queryClient.invalidateQueries({ queryKey: queryKeys.attachments(variables.todoId) });
    },
  });
}
export function useDeleteAttachment() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ id }: { id: string; ownerId: string }) => {
      await apiClient.delete(`/attachments/${id}`);
    },
    onSuccess: (_data, variables) => {
      queryClient.invalidateQueries({ queryKey: queryKeys.attachments(variables.ownerId) });
    },
  });
}
export function useBulkUpdateTodos() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (data: BulkTodoUpdate) => {
      // Bulk updates have no per-item client timestamp. Failing closed while
      // offline prevents an old batch from overwriting newer edits.
      await apiClient.patch('/todos/bulk', data);
    },
    onSuccess: () => {
      useToastStore.getState().addToast('success', translateUi('Bulk operation completed'));
    },
    onError: () => {
      useToastStore.getState().addToast('error', translateUi('Bulk operation failed'));
    },
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey: queryKeys.todos });
      queryClient.invalidateQueries({ queryKey: queryKeys.today });
      queryClient.invalidateQueries({ queryKey: queryKeys.taskRelationships });
      void invalidateTaskDerivedQueries(queryClient);
    },
  });
}
