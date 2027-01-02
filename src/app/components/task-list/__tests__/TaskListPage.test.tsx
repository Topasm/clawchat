import { fireEvent, render, screen, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import TaskListPage from '../TaskListPage';
import { useQuickCaptureStore } from '../../../stores/useQuickCaptureStore';

const task = (id: string, title: string, parent_id: string | null = null) => ({
  id,
  title,
  parent_id,
  status: 'pending',
  inbox_state: 'none',
  priority: 'medium',
  created_at: '2026-10-01T00:00:00Z',
  updated_at: '2026-10-01T00:00:00Z',
});
const needsYou = { taskIds: new Set<string>(), runs: [] };

vi.mock('../../../hooks/queries', () => ({
  useTodosQuery: () => ({
    data: [task('a', 'Write the report'), task('b', 'Collect figures', 'a'), task('c', 'Rest')],
  }),
  useProjectsQuery: () => ({ data: [] }),
  useTaskExecutionTelemetryQuery: () => ({ data: [] }),
  useToggleTodoComplete: () => ({ mutate: vi.fn() }),
}));
vi.mock('../../../hooks/useNeedsYou', () => ({ default: () => needsYou }));
vi.mock('../../../hooks/useProjectRootIds', () => ({ default: () => new Set() }));
vi.mock('../../../hooks/useTaskPane', () => ({
  useOpenTask: () => vi.fn(),
  useSelectedTaskId: () => null,
}));
vi.mock('../../../hooks/useExperimentCompletionGate', () => ({
  default: () => ({ requestStatusChange: vi.fn(), confirmationDialog: null }),
}));
vi.mock('../../tasks/TasksHeader', () => ({
  default: () => null,
  matchesTasksStatusFilter: () => true,
}));
vi.mock('../../shared/StorageLocationBadge', () => ({ default: () => null }));

const renderPage = () =>
  render(<TaskListPage statusFilter="active" onStatusFilterChange={vi.fn()} />);

describe('TaskListPage', () => {
  beforeEach(() => {
    needsYou.taskIds = new Set();
    useQuickCaptureStore.getState().close();
  });

  it('is one plain list while nothing waits on the user', () => {
    renderPage();
    expect(screen.getAllByRole('list')).toHaveLength(1);
    expect(screen.queryByRole('heading')).not.toBeInTheDocument();
  });

  it('puts what waits on the user first, and folds a group away', () => {
    needsYou.taskIds = new Set(['b']);
    renderPage();
    const [waiting, other] = screen.getAllByRole('list');
    expect(within(waiting).getByText('Collect figures')).toBeInTheDocument();
    // Away from its parent, the step still says what it belongs to.
    expect(within(waiting).getByText('Write the report')).toBeInTheDocument();
    expect(within(other).getAllByRole('listitem')).toHaveLength(2);

    const toggle = screen.getByRole('button', { name: /Other tasks/ });
    fireEvent.click(toggle);
    expect(toggle).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getAllByRole('list')).toHaveLength(1);
  });

  it('opens the one input for something new from its own line', () => {
    renderPage();
    fireEvent.click(screen.getByRole('button', { name: 'Add a task…' }));
    expect(useQuickCaptureStore.getState().isOpen).toBe(true);
  });
});
