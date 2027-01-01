import { useRef } from 'react';
import { useToastStore } from '../stores/useToastStore';
import { queryClient } from '../config/queryClient';
import { queryKeys } from './queries/queryKeys';
import { cachedEvents } from './queries/eventCache';
import { useAuthStore } from '../stores/useAuthStore';
import apiClient from '../services/apiClient';
import { fetchAllTodos, fetchEvents } from '../services/fetchAllPages';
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

export default function useSettingsExportImport() {
  const fileInputRef = useRef<HTMLInputElement>(null);
  const handleExport = async () => {
    let todos: unknown[] = queryClient.getQueryData<TodoResponse[]>(queryKeys.todos) ?? [];
    let events: unknown[] = cachedEvents(queryClient);
    if (useAuthStore.getState().serverUrl) {
      try {
        // The cache holds only the calendar ranges opened so far.
        [todos, events] = await Promise.all([fetchAllTodos(), fetchEvents()]);
      } catch {
        // A partial file would pass for a backup, so write none.
        useToastStore.getState().addToast('error', translateUi('Failed to export data'));
        return;
      }
    }
    const conversations =
      queryClient.getQueryData<ConversationResponse[]>(queryKeys.conversations) ?? [];
    const backup: BackupData = {
      version: 1,
      exportedAt: new Date().toISOString(),
      data: { todos, events, conversations },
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
      const text = await file.text();
      const parsed: unknown = JSON.parse(text);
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
    let errors = 0;
    const newIds = new Map<string, string>();
    for (const todo of parentsFirst(todos)) {
      try {
        const oldParent = typeof todo.parent_id === 'string' ? todo.parent_id : undefined;
        const created = await apiClient.post('/todos', {
          title: String(todo.title ?? ''),
          description: todo.description != null ? String(todo.description) : undefined,
          status: typeof todo.status === 'string' ? todo.status : undefined,
          priority: typeof todo.priority === 'string' ? todo.priority : undefined,
          due_date: todo.due_date != null ? String(todo.due_date) : undefined,
          tags: Array.isArray(todo.tags) ? todo.tags : undefined,
          parent_id: oldParent && newIds.get(oldParent),
          sort_order: typeof todo.sort_order === 'number' ? todo.sort_order : undefined,
          estimated_minutes:
            typeof todo.estimated_minutes === 'number' ? todo.estimated_minutes : undefined,
        });
        if (typeof todo.id === 'string') newIds.set(todo.id, created.data.id);
      } catch {
        errors++;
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
          tags: Array.isArray(tags) ? tags : undefined,
        });
      } catch {
        errors++;
      }
    }
    for (const convo of conversations) {
      try {
        const { title } = convo as Record<string, unknown>;
        await apiClient.post('/chat/conversations', {
          title: title != null ? String(title) : 'New Conversation',
        });
      } catch {
        errors++;
      }
    }
    // Invalidate all queries to pick up imported data
    queryClient.invalidateQueries({ queryKey: queryKeys.todos });
    queryClient.invalidateQueries({ queryKey: queryKeys.events });
    queryClient.invalidateQueries({ queryKey: queryKeys.conversations });
    queryClient.invalidateQueries({ queryKey: queryKeys.today });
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
