import { useState, useRef, useCallback, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import type { TodoResponse } from '../../types/api';
import { useTaskRelationshipsQuery } from '../../hooks/queries';
import { getDependsOnCountBySource } from '../../utils/taskRelationships';
import { isWaitingOnPrerequisite } from '../../hooks/useTaskFilters';
import { measureLeavingRow } from '../../hooks/useLeavingRows';
import WaitingOnLine from './WaitingOnLine';
import Checkbox from './Checkbox';
import Badge from './Badge';
import StorageLocationBadge from './StorageLocationBadge';
import { translateUi } from '../../i18n';
const EMPTY_RELATIONSHIPS = [] as const;
const SKILL_BADGE_LABELS: Record<string, string> = {
  plan: 'Plan',
  research: 'Research',
  summarize: 'Sum',
  draft: 'Draft',
  code_review: 'Review',
  data_analysis: 'Analyze',
  obsidian_sync: 'Sync',
  prioritize: 'Priority',
};
interface TaskCardProps {
  task: TodoResponse;
  onToggle: () => void;
  onClick: () => void;
  onDelete?: () => void;
  className?: string;
  isSubTask?: boolean;
  subTaskCount?: number;
  isCompletedOverride?: boolean;
  /** Open in the pane beside the list; the row stays raised. */
  selected?: boolean;
  /** Just settled: the row folds away in place. */
  leaving?: boolean;
}
export default function TaskCard({
  task,
  onToggle,
  onClick,
  onDelete,
  className,
  isSubTask,
  subTaskCount,
  isCompletedOverride,
  selected = false,
  leaving = false,
}: TaskCardProps) {
  const navigate = useNavigate();
  const isCompleted = isCompletedOverride ?? task.status === 'completed';
  const { data: relationships } = useTaskRelationshipsQuery();
  const dependencyCount =
    getDependsOnCountBySource(relationships ?? EMPTY_RELATIONSHIPS).get(task.id) ?? 0;
  const [menu, setMenu] = useState<{
    x: number;
    y: number;
  } | null>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const longPressTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const menuRef = useRef<HTMLDivElement>(null);
  const handleContextMenu = useCallback(
    (e: React.MouseEvent) => {
      if (!onDelete) return;
      e.preventDefault();
      e.stopPropagation();
      setMenu({ x: e.clientX, y: e.clientY });
    },
    [onDelete],
  );
  const handleTouchStart = useCallback(() => {
    if (!onDelete) return;
    longPressTimer.current = setTimeout(() => {
      longPressTimer.current = null;
      setMenu({ x: -1, y: -1 }); // -1 signals centered menu on mobile
    }, 500);
  }, [onDelete]);
  const handleTouchEnd = useCallback(() => {
    if (longPressTimer.current) {
      clearTimeout(longPressTimer.current);
      longPressTimer.current = null;
    }
  }, []);
  // Close menu on outside click
  useEffect(() => {
    if (!menu) return;
    const handler = (e: MouseEvent) => {
      if (menuRef.current && !menuRef.current.contains(e.target as Node)) setMenu(null);
    };
    document.addEventListener('mousedown', handler);
    return () => document.removeEventListener('mousedown', handler);
  }, [menu]);
  const handleDeleteClick = (e: React.MouseEvent) => {
    e.stopPropagation();
    setMenu(null);
    setConfirmDelete(true);
  };
  const handleConfirmDelete = (e: React.MouseEvent) => {
    e.stopPropagation();
    setConfirmDelete(false);
    onDelete?.();
  };
  return (
    <>
      <div
        ref={leaving ? measureLeavingRow : undefined}
        className={`cc-card cc-card--task${className ? ' ' + className : ''}${isSubTask ? ' cc-kanban__card--subtask' : ''}${selected ? ' cc-card--selected' : ''}${leaving ? ' cc-row-leaving' : ''}`}
        aria-current={selected ? 'true' : undefined}
        onClick={onClick}
        onContextMenu={handleContextMenu}
        onTouchStart={handleTouchStart}
        onTouchEnd={handleTouchEnd}
        onTouchMove={handleTouchEnd}
      >
        <Checkbox checked={isCompleted} onChange={onToggle} />
        <div className="cc-card__body">
          <div className={`cc-card__title${isCompleted ? ' cc-card__title--completed' : ''}`}>
            {task.title}
            {task.source === 'obsidian' && (
              <span className="cc-card__source" data-tone="obsidian">
                {translateUi('\n                OB\n              ')}
              </span>
            )}
          </div>
          {!isCompleted && isWaitingOnPrerequisite(task) && (
            <WaitingOnLine
              prerequisites={task.open_prerequisites}
              dueDate={task.due_date}
              onOpenTask={(id) => navigate(`/tasks/${id}`)}
              className="cc-card__waiting"
            />
          )}
          <div className="cc-card__meta">
            <StorageLocationBadge item={task} />
            {task.due_date && <Badge variant="due" dueDate={task.due_date} />}
            {task.tags?.map((tag) => (
              <Badge key={tag} variant="tag">
                {tag}
              </Badge>
            ))}
            {task.enabled_skills?.length ? (
              task.enabled_skills.map((s) => (
                <span key={s} className="cc-card__source" data-tone="agent">
                  {SKILL_BADGE_LABELS[s] || s}
                </span>
              ))
            ) : task.assignee &&
              ['openclaw', 'planner', 'researcher', 'executor'].includes(task.assignee) ? (
              <span className="cc-card__source" data-tone="agent">
                {task.assignee === 'openclaw'
                  ? translateUi('AI')
                  : task.assignee === 'planner'
                    ? translateUi('Plan')
                    : task.assignee === 'researcher'
                      ? translateUi('Research')
                      : translateUi('Exec')}
              </span>
            ) : null}
            {dependencyCount > 0 && (
              <span
                className="cc-badge cc-badge--blocker"
                title={translateUi('Depends on {{count}} tasks', { count: dependencyCount })}
              >
                {dependencyCount}
                {translateUi(' dep')}
                {dependencyCount !== 1 ? 's' : ''}
              </span>
            )}
            {(subTaskCount ?? 0) > 0 && (
              <span className="cc-badge cc-badge--count">
                {subTaskCount}
                {translateUi(' sub-task')}
                {subTaskCount !== 1 ? 's' : ''}
              </span>
            )}
          </div>
        </div>
      </div>

      {/* Context menu */}
      {menu && (
        <div
          ref={menuRef}
          className="cc-context-menu"
          style={
            menu.x >= 0
              ? { position: 'fixed', top: menu.y, left: menu.x, zIndex: 9999 }
              : {
                  position: 'fixed',
                  top: '50%',
                  left: '50%',
                  transform: 'translate(-50%, -50%)',
                  zIndex: 9999,
                }
          }
        >
          <button
            className="cc-context-menu__item cc-context-menu__item--danger"
            onClick={handleDeleteClick}
          >
            {translateUi('\n            Delete\n          ')}
          </button>
        </div>
      )}

      {/* Confirm dialog */}
      {confirmDelete && (
        <div
          className="cc-modal-overlay"
          onClick={(e) => {
            e.stopPropagation();
            setConfirmDelete(false);
          }}
        >
          <div className="cc-modal cc-modal--sm" onClick={(e) => e.stopPropagation()}>
            <div className="cc-dialog__title">{translateUi('Delete Task')}</div>
            <p className="cc-dialog__description">
              {translateUi('Delete "')}
              {task.title}
              {translateUi('"? This cannot be undone.')}
            </p>
            <div className="cc-dialog__actions">
              <button
                className="cc-btn cc-btn--secondary"
                onClick={(e) => {
                  e.stopPropagation();
                  setConfirmDelete(false);
                }}
              >
                {translateUi('\n                Cancel\n              ')}
              </button>
              <button className="cc-btn cc-btn--danger" onClick={handleConfirmDelete}>
                {translateUi('\n                Delete\n              ')}
              </button>
            </div>
          </div>
        </div>
      )}
    </>
  );
}
