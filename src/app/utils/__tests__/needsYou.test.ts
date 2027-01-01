import { describe, expect, it } from 'vitest';
import type { AgentRunResponse } from '../../types/api';
import { runsNeedingDecision } from '../needsYou';

const NOW = new Date('2030-03-12T09:00:00Z').getTime();

function run(overrides: Partial<AgentRunResponse>): AgentRunResponse {
  return {
    id: 'run-1',
    agent_task_id: 'agent-1',
    todo_id: 'todo-1',
    todo_status: 'in_progress',
    status: 'failed',
    is_adopted: false,
    attempt: 1,
    created_at: '2030-03-12T08:00:00Z',
    updated_at: '2030-03-12T08:10:00Z',
    ...overrides,
  } as AgentRunResponse;
}
const ids = (runs: AgentRunResponse[]) => runsNeedingDecision(runs, NOW).map(({ id }) => id);

describe('runsNeedingDecision', () => {
  it('stops asking about an attempt once a newer one exists', () => {
    const failed = run({});
    expect(ids([failed])).toEqual(['run-1']);
    const retry = run({ id: 'run-2', attempt: 2, created_at: '2030-03-12T08:30:00Z' });
    expect(ids([{ ...retry, status: 'running' }, failed])).toEqual([]);
    expect(ids([retry, failed])).toEqual(['run-2']);
  });

  it('lets a failure with no task behind it lapse after a week', () => {
    const taskless = { todo_id: null, todo_status: null };
    expect(ids([run(taskless)])).toEqual(['run-1']);
    expect(ids([run({ ...taskless, updated_at: '2030-03-01T08:00:00Z' })])).toEqual([]);
    // Task-backed work still waits, however old.
    expect(ids([run({ updated_at: '2030-03-01T08:00:00Z' })])).toEqual(['run-1']);
  });
});
