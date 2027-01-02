import { dueTone, formatDueDate } from '../../utils/formatters';

interface BadgeProps {
  variant: 'due' | 'tag' | 'status' | 'count';
  dueDate?: string;
  children?: React.ReactNode;
}

export default function Badge({ variant, dueDate, children }: BadgeProps) {
  let className = 'cc-badge';
  let content = children;

  if (variant === 'due' && dueDate) {
    className += ` cc-badge--due-${dueTone(dueDate)}`;
    content = content ?? formatDueDate(dueDate);
  } else if (variant === 'tag') {
    className += ' cc-badge--tag';
  } else if (variant === 'status') {
    className += ' cc-badge--status';
  } else if (variant === 'count') {
    className += ' cc-badge--count';
  }

  return <span className={className}>{content}</span>;
}
