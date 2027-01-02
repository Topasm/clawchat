import { useMemo } from 'react';
import { useAgentRunsQuery, useReviewsQuery, useRunsAwaitingInputQuery } from './queries';
import { needsYouItems, runsNeedingDecision } from '../utils/needsYou';

/**
 * Everything agents stopped on, counted one way for every screen: the
 * sidebar badge, the app icon, Today's card and the Progress page all read
 * this, so a number in one place is always the list in another.
 */
export default function useNeedsYou(projectId?: string | null) {
  const { data: awaitingInput, isLoading: loadingInput } = useRunsAwaitingInputQuery();
  const { data: reviews, isLoading: loadingReviews } = useReviewsQuery('pending', projectId);
  const { data: runs, isLoading: loadingRuns } = useAgentRunsQuery(projectId);

  const questions = useMemo(
    () => (awaitingInput ?? []).filter((run) => !projectId || run.project_id === projectId),
    [awaitingInput, projectId],
  );
  const decisions = useMemo(() => runsNeedingDecision(runs ?? []), [runs]);
  const items = useMemo(
    () => needsYouItems(questions, reviews ?? [], decisions),
    [decisions, questions, reviews],
  );
  // The tasks behind those items, for a list that puts them first. A review
  // names the run it came from (or, for a plan, the task itself).
  const taskIds = useMemo(() => {
    const taskOfRun = new Map((runs ?? []).map((run) => [run.id, run.todo_id]));
    const ids = new Set<string>();
    for (const run of [...questions, ...decisions]) if (run.todo_id) ids.add(run.todo_id);
    for (const review of reviews ?? []) {
      const taskId = taskOfRun.get(review.subject_id) ?? review.metadata.todo_id;
      if (typeof taskId === 'string') ids.add(taskId);
    }
    return ids;
  }, [decisions, questions, reviews, runs]);
  return {
    questions,
    reviews: useMemo(() => reviews ?? [], [reviews]),
    decisions,
    runs: useMemo(() => runs ?? [], [runs]),
    items,
    taskIds,
    isLoading: loadingInput || loadingReviews || loadingRuns,
  };
}
