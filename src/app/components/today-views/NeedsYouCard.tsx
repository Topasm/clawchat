import { useNavigate } from 'react-router-dom';
import useNeedsYou from '../../hooks/useNeedsYou';
import { translateUi } from '../../i18n';
import { relativeTime } from '../../utils/formatters';
import type { NeedsYouKind } from '../../utils/needsYou';
import { ChevronRightIcon } from '../shared/Icons';

/** Today shows this many; Progress has the rest. */
const MAX_ROWS = 3;

const KIND_LABELS: Record<NeedsYouKind, string> = {
  question: 'Needs your input',
  review: 'Needs your review',
  decision: 'Needs a decision',
};

/**
 * Where the day starts: what agents stopped on, before the day's own list.
 * A row opens Progress at that item, which is where it is answered. Nothing
 * at all when nothing waits.
 */
export default function NeedsYouCard() {
  const navigate = useNavigate();
  const { items } = useNeedsYou();
  if (items.length === 0) return null;
  const shown = items.slice(0, MAX_ROWS);
  return (
    <section className="cc-today-card cc-needs-you" aria-label={translateUi('Needs you')}>
      <h2 className="cc-today-card__title">
        {translateUi('Needs you')}
        <span className="cc-section__count">{items.length}</span>
        {items.length > shown.length && (
          <button
            type="button"
            className="cc-link-btn cc-today-card__more"
            onClick={() => navigate('/attention')}
          >
            {translateUi('See all')}
          </button>
        )}
      </h2>
      {shown.map((item) => (
        <button
          key={item.id}
          type="button"
          className="cc-needs-you__row"
          onClick={() => navigate(`/attention?item=${encodeURIComponent(item.id)}`)}
        >
          <span
            className={`cc-needs-you__dot cc-needs-you__dot--${item.kind}`}
            aria-hidden="true"
          />
          <span className="cc-needs-you__text">
            <span className="cc-needs-you__title">{item.title}</span>
            <span className="cc-needs-you__fact">
              {[translateUi(KIND_LABELS[item.kind]), item.projectTitle, relativeTime(item.since)]
                .filter(Boolean)
                .join(' · ')}
            </span>
          </span>
          <ChevronRightIcon size={16} />
        </button>
      ))}
    </section>
  );
}
