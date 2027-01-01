import { useNavigate } from 'react-router-dom';
import { useReviewsQuery, useUpdateScheduledJob } from '../../hooks/queries';
import { useOptionalChatPanelController } from '../chat-panel/ChatPanelControllerContext';
import { reviewAutomation, reviewPolicy } from '../review/ReviewItemCard';
import { reportsSince, useVisitStore } from '../../stores/useVisitStore';
import type { ReviewItemResponse } from '../../types/api';
import { translateUi } from '../../i18n';

/** The results an automation or a project's policy adopted without asking since [since]. */
export function autoApprovedSince(
  items: ReviewItemResponse[],
  since: number,
): ReviewItemResponse[] {
  return items.filter(
    (item) =>
      item.reviewed_at !== null &&
      new Date(item.reviewed_at).getTime() >= since &&
      (reviewAutomation(item)?.auto_approved === true ||
        reviewPolicy(item)?.auto_approved === true),
  );
}

/**
 * "Approved without asking · N" on Today: where a skipped review still leaves
 * a trace. "View" opens the result in the AI panel; "Ask next time" turns the
 * automation's skipping off, right here, so there is no other place to look
 * for it. It reaches back to the last visit before today, so what was settled
 * overnight is still reported in the morning. Nothing when nothing was skipped.
 */
export default function AutoApprovedLine() {
  const navigate = useNavigate();
  const panel = useOptionalChatPanelController();
  const updateJob = useUpdateScheduledJob();
  const { data: approved = [] } = useReviewsQuery('approved');
  const previousVisit = useVisitStore((state) => state.previousVisit);
  const items = autoApprovedSince(approved, reportsSince(previousVisit));
  if (items.length === 0) return null;
  const latest = items[0];
  // A project's policy is switched in the project, an automation right here.
  const automation = items
    .map(reviewAutomation)
    .find((candidate) => candidate?.auto_approved && candidate.auto_approve_low_risk);
  const conversationId =
    typeof latest.metadata.conversation_id === 'string' ? latest.metadata.conversation_id : null;
  const view = () => {
    if (conversationId && panel) {
      panel.open(conversationId, {
        kind: 'run',
        title: translateUi('Task Agent'),
        subtitle: latest.subject_title ?? latest.summary,
      });
    } else if (conversationId) {
      navigate(`/chats/${conversationId}`);
    } else if (latest.subject_href) {
      navigate(latest.subject_href);
    }
  };
  const titles = Array.from(
    new Set(items.map((item) => reviewAutomation(item)?.title || item.project_title || '')),
  );
  return (
    <div className="cc-today-auto" data-testid="today-auto-approved">
      <span className="cc-today-auto__text">
        {translateUi('Approved without asking · {{count}}', { count: items.length })}
        {' · '}
        {titles.filter(Boolean).join(', ')}
      </span>
      <button type="button" className="cc-today-auto__action" onClick={view}>
        {translateUi('View')}
      </button>
      {automation && (
        <button
          type="button"
          className="cc-today-auto__action"
          disabled={updateJob.isPending}
          onClick={() =>
            updateJob.mutate({
              id: automation.scheduled_job_id,
              changes: { auto_approve_low_risk: false },
            })
          }
        >
          {translateUi('Ask next time')}
        </button>
      )}
    </div>
  );
}
