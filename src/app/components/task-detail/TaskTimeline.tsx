import { useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  useAgentRunEventsQuery,
  useAgentRunsQuery,
  useCancelAgentRun,
  useRetryAgentRun,
} from '../../hooks/queries';
import type { AgentRunResponse, PlanProposalResponse, TodoResponse } from '../../types/api';
import { translateUi } from '../../i18n';
import { relativeTime } from '../../utils/formatters';
import {
  agentName,
  describeTaskStage,
  isRunExecuting,
  taskStageLabel,
} from '../../utils/taskStage';
import type { TaskStageState } from '../../utils/taskStage';
import { buildTaskTimeline } from '../../utils/taskTimeline';
import type { TimelineStep } from '../../utils/taskTimeline';
import { runFailureReason } from '../../utils/runFailure';
import MessageMarkdown from '../chat-panel/MessageMarkdown';
import { CheckIcon, ChevronRightIcon, CloseIcon } from '../shared/Icons';
import { useNow } from '../../hooks/useNow';

/** Fewer than this many earlier steps are simply shown. */
const FOLD_FROM = 2;
/** A result longer than this starts folded. */
const LONG_RESULT = 280;

interface TaskTimelineProps {
  task: TodoResponse;
  stage: TaskStageState;
  plan: PlanProposalResponse | null;
  /** Handed to an agent; a task of your own has no timeline until one ran. */
  delegated: boolean;
  /** What belongs to the current step besides the run: start buttons, where it runs. */
  children?: ReactNode;
}

/**
 * A delegated task's way through the five steps, top to bottom: a line that
 * says where it stands, the steps behind it folded into one row, the current
 * step open with its result or question and the one button it waits for, and
 * what comes after.
 */
export default function TaskTimeline({
  task,
  stage,
  plan,
  delegated,
  children,
}: TaskTimelineProps) {
  const navigate = useNavigate();
  const { data: allRuns = [] } = useAgentRunsQuery();
  const [unfolded, setUnfolded] = useState(false);
  const { past, current, run, next, updatedAt } = useMemo(
    () =>
      buildTaskTimeline({
        task,
        stage,
        planStatus: plan?.status,
        planAt: plan?.created_at,
        runs: allRuns.filter((candidate) => candidate.todo_id === task.id),
      }),
    [allRuns, plan, stage, task],
  );
  if (!delegated && !run) return null;
  const folds = past.length >= FOLD_FROM;
  const tone = current.cancelled ? 'cancelled' : (current.exception ?? current.stage);
  const waitsForReview = current.stage === 'review' && !current.exception;
  return (
    <section
      className="cc-timeline"
      aria-label={translateUi('Progress')}
      data-testid="task-timeline"
    >
      <p className={`cc-timeline__status cc-timeline__status--${tone}`}>
        <b>{waitsForReview ? translateUi('Needs review') : describeTaskStage(current)}</b>
        {updatedAt && <span>{relativeTime(updatedAt)}</span>}
        {run?.conversation_id && (
          <button
            type="button"
            className="cc-link-btn"
            onClick={() => navigate(`/chats/${run.conversation_id}`)}
          >
            {translateUi('Open thread')}
          </button>
        )}
      </p>
      <ol className="cc-timeline__steps">
        {folds && (
          <li className="cc-timeline__step cc-timeline__step--fold">
            <button
              type="button"
              className="cc-timeline__fold"
              aria-expanded={unfolded}
              onClick={() => setUnfolded((value) => !value)}
            >
              <span className="cc-timeline__mark" aria-hidden="true">
                <ChevronRightIcon
                  size={14}
                  className={`cc-section__chevron${unfolded ? ' cc-section__chevron--open' : ''}`}
                />
              </span>
              {translateUi('{{count}} earlier steps', { count: past.length })}
            </button>
          </li>
        )}
        {(!folds || unfolded) && past.map((step) => <PastStep key={step.id} step={step} />)}
        <li
          className={`cc-timeline__step cc-timeline__step--current cc-timeline__step--${tone}`}
          aria-current="step"
        >
          <span className="cc-timeline__mark" aria-hidden="true">
            {current.stage === 'done' && !current.cancelled && <CheckIcon size={12} />}
          </span>
          <div className="cc-timeline__content">
            <div className="cc-timeline__title">{taskStageLabel(current.stage)}</div>
            {run && <RunBody run={run} done={current.stage === 'done'} />}
            {/* Once there is a result, how it was made is no longer the question. */}
            {current.stage !== 'review' && current.stage !== 'done' && children}
          </div>
        </li>
        {next.length > 0 && (
          <li className="cc-timeline__step cc-timeline__step--next">
            <span className="cc-timeline__mark" aria-hidden="true" />
            <div className="cc-timeline__content">
              {translateUi('Next')} · {next.map(taskStageLabel).join(' → ')}
            </div>
          </li>
        )}
      </ol>
    </section>
  );
}

/** One line for something behind the task: the step, who did it, when. */
function PastStep({ step }: { step: TimelineStep }) {
  const detail = [
    step.run ? agentName(step.run.provider) : null,
    step.run && step.failed
      ? step.run.status === 'cancelled'
        ? translateUi('Cancelled')
        : step.run.error
          ? runFailureReason(step.run.error)
          : translateUi('Failed')
      : null,
    step.at ? relativeTime(step.at) : null,
  ].filter(Boolean);
  return (
    <li className={`cc-timeline__step${step.failed ? ' cc-timeline__step--past-failed' : ''}`}>
      <span className="cc-timeline__mark" aria-hidden="true">
        {step.failed ? <CloseIcon size={10} /> : <CheckIcon size={12} />}
      </span>
      <div className="cc-timeline__content">
        {taskStageLabel(step.stage)}
        {detail.length > 0 && <span className="cc-timeline__detail">{detail.join(' · ')}</span>}
      </div>
    </li>
  );
}

/** What the current step's run has to show, and the one thing it waits for. */
function RunBody({ run, done }: { run: AgentRunResponse; done: boolean }) {
  const navigate = useNavigate();
  const retry = useRetryAgentRun();
  const openRun = () => navigate(`/attention?view=runs&run_id=${run.id}`);
  if (isRunExecuting(run.status)) return <LiveRunCard run={run} onOpenRun={openRun} />;
  const question = run.status === 'waiting_input' ? run.progress_message : null;
  return (
    <>
      {run.status === 'failed' && (
        <p className="cc-exec-panel__run-failure" role="status">
          {runFailureReason(run.error)}
        </p>
      )}
      {question && <p className="cc-timeline__card">{question}</p>}
      {run.result_summary && <ResultCard key={run.id} text={run.result_summary} />}
      <span className="cc-task-progress__actions">
        {!done && run.status === 'waiting_input' && (
          <button type="button" className="cc-btn cc-btn--primary" onClick={openRun}>
            {translateUi('Answer')}
          </button>
        )}
        {!done && run.status === 'waiting_review' && (
          <button
            type="button"
            className="cc-btn cc-btn--primary"
            onClick={() => navigate('/attention')}
          >
            {translateUi('Check result')}
          </button>
        )}
        {run.status === 'failed' && run.todo_status === 'in_progress' && (
          <button
            type="button"
            className="cc-btn cc-btn--primary"
            disabled={retry.isPending}
            onClick={() => retry.mutate({ runId: run.id })}
          >
            {translateUi('Retry')}
          </button>
        )}
        <button type="button" className="cc-btn cc-btn--ghost" onClick={openRun}>
          {translateUi('Open run')}
        </button>
      </span>
    </>
  );
}

/** The agent's own words; a long result fades out until asked for. */
function ResultCard({ text }: { text: string }) {
  const long = text.length > LONG_RESULT;
  const [open, setOpen] = useState(!long);
  return (
    <div className="cc-timeline__card">
      <div className={`cc-timeline__result${open ? '' : ' cc-timeline__result--folded'}`}>
        <MessageMarkdown text={text} />
      </div>
      {long && (
        <button
          type="button"
          className="cc-link-btn"
          aria-expanded={open}
          onClick={() => setOpen((value) => !value)}
        >
          {translateUi(open ? 'Show less' : 'Show more')}
        </button>
      )}
    </div>
  );
}

/** Lifecycle events say nothing the card does not; the log shows the work. */
const LIFECYCLE_EVENTS = new Set(['queued', 'starting', 'running']);

/** Enough of the log's end to hold the last two steps past lifecycle events. */
const LIVE_EVENTS_TAIL = 20;
/** "N min in" moves by the minute; a run that goes quiet must not freeze it. */
const ELAPSED_TICK_MS = 30_000;

/** "3분째" / "3 min in"; "방금 시작" for the first minute. */
export function runElapsedLabel(startedAt: string | null | undefined, now = Date.now()): string {
  if (!startedAt) return translateUi('Waiting to start');
  const minutes = Math.floor((now - new Date(startedAt).getTime()) / 60_000);
  if (minutes < 1) return translateUi('Just started');
  return translateUi('{{minutes}} min in', { minutes });
}

/**
 * A run at work, as the design's step 3 draws it: a green dot, the agent,
 * how long it has been going and where, the last two things it did, then
 * Stop and the full run log.
 */
function LiveRunCard({ run, onOpenRun }: { run: AgentRunResponse; onOpenRun: () => void }) {
  const cancel = useCancelAgentRun();
  const { data: events = [] } = useAgentRunEventsQuery(run.id, true, LIVE_EVENTS_TAIL);
  const now = useNow(ELAPSED_TICK_MS);
  const recent = events
    .filter((event) => !LIFECYCLE_EVENTS.has(event.event_type) && event.message)
    .slice(-2);
  const stopping = cancel.isPending || !!run.cancel_requested_at;
  return (
    <>
      <div className="cc-run-live" role="status">
        <div className="cc-run-live__head">
          <span className="cc-run-live__dot" aria-hidden="true" />
          <b>{agentName(run.provider)}</b>
          <span className="cc-run-live__meta">
            · {runElapsedLabel(run.started_at, now)}
            {run.host_label ? ` · ${run.host_label}` : ''}
          </span>
        </div>
        {recent.length > 0 && (
          <div className="cc-run-live__log">
            {recent.map((event) => (
              <span key={event.id}>{translateUi(event.message ?? '')}</span>
            ))}
          </div>
        )}
      </div>
      <span className="cc-task-progress__actions">
        <button
          type="button"
          className="cc-btn cc-btn--secondary"
          disabled={stopping}
          onClick={() => cancel.mutate(run.id)}
        >
          {stopping ? translateUi('Stopping…') : translateUi('Stop run')}
        </button>
        <button
          type="button"
          className="cc-btn cc-btn--ghost cc-run-live__link"
          onClick={onOpenRun}
        >
          {translateUi('Full run log')}
        </button>
      </span>
    </>
  );
}
