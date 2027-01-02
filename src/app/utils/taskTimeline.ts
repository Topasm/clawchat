import type { AgentRunResponse, PlanProposalStatus, TodoResponse } from '../types/api';
import { runFailureReason } from './runFailure';
import { getRunStage, getTaskStage, TASK_STAGES } from './taskStage';
import type { TaskStage, TaskStageState } from './taskStage';

/** One thing that already happened to a task. */
export interface TimelineStep {
  id: string;
  stage: TaskStage;
  at: string | null;
  /** The attempt behind a Run step. */
  run?: AgentRunResponse;
  /** An attempt that ended without a result to keep. */
  failed?: boolean;
}

export interface TaskTimelineModel {
  past: TimelineStep[];
  current: TaskStageState;
  /** The run the current step is about, if any. */
  run: AgentRunResponse | null;
  next: TaskStage[];
  updatedAt: string | null;
}

/**
 * A task's way through the five steps as it really went: what is behind it
 * (every attempt included), the step it is on, and what is still ahead.
 */
export function buildTaskTimeline({
  task,
  stage,
  planStatus,
  planAt,
  runs,
}: {
  task: Pick<TodoResponse, 'status' | 'created_at' | 'updated_at' | 'completed_at'>;
  stage: TaskStageState;
  planStatus?: PlanProposalStatus | null;
  planAt?: string | null;
  /** This task's runs, in any order. */
  runs: AgentRunResponse[];
}): TaskTimelineModel {
  const ordered = [...runs].sort((a, b) => a.created_at.localeCompare(b.created_at));
  const latest = ordered.at(-1) ?? null;
  // The run list can know more than the task did when its stage was worked
  // out: a result nobody adopted, or a run newer than the telemetry.
  let current = stage;
  if (latest && stage.stage !== 'done') {
    const runStage = getRunStage(latest);
    if (runStage.stage !== 'done' && !runStage.cancelled) current = runStage;
    else if (stage.stage === 'capture') current = getTaskStage({ taskStatus: 'in_progress' });
  }
  const past: TimelineStep[] = [];
  if (current.stage !== 'capture') {
    past.push({ id: 'capture', stage: 'capture', at: task.created_at });
  }
  if (planStatus === 'applied' && current.stage !== 'plan') {
    past.push({ id: 'plan', stage: 'plan', at: planAt ?? null });
  }
  for (const run of ordered) {
    // The latest run is the current step itself while it is being worked on.
    if (run === latest && current.stage === 'run' && !isSettled(run)) continue;
    const runStage = getRunStage(run);
    past.push({
      id: run.id,
      stage: 'run',
      at: run.completed_at ?? run.updated_at ?? run.created_at,
      run,
      failed:
        runStage.cancelled ||
        runStage.exception === 'failed' ||
        (run !== latest && runStage.stage !== 'done'),
    });
  }
  if (current.stage === 'done' && latest?.is_adopted) {
    past.push({ id: 'review', stage: 'review', at: null });
  }
  const next = current.cancelled ? [] : TASK_STAGES.slice(TASK_STAGES.indexOf(current.stage) + 1);
  return {
    past,
    current,
    run: latest,
    next,
    updatedAt:
      current.stage === 'done'
        ? (task.completed_at ?? task.updated_at)
        : latest
          ? (latest.updated_at ?? latest.created_at)
          : task.updated_at,
  };
}

/** Finished for good: cancelled, or completed and adopted. */
function isSettled(run: AgentRunResponse): boolean {
  const { stage, cancelled } = getRunStage(run);
  return cancelled || stage === 'done';
}

const NOTE_MAX = 140;

/** The first line of an agent's words, without its markdown marks. */
export function firstLine(text: string | null | undefined): string | null {
  const line = text
    ?.split('\n')
    .map((part) =>
      part
        .replace(/^[\s#>*-]+/, '')
        .replace(/[*`]/g, '')
        .trim(),
    )
    .find(Boolean);
  if (!line) return null;
  return line.length > NOTE_MAX ? `${line.slice(0, NOTE_MAX - 1)}…` : line;
}

/** What each task's newest run last said, in one line, for a list row. */
export function latestRunNotes(runs: AgentRunResponse[]): Map<string, string> {
  const latest = new Map<string, AgentRunResponse>();
  for (const run of runs) {
    if (!run.todo_id) continue;
    const known = latest.get(run.todo_id);
    if (!known || known.created_at < run.created_at) latest.set(run.todo_id, run);
  }
  const notes = new Map<string, string>();
  for (const [taskId, run] of latest) {
    const note =
      run.status === 'failed'
        ? runFailureReason(run.error)
        : firstLine(run.status === 'waiting_review' ? run.result_summary : run.progress_message);
    if (note) notes.set(taskId, note);
  }
  return notes;
}
