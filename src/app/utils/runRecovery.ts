import type { AgentRunResponse } from '../types/api';

/** A run that ended without an adopted result: failed, cancelled, or rejected. */
export function isUnsuccessfulRun(run: AgentRunResponse): boolean {
  return (
    run.status === 'failed' ||
    run.status === 'cancelled' ||
    (run.status === 'completed' && !run.is_adopted)
  );
}

/** Whether the user can still do something about an unsuccessful run. */
export function needsRecoveryDecision(run: AgentRunResponse): boolean {
  return isUnsuccessfulRun(run) && (!run.todo_id || run.todo_status === 'in_progress');
}
