import { fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import TaskPane from '../TaskPane';
import { useTaskPaneListStore } from '../../../stores/useTaskPaneListStore';
import type { TaskMenuItem } from '../TaskMoreMenu';

vi.mock('../TaskDetail', () => ({
  // The real detail renders its ⋮ into the pane's slot (covered in
  // TaskDetailPage.test); here the host's entries are enough.
  default: ({ taskId, extraMenuItems }: { taskId: string; extraMenuItems?: TaskMenuItem[] }) => (
    <div>
      Detail of {taskId}
      {extraMenuItems?.map((item) => (
        <button key={item.label} type="button" onClick={item.onSelect}>
          {item.label}
        </button>
      ))}
    </div>
  ),
}));
vi.mock('../../chat-panel/ChatPanel', () => ({
  default: ({ hideHeader }: { hideHeader?: boolean }) => (
    <div>Chat panel{hideHeader ? ' without header' : ''}</div>
  ),
}));

function Location() {
  const location = useLocation();
  return <output data-testid="location">{location.pathname}</output>;
}

const handlers = {
  onShowTask: vi.fn(),
  onOpenTask: vi.fn(),
  onClose: vi.fn(),
};

function renderPane(mode: 'task' | 'chat' = 'task') {
  return render(
    <MemoryRouter initialEntries={['/tasks?task=todo-1']}>
      <Location />
      <Routes>
        <Route
          path="*"
          element={
            <TaskPane
              taskId="todo-1"
              mode={mode}
              {...handlers}
              chat={{ conversationId: 'conv-1', onSetConversationId: vi.fn(), title: 'AI · Tasks' }}
            />
          }
        />
      </Routes>
    </MemoryRouter>,
  );
}

describe('TaskPane', () => {
  beforeEach(() => {
    handlers.onShowTask.mockReset();
    handlers.onOpenTask.mockReset();
    handlers.onClose.mockReset();
    useTaskPaneListStore.setState({ taskIds: [] });
  });

  it('steps through the list the task was picked from, without growing the history', () => {
    useTaskPaneListStore.setState({ taskIds: ['todo-0', 'todo-1', 'todo-2'] });
    renderPane();

    expect(screen.getByText('Detail of todo-1')).toBeInTheDocument();
    expect(screen.getByText('2 / 3')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Next' }));
    expect(handlers.onOpenTask).toHaveBeenCalledWith('todo-2', { replace: true });
    fireEvent.click(screen.getByRole('button', { name: 'Previous' }));
    expect(handlers.onOpenTask).toHaveBeenLastCalledWith('todo-0', { replace: true });
  });

  it('has nothing to step through for a task the list does not show', () => {
    useTaskPaneListStore.setState({ taskIds: ['todo-7', 'todo-8'] });
    renderPane();
    expect(screen.queryByRole('button', { name: 'Next' })).not.toBeInTheDocument();
  });

  it('puts the conversation in the same slot, with the way back to the task', () => {
    renderPane('chat');

    expect(screen.getByText('Chat panel without header')).toBeInTheDocument();
    expect(screen.queryByText('Detail of todo-1')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Task' }));
    expect(handlers.onShowTask).toHaveBeenCalledTimes(1);
  });

  it('closes on Escape', () => {
    renderPane();
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(handlers.onClose).toHaveBeenCalledTimes(1);
  });

  it('opens the task as its own page from the menu', () => {
    renderPane();

    fireEvent.click(screen.getByRole('button', { name: 'Open as page' }));

    expect(screen.getByTestId('location')).toHaveTextContent('/tasks/todo-1');
  });
});
