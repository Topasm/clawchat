import { act, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import TaskTimeline, { runElapsedLabel } from '../TaskTimeline';
import type { TodoResponse } from '../../../types/api';
import type { TaskStageState } from '../../../utils/taskStage';

const mocks = vi.hoisted(() => ({
  runs: [] as unknown[],
  events: [] as unknown[],
  eventsArgs: [] as unknown[],
  cancel: vi.fn(),
}));

vi.mock('../../../hooks/queries', () => ({
  useAgentRunsQuery: () => ({ data: mocks.runs }),
  useAgentRunEventsQuery: (...args: unknown[]) => {
    mocks.eventsArgs = args;
    return { data: mocks.events };
  },
  useCancelAgentRun: () => ({ mutate: mocks.cancel, isPending: false }),
  useRetryAgentRun: () => ({ mutate: vi.fn(), isPending: false }),
}));

const task = {
  id: 'task-1',
  status: 'in_progress',
  created_at: '2026-09-30T00:00:00Z',
  updated_at: '2026-10-01T00:00:00Z',
} as TodoResponse;

function renderSection(
  stage: TaskStageState['stage'] = 'run',
  { delegated = false, status = 'in_progress' as TodoResponse['status'] } = {},
) {
  return render(
    <MemoryRouter>
      <TaskTimeline
        task={{ ...task, status }}
        stage={{ stage, exception: null, cancelled: false }}
        plan={null}
        delegated={delegated}
      >
        <button type="button">Start as is</button>
      </TaskTimeline>
    </MemoryRouter>,
  );
}

describe('TaskTimeline', () => {
  it('renders nothing for a task that has never run', () => {
    mocks.runs = [];
    renderSection();
    expect(screen.queryByTestId('task-timeline')).not.toBeInTheDocument();
  });

  it('opens on what comes next for a task just handed over', () => {
    mocks.runs = [];
    renderSection('capture', { delegated: true });
    expect(screen.getByRole('button', { name: 'Start as is' })).toBeInTheDocument();
    expect(screen.getByText(/Plan → Run → Review → Done/)).toBeInTheDocument();
  });

  it('folds the steps behind, and opens the result waiting for review', () => {
    mocks.runs = [
      {
        id: 'run-old',
        todo_id: 'task-1',
        provider: 'codex',
        status: 'failed',
        error: null,
        created_at: '2026-10-01T00:00:00Z',
      },
      {
        id: 'run-new',
        todo_id: 'task-1',
        provider: 'codex',
        status: 'waiting_review',
        result_summary: `Three options. ${'word '.repeat(80)}`,
        created_at: '2026-10-02T00:00:00Z',
        conversation_id: 'conv-1',
      },
      { id: 'run-other', todo_id: 'task-2', status: 'completed', created_at: '2026-10-03' },
    ];
    renderSection('review');
    expect(screen.getByText('Needs review')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Check result' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Open thread' })).toBeInTheDocument();
    expect(screen.queryByText('The run stopped before it finished.')).not.toBeInTheDocument();
    // How it was started is no longer the question.
    expect(screen.queryByRole('button', { name: 'Start as is' })).not.toBeInTheDocument();

    const fold = screen.getByRole('button', { name: '3 earlier steps' });
    fireEvent.click(fold);
    expect(fold).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getAllByText('Run')).toHaveLength(2);

    fireEvent.click(screen.getByRole('button', { name: 'Show more' }));
    expect(screen.getByRole('button', { name: 'Show less' })).toBeInTheDocument();
  });

  it('draws a working run as a live card with its last steps, Stop and the run log', () => {
    mocks.events = [
      { id: 'e1', event_type: 'running', message: 'Execution started' },
      { id: 'e2', event_type: 'tool_call', message: 'read profile.csv' },
      { id: 'e3', event_type: 'tool_call', message: 'writing fig1_latency.png' },
    ];
    mocks.runs = [
      {
        id: 'run-live',
        todo_id: 'task-1',
        provider: 'codex_cli',
        status: 'running',
        host_label: 'MacBook',
        started_at: new Date(Date.now() - 2 * 60_000).toISOString(),
        created_at: '2026-10-02T00:00:00Z',
        conversation_id: 'conv-1',
      },
    ];
    renderSection();
    expect(screen.getByText(/2 min in · MacBook/)).toBeInTheDocument();
    expect(screen.getByText('read profile.csv')).toBeInTheDocument();
    expect(screen.queryByText('Execution started')).not.toBeInTheDocument();
    screen.getByRole('button', { name: 'Stop run' }).click();
    expect(mocks.cancel).toHaveBeenCalledWith('run-live');
    expect(screen.getByRole('button', { name: 'Full run log' })).toBeInTheDocument();
  });

  it('says how long a run has been going', () => {
    const now = Date.parse('2026-10-18T10:00:00Z');
    expect(runElapsedLabel(null, now)).toBe('Waiting to start');
    expect(runElapsedLabel('2026-10-18T09:59:30Z', now)).toBe('Just started');
    expect(runElapsedLabel('2026-10-18T09:57:00Z', now)).toBe('3 min in');
  });

  it('keeps counting while a run goes quiet, reading only the end of its log', () => {
    vi.useFakeTimers();
    try {
      vi.setSystemTime(Date.parse('2026-10-18T10:00:00Z'));
      mocks.events = [];
      mocks.runs = [
        {
          id: 'run-quiet',
          todo_id: 'task-1',
          provider: 'codex_cli',
          status: 'running',
          host_label: null,
          started_at: '2026-10-18T09:58:00Z',
          created_at: '2026-10-02T00:00:00Z',
          conversation_id: null,
        },
      ];
      renderSection();
      expect(screen.getByText(/2 min in/)).toBeInTheDocument();
      expect(mocks.eventsArgs).toEqual(['run-quiet', true, 20]);
      act(() => vi.advanceTimersByTime(10 * 60_000));
      expect(screen.getByText(/12 min in/)).toBeInTheDocument();
    } finally {
      vi.useRealTimers();
    }
  });
});
