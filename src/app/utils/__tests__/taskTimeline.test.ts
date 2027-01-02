import { describe, expect, it } from 'vitest';
import type { AgentRunResponse, TodoResponse } from '../../types/api';
import type { TaskStage } from '../taskStage';
import { buildTaskTimeline, firstLine, latestRunNotes } from '../taskTimeline';

const task = {
  status: 'in_progress',
  created_at: '2026-10-01T00:00:00Z',
  updated_at: '2026-10-01T00:00:00Z',
  completed_at: null,
} as TodoResponse;
const at = (stage: TaskStage) => ({ stage, exception: null, cancelled: false });
const run = (id: string, status: string, day: number, more = {}) =>
  ({
    id,
    todo_id: 'task-1',
    status,
    is_adopted: false,
    created_at: `2026-10-0${day}T00:00:00Z`,
    ...more,
  }) as AgentRunResponse;
const ids = (model: ReturnType<typeof buildTaskTimeline>) => model.past.map((step) => step.id);

describe('buildTaskTimeline', () => {
  it('keeps the working run as the current step and earlier attempts behind it', () => {
    const model = buildTaskTimeline({
      task,
      stage: at('run'),
      planStatus: 'applied',
      runs: [run('b', 'running', 3), run('a', 'failed', 2)],
    });
    expect(ids(model)).toEqual(['capture', 'plan', 'a']);
    expect(model.past[2].failed).toBe(true);
    expect(model.run?.id).toBe('b');
    expect(model.next).toEqual(['review', 'done']);
  });

  it('follows a run the task has not caught up with', () => {
    const model = buildTaskTimeline({
      task,
      stage: at('capture'),
      runs: [run('a', 'waiting_input', 2)],
    });
    expect(model.current).toMatchObject({ stage: 'run', exception: 'needs_input' });
  });

  it('ends at Done with the run and its review behind it', () => {
    const model = buildTaskTimeline({
      task: { ...task, status: 'completed', completed_at: '2026-10-05T00:00:00Z' },
      stage: at('done'),
      runs: [run('a', 'completed', 2, { is_adopted: true })],
    });
    expect(ids(model)).toEqual(['capture', 'a', 'review']);
    expect(model.next).toEqual([]);
    expect(model.updatedAt).toBe('2026-10-05T00:00:00Z');
  });
});

describe('run notes', () => {
  it('takes the first line without its markdown', () => {
    expect(firstLine('\n## **Three** options\nmore')).toBe('Three options');
    expect(firstLine('  \n')).toBeNull();
  });

  it('speaks for the newest run of each task', () => {
    const notes = latestRunNotes([
      run('new', 'waiting_review', 3, { result_summary: 'Result', progress_message: 'Waiting' }),
      run('old', 'running', 2, { progress_message: 'Reading' }),
    ]);
    expect(notes.get('task-1')).toBe('Result');
  });
});
