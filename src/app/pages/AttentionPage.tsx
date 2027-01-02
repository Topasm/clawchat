import { useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import AgentRunReviewOutcomeHandoff from '../components/review/AgentRunReviewOutcomeHandoff';
import ReviewHistory from '../components/review/ReviewHistory';
import ReviewItemCard from '../components/review/ReviewItemCard';
import RunCard from '../components/runs/RunCard';
import RunsLog from '../components/runs/RunsLog';
import EmptyState from '../components/shared/EmptyState';
import { CheckCircleIcon } from '../components/shared/Icons';
import { ProgressIcon } from '../components/shared/NavIcons';
import TodayNext from '../components/today-views/TodayNext';
import useAdvanceToNext from '../hooks/useAdvanceToNext';
import useNeedsYou from '../hooks/useNeedsYou';
import useReviewDecisionHandoff from '../hooks/useReviewDecisionHandoff';
import type { ReviewStatus } from '../types/api';
import { translateUi } from '../i18n';
import { relativeTime } from '../utils/formatters';
import { describeTaskStage, getRunStage, isRunExecuting } from '../utils/taskStage';

const FINISHED = new Set(['completed', 'failed', 'cancelled']);
/** Recent runs are a glance at what just ended; the full log is "All runs". */
const RECENT_RUNS = 5;
type AttentionView = 'now' | 'runs' | 'history';
const VIEWS: Array<{ value: AttentionView; label: string }> = [
  { value: 'now', label: 'Needs you' },
  { value: 'runs', label: 'All runs' },
  { value: 'history', label: 'Review history' },
];
function parseView(value: string | null): AttentionView {
  return value === 'runs' || value === 'history' ? value : 'now';
}
const REVIEW_STATUSES: ReviewStatus[] = ['pending', 'changes_requested', 'approved', 'rejected'];

/**
 * Everything agents stopped on, in one place.
 *
 * The default view lists only what needs a person -- a question to answer, a
 * result to review, a failed run to decide on -- and lets each be acted on in
 * place. The run log and the review history used to be pages of their own;
 * they are the other two views here, so there is one place to look.
 */
export default function AttentionPage() {
  const navigate = useNavigate();
  const [searchParams, setSearchParams] = useSearchParams();
  const projectId = searchParams.get('project_id');
  const view = parseView(searchParams.get('view'));
  const requestedStatus = searchParams.get('status') as ReviewStatus | null;
  const historyStatus: ReviewStatus =
    requestedStatus && REVIEW_STATUSES.includes(requestedStatus) ? requestedStatus : 'approved';
  const { questions, reviews, decisions, runs, isLoading } = useNeedsYou(projectId);
  const { approvedAgentRun, decide, decideItem, dismissApprovedAgentRun } =
    useReviewDecisionHandoff();
  const [notes, setNotes] = useState<Record<string, string>>({});
  const [expandedRun, setExpandedRun] = useState<string | null>(null);

  const pendingReviews = useMemo(
    () => reviews.filter((item) => item.id !== approvedAgentRun?.reviewId),
    [approvedAgentRun?.reviewId, reviews],
  );
  const executing = useMemo(() => runs.filter((run) => isRunExecuting(run.status)), [runs]);
  // What just ended, minus the failures already listed above for a decision.
  const recent = useMemo(
    () =>
      runs
        .filter((run) => FINISHED.has(run.status) && !decisions.includes(run))
        .sort((a, b) => (b.updated_at ?? b.created_at).localeCompare(a.updated_at ?? a.created_at))
        .slice(0, RECENT_RUNS),
    [decisions, runs],
  );
  const total = questions.length + pendingReviews.length + decisions.length;
  const queue = useMemo(
    () => [...questions, ...pendingReviews, ...decisions].map((item) => item.id),
    [decisions, pendingReviews, questions],
  );
  const { containerRef, ...advance } = useAdvanceToNext(queue);

  // Today's card names one item: bring that one into view, once.
  const wantedItem = searchParams.get('item');
  const shownItem = useRef<string | null>(null);
  useEffect(() => {
    if (!wantedItem || shownItem.current === wantedItem || !queue.includes(wantedItem)) return;
    const element = Array.from(
      containerRef.current?.querySelectorAll<HTMLElement>('[data-queue-item]') ?? [],
    ).find((candidate) => candidate.dataset.queueItem === wantedItem);
    if (!element) return;
    shownItem.current = wantedItem;
    element.scrollIntoView?.({ block: 'start' });
    element.focus({ preventScroll: true });
  }, [containerRef, isLoading, queue, wantedItem]);

  const toggleRun = (runId: string) =>
    setExpandedRun((current) => (current === runId ? null : runId));
  const updateParams = (mutate: (next: URLSearchParams) => void) => {
    const next = new URLSearchParams(searchParams);
    mutate(next);
    setSearchParams(next);
  };
  const showView = (next: AttentionView) =>
    updateParams((params) => {
      if (next === 'now') params.delete('view');
      else params.set('view', next);
      params.delete('run_id');
      params.delete('item');
    });
  const openRun = (runId: string) =>
    updateParams((params) => {
      params.set('view', 'runs');
      params.set('run_id', runId);
    });

  return (
    <div className="cc-review-page cc-attention-page">
      <header className="cc-page-header cc-review-page__header">
        <div>
          <h1 className="cc-page-header__title cc-page-header__title--icon">
            <ProgressIcon className="cc-page-header__icon cc-page-header__icon--progress" />
            {translateUi('Progress')}
          </h1>
        </div>
        {projectId && (
          <div className="cc-page-header__actions">
            <button
              type="button"
              className="cc-btn"
              onClick={() => navigate(`/projects/${projectId}`)}
            >
              {translateUi('Back to project')}
            </button>
          </div>
        )}
      </header>

      {/* Stays at the top while the list scrolls, so the view can be
          switched from anywhere in a long run log. */}
      <div
        className="cc-attention-views"
        role="tablist"
        aria-label={translateUi('Attention views')}
      >
        <div className="cc-attention-views__group">
          {VIEWS.map((option) => (
            <button
              key={option.value}
              type="button"
              role="tab"
              aria-selected={view === option.value}
              className={`cc-attention-view${view === option.value ? ' cc-attention-view--active' : ''}`}
              onClick={() => showView(option.value)}
            >
              {translateUi(option.label)}
              {option.value === 'now' && !isLoading && total > 0 && (
                <span className="cc-section__count">{total}</span>
              )}
            </button>
          ))}
        </div>
      </div>

      {approvedAgentRun && (
        <AgentRunReviewOutcomeHandoff
          projectId={approvedAgentRun.projectId}
          taskTitle={approvedAgentRun.taskTitle}
          outcome={approvedAgentRun.outcome}
          onDismiss={dismissApprovedAgentRun}
        />
      )}

      {view === 'runs' && (
        <RunsLog
          projectId={projectId}
          selectedRunId={searchParams.get('run_id')}
          onReview={() => showView('now')}
        />
      )}

      {view === 'history' && (
        <ReviewHistory
          status={historyStatus}
          onStatusChange={(status) => updateParams((params) => params.set('status', status))}
          projectId={projectId}
          hiddenReviewId={approvedAgentRun?.reviewId}
          onDecide={decideItem}
          isDeciding={decide.isPending}
        />
      )}

      {view === 'now' &&
        (isLoading ? (
          <div className="cc-project-workspace__loading">{translateUi('Loading…')}</div>
        ) : (
          <div ref={containerRef} {...advance}>
            {total === 0 && (
              <div className="cc-attention-clear">
                <EmptyState
                  icon={<CheckCircleIcon size={28} />}
                  message={translateUi('Nothing needs you right now.')}
                />
                {!projectId && (
                  <>
                    <button
                      type="button"
                      className="cc-btn cc-btn--primary"
                      data-queue-clear
                      onClick={() => navigate('/schedule/today')}
                    >
                      {translateUi('Back to Today')}
                    </button>
                    <TodayNext />
                  </>
                )}
              </div>
            )}
            {questions.length > 0 && (
              <section
                className="cc-attention-section"
                aria-label={translateUi('Needs your input')}
              >
                <h2 className="cc-attention-section__title">
                  {translateUi('Needs your input')}
                  <span className="cc-section__count">{questions.length}</span>
                </h2>
                <div className="cc-run-list">
                  {questions.map((run) => (
                    <div
                      key={run.id}
                      className="cc-queue-item"
                      data-queue-item={run.id}
                      tabIndex={-1}
                    >
                      <RunCard
                        run={run}
                        expanded={expandedRun === run.id}
                        onToggle={() => toggleRun(run.id)}
                        onReview={() => undefined}
                      />
                    </div>
                  ))}
                </div>
              </section>
            )}
            {pendingReviews.length > 0 && (
              <section
                className="cc-attention-section"
                aria-label={translateUi('Needs your review')}
              >
                <h2 className="cc-attention-section__title">
                  {translateUi('Needs your review')}
                  <span className="cc-section__count">{pendingReviews.length}</span>
                </h2>
                <div className="cc-review-list">
                  {pendingReviews.map((item) => (
                    <div
                      key={item.id}
                      className="cc-queue-item"
                      data-queue-item={item.id}
                      tabIndex={-1}
                    >
                      <ReviewItemCard
                        item={item}
                        note={notes[item.id] ?? ''}
                        onNoteChange={(note) =>
                          setNotes((current) => ({ ...current, [item.id]: note }))
                        }
                        onDecide={(decision) => decideItem(item, decision, notes[item.id])}
                        isDeciding={decide.isPending}
                      />
                    </div>
                  ))}
                </div>
              </section>
            )}
            {decisions.length > 0 && (
              <section
                className="cc-attention-section"
                aria-label={translateUi('Needs a decision')}
              >
                <h2 className="cc-attention-section__title">
                  {translateUi('Needs a decision')}
                  <span className="cc-section__count">{decisions.length}</span>
                </h2>
                <div className="cc-run-list">
                  {decisions.map((run) => (
                    <div
                      key={run.id}
                      className="cc-queue-item"
                      data-queue-item={run.id}
                      tabIndex={-1}
                    >
                      <RunCard
                        run={run}
                        expanded={expandedRun === run.id}
                        onToggle={() => toggleRun(run.id)}
                        onReview={() => undefined}
                      />
                    </div>
                  ))}
                </div>
              </section>
            )}
            {executing.length > 0 && (
              <section className="cc-attention-section" aria-label={translateUi('Running')}>
                <h2 className="cc-attention-section__title cc-attention-section__title--quiet">
                  {translateUi('Running')}
                  <span className="cc-section__count">{executing.length}</span>
                </h2>
                <div className="cc-run-list">
                  {executing.map((run) => (
                    <RunCard
                      key={run.id}
                      run={run}
                      expanded={expandedRun === run.id}
                      onToggle={() => toggleRun(run.id)}
                      onReview={() => undefined}
                    />
                  ))}
                </div>
              </section>
            )}
            {recent.length > 0 && (
              <section className="cc-attention-section" aria-label={translateUi('Recent runs')}>
                <h2 className="cc-attention-section__title cc-attention-section__title--quiet">
                  {translateUi('Recent runs')}
                  <button
                    type="button"
                    className="cc-link-btn cc-attention-section__more"
                    onClick={() => showView('runs')}
                  >
                    {translateUi('All runs')}
                  </button>
                </h2>
                <ul className="cc-attention-recent">
                  {recent.map((run) => (
                    <li key={run.id}>
                      <button
                        type="button"
                        className="cc-attention-recent__row"
                        onClick={() => openRun(run.id)}
                      >
                        <span className="cc-attention-recent__title">
                          {run.todo_title || run.instruction || run.instruction_snapshot}
                        </span>
                        <span className="cc-attention-recent__fact">
                          {describeTaskStage(getRunStage(run))} ·{' '}
                          {relativeTime(run.updated_at ?? run.created_at)}
                        </span>
                      </button>
                    </li>
                  ))}
                </ul>
              </section>
            )}
          </div>
        ))}
    </div>
  );
}
