import { act, renderHook, waitFor } from '@testing-library/react';
import type { ChangeEvent } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import apiClient from '../../services/apiClient';
import useSettingsExportImport from '../useSettingsExportImport';

vi.mock('../../services/apiClient', () => ({ default: { get: vi.fn(), post: vi.fn() } }));

const post = vi.mocked(apiClient.post);

async function importFile(data: { todos: unknown[]; events: unknown[] }, requests: number) {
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
    post.mockReset();
    post.mockImplementation(async (_url, body) => ({
      data: { id: `new-${(body as { title: string }).title}` },
    }));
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
      }),
    );
  });
});
