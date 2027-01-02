import type { TaskExecutionTelemetryResponse, TodoResponse } from '../../types/api';
import StorageLocationBadge from '../shared/StorageLocationBadge';
import Checkbox from '../shared/Checkbox';
import { dueTone, formatDueDate } from '../../utils/formatters';
import { translateUi } from '../../i18n';
import WaitingOnLine from '../shared/WaitingOnLine';
import TaskStageIndicator from '../shared/TaskStageIndicator';
import { describeTaskStage, getTaskStage, isRunExecuting } from '../../utils/taskStage';
import type { TaskStageState } from '../../utils/taskStage';
import { isWaitingOnPrerequisite } from '../../hooks/useTaskFilters';
import { measureLeavingRow } from '../../hooks/useLeavingRows';
/** A prerequisite with one of these on it is in progress, not merely waited on. */

interface TaskListViewProps {
  todos: TodoResponse[];
  /** Every task, so a row can count its steps even when they are filtered out. */
  allTodos?: TodoResponse[];
  onOpenTask: (taskId: string) => void;
  onToggleTask: (taskId: string) => void;
  /** Project titles by id, for the row's second line. */
  projectTitles?: Map<string, string>;
  telemetryByTaskId?: Map<string, TaskExecutionTelemetryResponse>;
  /** What the agent last said about a task: its result, question or progress. */
  noteByTaskId?: Map<string, string>;
  /** The task open in the pane beside the list; its row stays raised. */
  selectedTaskId?: string | null;
  /** Rows whose task was just settled: they fold away in place. */
  leavingIds?: ReadonlySet<string>;
}

/**
 * Where a task is among the five steps, from the task itself and the latest
 * run. A blocked task keeps its step but says why nothing is moving.
 */
export function describeTaskState(
  todo: TodoResponse,
  blocked: boolean,
  telemetry: TaskExecutionTelemetryResponse | undefined,
): { state: TaskStageState; label: string } {
  const state = getTaskStage({
    taskStatus: todo.status,
    inboxState: todo.inbox_state,
    runStatus: telemetry?.latest_run_status,
    pendingReviewCount: telemetry?.pending_review_count,
  });
  const label =
    blocked && !state.exception && state.stage !== 'done'
      ? translateUi('Blocked')
      : state.stage === 'review' && !state.exception
        ? translateUi('Needs review')
        : describeTaskStage(state);
  return { state, label };
}
function getTaskDepth(todo: TodoResponse, todoById: Map<string, TodoResponse>) {
  let depth = 0;
  let parentId = todo.parent_id;
  const visited = new Set([todo.id]);
  while (parentId && todoById.has(parentId) && !visited.has(parentId)) {
    visited.add(parentId);
    depth += 1;
    parentId = todoById.get(parentId)?.parent_id;
  }
  return Math.min(depth, 4);
}

/**
 * Two lines per task, with a round check: the title with its deadline at the
 * end, then where it stands, its project and what it waits on. Colour appears
 * only where it means something -- a near deadline, a question, a result to
 * review, a failure. A task with nothing more to say keeps to one line.
 */
export default function TaskListView({
  todos,
  allTodos = todos,
  onOpenTask,
  onToggleTask,
  projectTitles,
  telemetryByTaskId,
  noteByTaskId,
  selectedTaskId,
  leavingIds,
}: TaskListViewProps) {
  const todoById = new Map(todos.map((todo) => [todo.id, todo]));
  const titleById = new Map(allTodos.map((todo) => [todo.id, todo.title]));
  const steps = new Map<string, { done: number; total: number }>();
  for (const todo of allTodos) {
    if (!todo.parent_id || todo.status === 'cancelled') continue;
    const entry = steps.get(todo.parent_id) ?? { done: 0, total: 0 };
    entry.total += 1;
    if (todo.status === 'completed') entry.done += 1;
    steps.set(todo.parent_id, entry);
  }
  if (todos.length === 0) {
    return (
      <div className="cc-task-list__empty">
        {translateUi('No tasks match the current filters.')}
      </div>
    );
  }
  return (
    <div className="cc-task-rows" role="list" aria-label={translateUi('Task list')}>
      {todos.map((todo) => {
        const done = todo.status === 'completed';
        // The server names the unfinished prerequisites, so the row can say
        // what it waits on; the line goes away once they are completed.
        const waitingOn = isWaitingOnPrerequisite(todo) ? (todo.open_prerequisites ?? []) : [];
        const blocked = waitingOn.length > 0;
        const { state, label } = describeTaskState(todo, blocked, telemetryByTaskId?.get(todo.id));
        const depth = getTaskDepth(todo, todoById);
        const context =
          (todo.project_id ? projectTitles?.get(todo.project_id) : null) ||
          todo.project_label ||
          (todo.parent_id ? titleById.get(todo.parent_id) : null);
        // A captured task says nothing about its step; a finished one neither.
        const showState =
          Boolean(state.exception) ||
          blocked ||
          (state.stage !== 'capture' && state.stage !== 'done' && !done);
        const running = state.stage === 'run' && !state.exception && !blocked && !done;
        const due = todo.due_date && (
          <span
            className={`cc-task-row__due cc-task-row__due--${done ? 'default' : dueTone(todo.due_date)}`}
          >
            {formatDueDate(todo.due_date)}
          </span>
        );
        const note = noteByTaskId?.get(todo.id);
        const open = () => onOpenTask(todo.id);
        const leaving = leavingIds?.has(todo.id) ?? false;
        return (
          <div
            key={todo.id}
            ref={leaving ? measureLeavingRow : undefined}
            className={`cc-task-row cc-task-row--${state.stage}${done ? ' cc-task-row--done' : ''}${todo.id === selectedTaskId ? ' cc-task-row--selected' : ''}${leaving ? ' cc-row-leaving' : ''}`}
            role="listitem"
            aria-current={todo.id === selectedTaskId ? 'true' : undefined}
            style={depth > 0 ? { marginLeft: depth * 22 } : undefined}
          >
            <Checkbox checked={done} onChange={() => onToggleTask(todo.id)} />
            {/* The row is a button in all but tag: the prerequisite's name
                inside it is a button of its own, and a button cannot nest. */}
            <div
              role="button"
              tabIndex={0}
              className="cc-task-row__main"
              onClick={open}
              onKeyDown={(event) => {
                if (event.target !== event.currentTarget) return;
                if (event.key === 'Enter' || event.key === ' ') {
                  event.preventDefault();
                  open();
                }
              }}
            >
              <span className="cc-task-row__line">
                <span className="cc-task-row__title">{todo.title}</span>
                {due}
              </span>
              <span className="cc-task-row__meta">
                {steps.has(todo.id) && (
                  <span className="cc-task-row__steps">
                    {translateUi('{{done}}/{{total}} steps', steps.get(todo.id)!)}
                  </span>
                )}
                {showState && (
                  <span
                    className={`cc-task-row__state${state.exception ? ` cc-task-row__state--${state.exception}` : state.stage === 'review' ? ' cc-task-row__state--review' : ''}`}
                  >
                    {running && <i className="cc-task-row__dot" aria-hidden="true" />}
                    {/* Work an agent is on shows how far along the five steps it is. */}
                    <TaskStageIndicator
                      state={state}
                      label={label}
                      marks={Boolean(telemetryByTaskId?.get(todo.id)?.latest_run_status)}
                    />
                  </span>
                )}
                {context && (
                  <span className="cc-task-row__context" title={context}>
                    {context}
                  </span>
                )}
                <WaitingOnLine
                  prerequisites={waitingOn}
                  dueDate={todo.due_date}
                  isRunning={(id) => isRunExecuting(telemetryByTaskId?.get(id)?.latest_run_status)}
                  onOpenTask={onOpenTask}
                  className="cc-task-row__waiting"
                />
                <StorageLocationBadge item={todo} />
                {showState && note && (
                  <span className="cc-task-row__note" title={note}>
                    {note}
                  </span>
                )}
              </span>
            </div>
          </div>
        );
      })}
    </div>
  );
}
