import { useRef } from 'react';
import { useToastStore } from '../stores/useToastStore';
import { queryClient } from '../config/queryClient';
import { queryKeys } from './queries/queryKeys';
import { cachedEvents } from './queries/eventCache';
import { useAuthStore } from '../stores/useAuthStore';
import apiClient from '../services/apiClient';
import { fetchAllConversations, fetchAllTodos, fetchEvents } from '../services/fetchAllPages';
import type { TodoResponse, ConversationResponse } from '../types/api';
import { invalidateTaskDerivedQueries } from './queries/invalidateTaskDerivedQueries';
import { translateUi } from '../i18n';
interface BackupData {
  version: number;
  exportedAt: string;
  data: {
    todos: unknown[];
    events: unknown[];
    conversations: unknown[];
    /** Absent in files written before projects were exported. */
    projects?: unknown[];
    /** Absent in older files, where a task's `depends_on` names what it waits on. */
    relationships?: unknown[];
  };
}
function isValidBackup(obj: unknown): obj is BackupData {
  if (typeof obj !== 'object' || obj === null) return false;
  const record = obj as Record<string, unknown>;
  if (typeof record.version !== 'number') return false;
  if (typeof record.data !== 'object' || record.data === null) return false;
  const data = record.data as Record<string, unknown>;
  return (
    Array.isArray(data.todos) && Array.isArray(data.events) && Array.isArray(data.conversations)
  );
}
type Row = Record<string, unknown>;

/** Tasks ordered so that a parent is created before the tasks under it. */
function parentsFirst(todos: unknown[]): Row[] {
  const rows = todos as Row[];
  const byId = new Map(rows.map((row) => [row.id, row]));
  const ordered = new Set<Row>();
  for (const row of rows) {
    const chain: Row[] = [];
    let next: Row | undefined = row;
    while (next && !ordered.has(next) && !chain.includes(next)) {
      chain.push(next);
      next = next.parent_id != null ? byId.get(next.parent_id) : undefined;
    }
    for (const ancestor of chain.reverse()) ordered.add(ancestor);
  }
  return [...ordered];
}

/** Events without the repeats that their own series, also in the file, brings back. */
function withoutRepeats(events: unknown[]): Row[] {
  const rows = events as Row[];
  const series = new Set(rows.filter((row) => !row.is_occurrence).map((row) => row.id));
  return rows.filter((row) => !row.is_occurrence || !series.has(row.id));
}

/** The task each project keeps as the container of its other tasks. */
const isProjectRoot = (todo: Row) => todo.source === 'project_root' && !!todo.project_id;

const text = (value: unknown) => (typeof value === 'string' ? value : undefined);

/** The file's projects; an older file names them only through their root tasks. */
function projectsIn(data: BackupData['data']): Row[] {
  if (Array.isArray(data.projects)) return data.projects as Row[];
  return (data.todos as Row[]).filter(isProjectRoot).map((root) => ({
    id: root.project_id,
    title: root.title,
    description: root.description,
    deadline: root.due_date,
    status: root.status === 'completed' ? 'completed' : 'active',
  }));
}

/**
 * The server's project for each project id in the file: the same project when
 * it is still there, otherwise a new one. A new project starts nothing by
 * itself and has no folder, since neither may fit the machine it lands on.
 */
async function restoreProjects(
  projects: Row[],
): Promise<{ found: Map<string, Row>; errors: number }> {
  const found = new Map<string, Row>();
  let errors = 0;
  if (projects.length === 0) return { found, errors };
  const response = await apiClient.get('/projects', { params: { include_archived: true } });
  const existing = new Map(((response.data ?? []) as Row[]).map((row) => [row.id, row]));
  for (const project of projects) {
    const id = String(project.id);
    try {
      const same = existing.get(id);
      if (same) {
        found.set(id, same);
        continue;
      }
      const created = await apiClient.post('/projects', {
        title: String(project.title ?? ''),
        goal: text(project.goal),
        description: text(project.description),
        execution_instructions: text(project.execution_instructions),
        status: text(project.status),
        deadline: text(project.deadline),
      });
      found.set(id, created.data);
    } catch {
      errors++;
    }
  }
  return { found, errors };
}

/** The links between the file's tasks. */
function relationshipsIn(data: BackupData['data']): Row[] {
  if (Array.isArray(data.relationships)) return data.relationships as Row[];
  return (data.todos as Row[]).flatMap((todo) =>
    (Array.isArray(todo.depends_on) ? todo.depends_on : []).map((target: unknown) => ({
      source_task_id: todo.id,
      target_task_id: target,
      type: 'depends_on',
    })),
  );
}

/** What was said in a conversation from the file, in the form the server takes. */
function messagesIn(conversation: Row): Row[] {
  const messages = Array.isArray(conversation.messages) ? (conversation.messages as Row[]) : [];
  return messages
    .filter(({ role }) => role === 'user' || role === 'assistant')
    .map(({ role, content, created_at }) => ({ role, content, created_at }));
}

/**
 * Whether a task from the file belongs in the Inbox. The states past "captured"
 * describe a sorting or a plan that the file does not carry.
 */
const isInboxItem = (todo: Row) =>
  !!text(todo.inbox_state) && todo.inbox_state !== 'none' && !todo.parent_id && !todo.project_id;

export default function useSettingsExportImport() {
  const fileInputRef = useRef<HTMLInputElement>(null);
  const handleExport = async () => {
    let todos: unknown[] = queryClient.getQueryData<TodoResponse[]>(queryKeys.todos) ?? [];
    let events: unknown[] = cachedEvents(queryClient);
    let projects: unknown[] = queryClient.getQueryData<unknown[]>(queryKeys.projects) ?? [];
    let conversations: unknown[] =
      queryClient.getQueryData<ConversationResponse[]>(queryKeys.conversations) ?? [];
    let relationships: unknown[] | undefined = queryClient.getQueryData<unknown[]>(
      queryKeys.taskRelationships,
    );
    if (useAuthStore.getState().serverUrl) {
      try {
        // The cache holds only the calendar ranges opened so far.
        [todos, events, projects, relationships, conversations] = await Promise.all([
          fetchAllTodos(),
          fetchEvents(),
          apiClient
            .get('/projects', { params: { include_archived: true } })
            .then((response) => response.data as unknown[]),
          apiClient
            .get('/task-relationships', { params: { limit: 10_000 } })
            .then((response) => response.data as unknown[]),
          fetchAllConversations(),
        ]);
      } catch {
        // A partial file would pass for a backup, so write none.
        useToastStore.getState().addToast('error', translateUi('Failed to export data'));
        return;
      }
    }
    const backup: BackupData = {
      version: 1,
      exportedAt: new Date().toISOString(),
      data: { todos, events, conversations, projects, relationships },
    };
    const blob = new Blob([JSON.stringify(backup, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    const date = new Date().toISOString().slice(0, 10);
    a.download = `clawchat-backup-${date}.json`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
    useToastStore.getState().addToast('success', translateUi('Data exported successfully'));
  };
  const handleImport = async (file: File) => {
    let backup: BackupData;
    try {
      const parsed: unknown = JSON.parse(await file.text());
      if (!isValidBackup(parsed)) {
        useToastStore.getState().addToast('error', translateUi('Invalid backup file format'));
        return;
      }
      backup = parsed;
    } catch {
      useToastStore.getState().addToast('error', translateUi('Could not parse JSON file'));
      return;
    }
    const { todos, events, conversations } = backup.data;
    const confirmed = window.confirm(
      translateUi(
        'Import {{todos}} todos, {{events}} events, and {{conversations}} conversations? This will add them as new items.',
        { todos: todos.length, events: events.length, conversations: conversations.length },
      ),
    );
    if (!confirmed) return;
    let projects: Map<string, Row>;
    let errors: number;
    try {
      ({ found: projects, errors } = await restoreProjects(projectsIn(backup.data)));
    } catch {
      // Without the list of projects already there, each would come back twice.
      useToastStore.getState().addToast('error', translateUi('Failed to import data'));
      return;
    }
    const projectOf = (row: Row) => projects.get(String(row.project_id));
    const newIds = new Map<string, string>();
    for (const todo of parentsFirst(todos)) {
      try {
        const project = projectOf(todo);
        const rootId = text(project?.root_task_id);
        if (isProjectRoot(todo) && rootId) {
          // The project brought its own root task.
          newIds.set(String(todo.id), rootId);
          continue;
        }
        const parentId = newIds.get(String(todo.parent_id));
        const created = await apiClient.post('/todos', {
          title: String(todo.title ?? ''),
          description: todo.description != null ? String(todo.description) : undefined,
          status: typeof todo.status === 'string' ? todo.status : undefined,
          priority: typeof todo.priority === 'string' ? todo.priority : undefined,
          due_date: todo.due_date != null ? String(todo.due_date) : undefined,
          tags: Array.isArray(todo.tags) ? todo.tags : undefined,
          parent_id: parentId,
          // A task under another one takes that one's project.
          project_id: parentId ? undefined : text(project?.id),
          sort_order: typeof todo.sort_order === 'number' ? todo.sort_order : undefined,
          estimated_minutes:
            typeof todo.estimated_minutes === 'number' ? todo.estimated_minutes : undefined,
        });
        if (typeof todo.id === 'string') newIds.set(todo.id, created.data.id);
        if (isInboxItem(todo)) {
          // Set afterwards: a task created as captured is sorted again at once.
          await apiClient.patch(`/todos/${created.data.id}`, { inbox_state: 'captured' });
        }
      } catch {
        errors++;
      }
    }

    for (const link of relationshipsIn(backup.data)) {
      const source = newIds.get(String(link.source_task_id));
      const target = newIds.get(String(link.target_task_id));
      // A task that could not be added is already counted.
      if (!source || !target) continue;
      try {
        await apiClient.post('/task-relationships', {
          source_task_id: source,
          target_task_id: target,
          type: link.type,
          label: text(link.label),
        });
      } catch (error) {
        // Two projects that are still there may have kept their link.
        const { response } = error as { response?: { data?: { error?: { code?: string } } } };
        if (response?.data?.error?.code !== 'CONFLICT') errors++;
      }
    }

    for (const event of withoutRepeats(events)) {
      try {
        const {
          title,
          description,
          start_time,
          end_time,
          location,
          is_all_day,
          reminder_minutes,
          recurrence_rule,
          recurrence_end,
          recurrence_exceptions,
          is_occurrence,
          tags,
        } = event;
        await apiClient.post('/events', {
          title: String(title ?? ''),
          description: description != null ? String(description) : undefined,
          start_time: String(start_time ?? ''),
          end_time: end_time != null ? String(end_time) : undefined,
          location: location != null ? String(location) : undefined,
          is_all_day: typeof is_all_day === 'boolean' ? is_all_day : undefined,
          reminder_minutes: typeof reminder_minutes === 'number' ? reminder_minutes : undefined,
          recurrence_rule:
            typeof recurrence_rule === 'string' && !is_occurrence ? recurrence_rule : undefined,
          recurrence_end:
            recurrence_end != null && !is_occurrence ? String(recurrence_end) : undefined,
          recurrence_exceptions:
            Array.isArray(recurrence_exceptions) && !is_occurrence
              ? recurrence_exceptions
              : undefined,
          project_id: text(projectOf(event)?.id),
          tags: Array.isArray(tags) ? tags : undefined,
        });
      } catch {
        errors++;
      }
    }
    for (const convo of conversations as Row[]) {
      try {
        await apiClient.post('/chat/conversations/import', {
          title: convo.title != null ? String(convo.title) : 'New Conversation',
          project_id: text(projectOf(convo)?.id),
          project_todo_id: newIds.get(String(convo.project_todo_id)),
          // Only a thread that something else opened, such as a run, has metadata.
          is_main_thread: !convo.metadata,
          created_at: text(convo.created_at),
          updated_at: text(convo.updated_at),
          messages: messagesIn(convo),
        });
      } catch {
        errors++;
      }
    }
    // Invalidate all queries to pick up imported data
    queryClient.invalidateQueries({ queryKey: queryKeys.todos });
    queryClient.invalidateQueries({ queryKey: queryKeys.events });
    queryClient.invalidateQueries({ queryKey: queryKeys.conversations });
    queryClient.invalidateQueries({ queryKey: queryKeys.projects });
    queryClient.invalidateQueries({ queryKey: queryKeys.today });
    queryClient.invalidateQueries({ queryKey: queryKeys.taskRelationships });
    void invalidateTaskDerivedQueries(queryClient);
    if (errors > 0) {
      useToastStore
        .getState()
        .addToast(
          'warning',
          translateUi('Import done with {{count}} failed items', { count: errors }),
        );
    } else {
      useToastStore.getState().addToast('success', translateUi('All data imported successfully'));
    }
  };
  const onFileSelected = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (file) handleImport(file);
    if (fileInputRef.current) fileInputRef.current.value = '';
  };
  return { fileInputRef, handleExport, onFileSelected };
}
