import type { AgentRunResponse, ReviewItemResponse } from '../types/api';
import { needsRecoveryDecision } from './runRecovery';

export type NeedsYouKind = 'question' | 'review' | 'decision';

/** One thing an agent stopped on, whichever list it came from. */
export interface NeedsYouItem {
  id: string;
  kind: NeedsYouKind;
  title: string;
  projectId: string | null;
  projectTitle: string | null;
  since: string;
}

/**
 * A failed run with no task behind it can only be retried, never put back in
 * a queue, so nothing would ever clear it. After a week it is history.
 */
const TASKLESS_DECISION_DAYS = 7;

/**
 * The failed runs that still wait on a decision: the newest attempt of each
 * piece of work only. Once a retry exists the server refuses to touch the
 * older attempt (AGENT_RUN_SUPERSEDED), so asking about it again would leave
 * a card that cannot be answered.
 */
export function runsNeedingDecision(
  runs: AgentRunResponse[],
  now: number = Date.now(),
): AgentRunResponse[] {
  const newest = new Map<string, AgentRunResponse>();
  for (const run of runs) {
    const work = run.todo_id ?? run.agent_task_id;
    const known = newest.get(work);
    if (!known || isLaterAttempt(run, known)) newest.set(work, run);
  }
  const oldest = now - TASKLESS_DECISION_DAYS * 24 * 60 * 60 * 1000;
  return runs.filter(
    (run) =>
      needsRecoveryDecision(run) &&
      newest.get(run.todo_id ?? run.agent_task_id)?.id === run.id &&
      (Boolean(run.todo_id) || new Date(run.updated_at ?? run.created_at).getTime() >= oldest),
  );
}

function isLaterAttempt(run: AgentRunResponse, other: AgentRunResponse): boolean {
  const gap = new Date(run.created_at).getTime() - new Date(other.created_at).getTime();
  return gap > 0 || (gap === 0 && run.attempt > other.attempt);
}

/** Questions first, since an agent is standing still on each; then results; then failures. */
export function needsYouItems(
  questions: AgentRunResponse[],
  reviews: ReviewItemResponse[],
  decisions: AgentRunResponse[],
): NeedsYouItem[] {
  const fromRun = (kind: NeedsYouKind) => (run: AgentRunResponse) => ({
    id: run.id,
    kind,
    title: run.todo_title || run.instruction || run.instruction_snapshot,
    projectId: run.project_id,
    projectTitle: run.project_title,
    since: run.updated_at ?? run.created_at,
  });
  return [
    ...questions.map(fromRun('question')),
    ...reviews.map((item) => ({
      id: item.id,
      kind: 'review' as const,
      title: item.subject_title || item.summary,
      projectId: item.project_id,
      projectTitle: item.project_title,
      since: item.requested_at,
    })),
    ...decisions.map(fromRun('decision')),
  ];
}
