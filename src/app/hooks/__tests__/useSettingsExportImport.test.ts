import { act, renderHook, waitFor } from '@testing-library/react';
import type { ChangeEvent } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import apiClient from '../../services/apiClient';
import { useAuthStore } from '../../stores/useAuthStore';
import useSettingsExportImport from '../useSettingsExportImport';

vi.mock('../../services/apiClient', () => ({
  default: { get: vi.fn(), post: vi.fn(), patch: vi.fn() },
}));

const post = vi.mocked(apiClient.post);
const get = vi.mocked(apiClient.get);
const patch = vi.mocked(apiClient.patch);

async function importFile(
  data: {
    todos: unknown[];
    events: unknown[];
    projects?: unknown[];
    relationships?: unknown[];
    conversations?: unknown[];
  },
  requests: number,
) {
  const text = JSON.stringify({ version: 1, data: { conversations: [], ...data } });
  const file = { text: async () => text } as File;
  const { result } = renderHook(() => useSettingsExportImport());
  act(() =>
    result.current.onFileSelected({
      target: { files: [file] },
    } as unknown as ChangeEvent<HTMLInputElement>),
  );
  await waitFor(() => expect(post).toHaveBeenCalledTimes(requests));
}

describe('settings import', () => {
  beforeEach(() => {
    get.mockReset().mockResolvedValue({ data: [] });
    patch.mockReset().mockResolvedValue({ data: {} });
    post.mockReset();
    post.mockImplementation(async (url, body) => {
      const { title } = body as { title: string };
      return {
        data: { id: `new-${title}`, ...(url === '/projects' && { root_task_id: `root-${title}` }) },
      };
    });
    vi.spyOn(window, 'confirm').mockReturnValue(true);
  });

  it('keeps finished tasks finished and steps under their task', async () => {
    await importFile(
      {
        todos: [
          { id: 's', title: 'step', parent_id: 'p', status: 'completed', priority: 'high' },
          { id: 'p', title: 'parent', status: 'in_progress' },
        ],
        events: [],
      },
      2,
    );

    expect(post.mock.calls.map(([, body]) => body)).toMatchObject([
      { title: 'parent', status: 'in_progress' },
      { title: 'step', status: 'completed', priority: 'high', parent_id: 'new-parent' },
    ]);
  });

  it('brings a repeating event back as one series', async () => {
    const series = {
      id: 'e',
      title: 'Lab',
      start_time: '2027-01-03T23:00:00Z',
      recurrence_rule: 'FREQ=WEEKLY;BYDAY=MO',
      recurrence_end: '2027-03-01T00:00:00Z',
      recurrence_exceptions: ['2027-01-17'],
    };
    await importFile(
      {
        todos: [],
        events: [series, { ...series, start_time: '2027-01-10T23:00:00Z', is_occurrence: true }],
      },
      1,
    );

    expect(post).toHaveBeenCalledWith(
      '/events',
      expect.objectContaining({
        start_time: series.start_time,
        recurrence_rule: series.recurrence_rule,
        recurrence_end: series.recurrence_end,
        recurrence_exceptions: series.recurrence_exceptions,
      }),
    );
  });

  const projectTasks = [
    { id: 'child', title: 'child', parent_id: 'root', project_id: 'p' },
    { id: 'loose', title: 'loose', project_id: 'p' },
    { id: 'root', title: 'Paper', project_id: 'p', source: 'project_root' },
  ];
  const meeting = { id: 'e', title: 'Lab', start_time: '2027-01-03T23:00:00Z', project_id: 'p' };

  it.each([
    [
      'the exported projects',
      [{ id: 'p', title: 'Paper', goal: 'Submit', autonomy: 'auto_start' }],
    ],
    ['the root task of an older file', undefined],
  ])('brings a project back from %s', async (_name, projects) => {
    await importFile({ todos: projectTasks, events: [meeting], projects }, 4);

    const [created, ...rest] = post.mock.calls;
    expect(created).toMatchObject(['/projects', { title: 'Paper' }]);
    expect(created[1]).not.toHaveProperty('autonomy');
    expect(rest).toMatchObject([
      ['/todos', { title: 'child', parent_id: 'root-Paper', project_id: undefined }],
      ['/todos', { title: 'loose', project_id: 'new-Paper' }],
      ['/events', { title: 'Lab', project_id: 'new-Paper' }],
    ]);
  });

  it('puts tasks into the project that is still there', async () => {
    get.mockResolvedValue({ data: [{ id: 'p', title: 'Paper', root_task_id: 'root' }] });
    await importFile(
      { todos: projectTasks, events: [], projects: [{ id: 'p', title: 'Paper' }] },
      2,
    );

    expect(post.mock.calls).toMatchObject([
      ['/todos', { title: 'child', parent_id: 'root' }],
      ['/todos', { title: 'loose', project_id: 'p' }],
    ]);
  });

  it('returns Inbox items to the Inbox without having them sorted again', async () => {
    await importFile(
      {
        todos: [
          { id: 'a', title: 'memo', inbox_state: 'classifying' },
          { id: 'b', title: 'task', inbox_state: 'none' },
        ],
        events: [],
      },
      2,
    );

    await waitFor(() => expect(patch).toHaveBeenCalledTimes(1));
    expect(patch).toHaveBeenCalledWith('/todos/new-memo', { inbox_state: 'captured' });
    expect(post.mock.calls[0][1]).not.toHaveProperty('inbox_state');
  });

  const waiting = [
    { id: 'a', title: 'submit', depends_on: ['b'] },
    { id: 'b', title: 'write' },
  ];

  it.each([
    [
      'the exported links',
      [{ source_task_id: 'a', target_task_id: 'b', type: 'depends_on', label: null }],
    ],
    ['the waiting task of an older file', undefined],
  ])('links tasks again from %s', async (_name, relationships) => {
    await importFile({ todos: waiting, events: [], relationships }, 3);

    expect(post.mock.calls[2]).toMatchObject([
      '/task-relationships',
      { source_task_id: 'new-submit', target_task_id: 'new-write', type: 'depends_on' },
    ]);
  });

  it('leaves out a link to a task that is not in the file', async () => {
    await importFile(
      {
        todos: waiting,
        events: [meeting],
        relationships: [{ source_task_id: 'a', target_task_id: 'gone', type: 'depends_on' }],
      },
      3,
    );

    expect(post.mock.calls.map(([url]) => url)).toEqual(['/todos', '/todos', '/events']);
  });

  it('brings a conversation back with its messages and its project', async () => {
    const said = { content: 'hello', created_at: '2027-01-01T00:00:00Z' };
    await importFile(
      {
        todos: projectTasks.slice(2),
        events: [],
        projects: [{ id: 'p', title: 'Paper' }],
        conversations: [
          {
            id: 'c',
            title: 'Paper',
            project_id: 'p',
            project_todo_id: 'root',
            metadata: null,
            created_at: '2027-01-01T00:00:00Z',
            updated_at: '2027-01-02T00:00:00Z',
            messages: [{ id: 'm', role: 'user', metadata: { run_id: 'r' }, ...said }],
          },
          { id: 'd', title: 'Run', metadata: { origin: 'agent_run' } },
        ],
      },
      3,
    );

    expect(post.mock.calls[1]).toEqual([
      '/chat/conversations/import',
      {
        title: 'Paper',
        project_id: 'new-Paper',
        project_todo_id: 'root-Paper',
        is_main_thread: true,
        created_at: '2027-01-01T00:00:00Z',
        updated_at: '2027-01-02T00:00:00Z',
        messages: [{ role: 'user', ...said }],
      },
    ]);
    expect(post.mock.calls[2][1]).toMatchObject({ is_main_thread: false, messages: [] });
  });
});

describe('settings export', () => {
  it('writes the links between tasks and every conversation with its messages', async () => {
    useAuthStore.setState({ serverUrl: 'http://server' });
    const link = { source_task_id: 'a', target_task_id: 'b', type: 'depends_on' };
    const messages = [{ id: 'm', role: 'user', content: 'hello' }];
    get.mockReset().mockImplementation(async (url) => {
      if (url === '/task-relationships') return { data: [link] };
      if (url === '/chat/conversations') {
        return { data: { items: [{ id: 'c', metadata: { origin: 'agent_run' } }], total: 1 } };
      }
      if (url === '/chat/conversations/c') return { data: { id: 'c', messages } };
      return { data: [] };
    });
    const parts: BlobPart[] = [];
    vi.stubGlobal(
      'Blob',
      class {
        constructor(content: BlobPart[]) {
          parts.push(...content);
        }
      },
    );
    URL.createObjectURL = vi.fn(() => 'blob:backup');
    URL.revokeObjectURL = vi.fn();
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});

    const { result } = renderHook(() => useSettingsExportImport());
    await act(() => result.current.handleExport());
    vi.unstubAllGlobals();
    useAuthStore.setState({ serverUrl: null });

    expect(JSON.parse(String(parts[0])).data).toMatchObject({
      relationships: [link],
      conversations: [{ id: 'c', metadata: { origin: 'agent_run' }, messages }],
    });
  });
});
