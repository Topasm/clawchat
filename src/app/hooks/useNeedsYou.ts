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
  return {
    questions,
    reviews: useMemo(() => reviews ?? [], [reviews]),
    decisions,
    runs: useMemo(() => runs ?? [], [runs]),
    items,
    isLoading: loadingInput || loadingReviews || loadingRuns,
  };
}
